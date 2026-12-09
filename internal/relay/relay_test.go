package relay

import (
	"bytes"
	"context"
	"crypto/tls"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"io"
	"log"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"reflect"
	"strings"
	"sync"
	"testing"
	"time"
)

func fixtureStore(t *testing.T) Store {
	t.Helper()
	store := Store{Dir: t.TempDir()}
	if err := os.Mkdir(filepath.Join(store.Dir, "log"), 0755); err != nil {
		t.Fatal(err)
	}
	for source, target := range map[string]string{
		"plan.yaml": "plan.yaml", "2025.csv": "log/2025.csv", "2026.csv": "log/2026.csv",
	} {
		data, err := os.ReadFile(filepath.Join("testdata", source))
		if err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(filepath.Join(store.Dir, target), data, 0644); err != nil {
			t.Fatal(err)
		}
	}
	return store
}

func testSession(revision, uuid, timestamp string) Session {
	first, second := 0, 1
	return Session{
		SchemaVersion: 1, UUID: uuid, Date: "2026-10-01", CompletedAt: timestamp,
		PlanRevision: revision, WorkoutID: "A",
		Exercises: []Entry{
			{ExerciseID: "leg-raise", Name: "Leg Raise", PlannedExerciseID: "row", PlannedSlot: &first,
				Sets: []Set{{Reps: 12, LoadType: "bodyweight"}}},
			{ExerciseID: "gravitron", Name: "Gravitron", PlannedExerciseID: "gravitron", PlannedSlot: &second,
				Sets: []Set{{Reps: 8, LoadType: "assistance", Kg: "14.125"}}},
		},
	}
}

func jsonSession(t *testing.T, session Session) []byte {
	t.Helper()
	data, err := json.Marshal(session)
	if err != nil {
		t.Fatal(err)
	}
	return data
}

func requireBootstrap(t *testing.T, store Store) Bootstrap {
	t.Helper()
	data, err := store.Bootstrap()
	if err != nil {
		t.Fatal(err)
	}
	return data
}

func TestLegacyBlockIsIgnored(t *testing.T) {
	store := fixtureStore(t)
	path := filepath.Join(store.Dir, "plan.yaml")
	replaceFile(t, path, "{start: 2026-09-28, end: 2026-10-04, sets: 2}",
		"{start: 2026-12-01, end: 2026-12-07, sets: 2}")
	withoutBlock := requireBootstrap(t, store)
	rawPlan, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, append(rawPlan, []byte("block: {start: 2026-09-28, end: 2026-11-22}\n")...), 0644); err != nil {
		t.Fatal(err)
	}
	withBlock := requireBootstrap(t, store)
	if !reflect.DeepEqual(withBlock, withoutBlock) {
		t.Fatal("removing the block affected the workout schedule")
	}
	raw, err := json.Marshal(withBlock.Plan)
	if err != nil || bytes.Contains(raw, []byte(`"block":`)) {
		t.Fatalf("legacy block was not omitted: %s (%v)", raw, err)
	}
}

func TestRestSecondsIsOptionalAndBounded(t *testing.T) {
	store := fixtureStore(t)
	path := filepath.Join(store.Dir, "plan.yaml")
	if got := requireBootstrap(t, store).Plan.Workouts[0].RestSeconds; got != nil {
		t.Fatalf("omitted rest_seconds = %d, want nil", *got)
	}
	replaceFile(t, path, "default_sets: 3", "default_sets: 3\n    rest_seconds: 90")
	if got := requireBootstrap(t, store).Plan.Workouts[0].RestSeconds; got == nil || *got != 90 {
		t.Fatalf("rest_seconds = %v, want 90", got)
	}
	for _, value := range []string{"0", "601"} {
		replaceFile(t, path, "rest_seconds: 90", "rest_seconds: "+value)
		if _, err := store.Bootstrap(); err == nil {
			t.Fatalf("rest_seconds %s was accepted", value)
		}
		replaceFile(t, path, "rest_seconds: "+value, "rest_seconds: 90")
	}
}

func TestHistoryAndExport(t *testing.T) {
	store := fixtureStore(t)
	initial := requireBootstrap(t, store)
	if len(initial.Catalog) != 4 || len(initial.Latest) != 4 {
		t.Fatalf("expected distinct Low Row and LowRow: %+v", initial.Catalog)
	}
	assertLatest(t, initial, "leg-raise", Set{Reps: 10, LoadType: "bodyweight"})
	first := testSession(initial.PlanRevision, "12345678-aaaa-4aaa-aaaa-aaaaaaaaaaaa", "2026-10-01T12:00:00Z")
	second := testSession(initial.PlanRevision, "12345678-bbbb-4bbb-bbbb-bbbbbbbbbbbb", "2026-10-01T12:25:00Z")
	second.Exercises[1].Sets[0].Kg = "7.0005"
	second.Exercises = append(second.Exercises, Entry{
		ExerciseID: "gravitron", Name: "Gravitron", Sets: []Set{{Reps: 4, LoadType: "assistance", Kg: "14"}},
	})
	for _, session := range []Session{second, first} {
		path, created, err := store.Save(session, jsonSession(t, session))
		if err != nil || !created {
			t.Fatalf("save %s: created=%v err=%v", path, created, err)
		}
	}
	files, err := store.sessions()
	if err != nil || len(files) != 2 || files[0].UUID != first.UUID || files[0].path == files[1].path {
		t.Fatalf("incorrect session order or short UUID collision: %+v, %v", files, err)
	}
	assertLatest(t, requireBootstrap(t, store), "gravitron", second.Exercises[1].Sets[0])
	var csv bytes.Buffer
	if err := store.Export(&csv); err != nil {
		t.Fatal(err)
	}
	for _, line := range []string{
		"49,1,2025-10-01,LowRow,8x50;7x50",
		"1,1,2026-10-01,Low Row,8x57.5;7x57.5",
		"2,1,2026-10-01,Leg Raise,12x1",
		"2,2,2026-10-01,Gravitron,8x14.125",
		"3,2,2026-10-01,Gravitron,8x7.0005",
	} {
		if !strings.Contains(csv.String(), line+"\n") {
			t.Fatalf("missing %q in CSV:\n%s", line, &csv)
		}
	}
}

func TestHTTPSRetryAfterCorrectionAndPlanChange(t *testing.T) {
	store := fixtureStore(t)
	initial := requireBootstrap(t, store)
	creds, err := loadCredentials(store.Dir)
	if err != nil {
		t.Fatal(err)
	}
	enrolled := testEnrollment(t, store)
	pairing := testClient{CA: creds.CAPEM, Name: creds.TLSName, Token: testToken(1)}
	planPath := filepath.Join(store.Dir, "plan.yaml")
	replaceFile(t, planPath, "57.5", "60")
	session := testSession(initial.PlanRevision, "12345678-aaaa-4aaa-aaaa-aaaaaaaaaaaa", "2026-10-01T12:00:00Z")
	payload := jsonSession(t, session)
	handler := newHandler(store, enrolled, log.New(io.Discard, "", 0))
	first := tlsTestServer(t, handler, creds, "")
	second := tlsTestServer(t, handler, creds, "[::1]:0")
	path := "/v1/sessions/" + session.UUID
	checkUpload := func(server *httptest.Server, wanted int, body []byte) {
		t.Helper()
		status, data, err := requestTLS(t, server, pairing, http.MethodPut, path, body)
		if err != nil || status != wanted {
			t.Fatalf("expected %d, got %d: %s (%v)", wanted, status, data, err)
		}
	}
	// Simulate loss of the acknowledgment.
	checkUpload(first, http.StatusCreated, payload)
	files, err := store.sessions()
	if err != nil || len(files) != 1 {
		t.Fatalf("first write: %+v, %v", files, err)
	}
	replaceFile(t, files[0].path, "14.125", "7.5")
	// The second route points at a different listener and uses the same paired TLS name.
	checkUpload(second, http.StatusOK, payload)
	checkUpload(second, http.StatusConflict, bytes.Replace(payload, []byte("14.125"), []byte("14.5"), 1))
	after, err := store.sessions()
	if err != nil || len(after) != 1 || after[0].SubmissionSHA256 != digest(payload) {
		t.Fatalf("retry or conflict changed stored digest: %+v, %v", after, err)
	}
	status, body, err := requestTLS(t, second, pairing, http.MethodGet, "/v1/bootstrap", nil)
	var snapshot Bootstrap
	if err != nil || status != http.StatusOK || json.Unmarshal(body, &snapshot) != nil || snapshot.PlanRevision == initial.PlanRevision {
		t.Fatalf("bootstrap after plan change: %d %v %s", status, err, body)
	}
	assertLatest(t, snapshot, "gravitron", Set{Reps: 8, LoadType: "assistance", Kg: "7.5"})
	pairing.Token = "wrong"
	if status, _, _ := requestTLS(t, second, pairing, http.MethodGet, "/v1/bootstrap", nil); status != http.StatusUnauthorized {
		t.Fatalf("invalid token returned %d", status)
	}
	pairing.Name = "wrong.internal"
	if _, _, err := requestTLS(t, second, pairing, http.MethodGet, "/v1/bootstrap", nil); err == nil {
		t.Fatal("wrong TLS identity accepted")
	}
}

func TestConcurrentPUTWritesOneSession(t *testing.T) {
	store := fixtureStore(t)
	session := testSession(requireBootstrap(t, store).PlanRevision, "12345678-aaaa-4aaa-aaaa-aaaaaaaaaaaa", "2026-10-01T12:00:00Z")
	first := jsonSession(t, session)
	second := bytes.Replace(first, []byte("14.125"), []byte("13"), 1)
	handler := newHandler(store, testEnrollment(t, store), log.New(io.Discard, "", 0))
	var wg sync.WaitGroup
	statuses := make(chan int, 3)
	for _, payload := range [][]byte{first, first, second} {
		wg.Go(func() {
			request := httptest.NewRequest(http.MethodPut, "/v1/sessions/"+session.UUID, bytes.NewReader(payload))
			request.Header.Set("Authorization", "Bearer "+testToken(1))
			request.Header.Set("Content-Type", "application/json")
			recorder := httptest.NewRecorder()
			handler.ServeHTTP(recorder, request)
			statuses <- recorder.Code
		})
	}
	wg.Wait()
	close(statuses)
	counts := make(map[int]int)
	for status := range statuses {
		counts[status]++
	}
	if counts[http.StatusCreated] != 1 || counts[http.StatusConflict] < 1 {
		t.Fatalf("unexpected statuses: %v", counts)
	}
}

func assertLatest(t *testing.T, snapshot Bootstrap, exerciseID string, set Set) {
	t.Helper()
	for _, result := range snapshot.Latest {
		if result.ExerciseID == exerciseID && result.Sets[0] == set {
			return
		}
	}
	t.Fatalf("expected %s with first set %+v, got %+v", exerciseID, set, snapshot.Latest)
}

func replaceFile(t *testing.T, path, old, new string) {
	t.Helper()
	raw, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	changed := bytes.Replace(raw, []byte(old), []byte(new), 1)
	if bytes.Equal(changed, raw) {
		t.Fatalf("fixture %s did not contain %q", path, old)
	}
	if err := os.WriteFile(path, changed, 0644); err != nil {
		t.Fatal(err)
	}
}

func tlsTestServer(t *testing.T, handler http.Handler, creds credentials, address string) *httptest.Server {
	t.Helper()
	pair, err := creds.issueLeaf(time.Now())
	if err != nil {
		t.Fatal(err)
	}
	server := httptest.NewUnstartedServer(handler)
	if address != "" {
		listener, err := net.Listen("tcp", address)
		if err == nil {
			server.Listener.Close()
			server.Listener = listener
		} else {
			t.Logf("using a second IPv4 listener because IPv6 loopback is unavailable: %v", err)
		}
	}
	server.Config.ErrorLog = log.New(io.Discard, "", 0)
	server.TLS = &tls.Config{Certificates: []tls.Certificate{pair}, MinVersion: tls.VersionTLS12}
	server.StartTLS()
	t.Cleanup(server.Close)
	return server
}

type testClient struct {
	CA    string
	Name  string
	Token string
}

func testToken(value byte) string {
	return base64.RawURLEncoding.EncodeToString(bytes.Repeat([]byte{value}, 32))
}

func testEnrollment(t *testing.T, store Store) *enrollment {
	t.Helper()
	pairing, err := loadEnrollment(store.Dir, time.Now)
	if err != nil {
		t.Fatal(err)
	}
	hash, _ := credentialHash(testToken(1))
	pairing.devices[hash] = true
	return pairing
}

func requestTLS(t *testing.T, server *httptest.Server, pairing testClient, method, path string, body []byte) (int, []byte, error) {
	t.Helper()
	pool := x509.NewCertPool()
	if !pool.AppendCertsFromPEM([]byte(pairing.CA)) {
		t.Fatal("could not import CA")
	}
	transport := &http.Transport{
		TLSClientConfig: &tls.Config{RootCAs: pool, MinVersion: tls.VersionTLS12},
		DialContext: func(ctx context.Context, network, _ string) (net.Conn, error) {
			return (&net.Dialer{}).DialContext(ctx, network, server.Listener.Addr().String())
		},
	}
	defer transport.CloseIdleConnections()
	client := &http.Client{Transport: transport, Timeout: 5 * time.Second}
	request, err := http.NewRequest(method, "https://"+pairing.Name+path, bytes.NewReader(body))
	if err != nil {
		return 0, nil, err
	}
	request.Header.Set("Authorization", "Bearer "+pairing.Token)
	request.Header.Set("Content-Type", "application/json")
	reply, err := client.Do(request)
	if err != nil {
		return 0, nil, err
	}
	defer reply.Body.Close()
	data, err := io.ReadAll(reply.Body)
	return reply.StatusCode, data, err
}
