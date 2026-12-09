package relay

import (
	"bytes"
	"encoding/json"
	"encoding/pem"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

func TestPairingEnrollmentAndRestart(t *testing.T) {
	store := fixtureStore(t)
	creds, err := loadCredentials(store.Dir)
	if err != nil {
		t.Fatal(err)
	}
	ca, _ := pem.Decode([]byte(creds.CAPEM))

	var clock atomic.Int64
	clock.Store(time.Now().Unix())
	now := func() time.Time { return time.Unix(clock.Load(), 0) }
	pairing, err := loadEnrollment(store.Dir, now)
	if err != nil {
		t.Fatal(err)
	}
	code, expires, err := pairing.createCode("192.0.2.1:9443", ca.Bytes)
	if err != nil || expires.Sub(now()) != 5*time.Minute || code.CA != digest(ca.Bytes) {
		t.Fatalf("invalid invitation: expiry %v, error %v", expires, err)
	}
	var terminal bytes.Buffer
	if err := writePairingQR(&terminal, code, expires); err != nil {
		t.Fatal(err)
	}
	if text := terminal.String(); !strings.Contains(text, "192.0.2.1:9443") ||
		!strings.ContainsRune(text, '▀') || strings.Contains(text, code.Invite) {
		t.Fatal("expected a rendered QR code and advertised address")
	}

	logger := log.New(io.Discard, "", 0)
	server := tlsTestServer(t, newHandler(store, pairing, logger), creds, "")
	client := testClient{CA: creds.CAPEM, Name: creds.TLSName, Token: testToken(2)}
	redeem := func(invite, token string, expected int) {
		t.Helper()
		body, err := json.Marshal(map[string]string{"invite": invite, "device_token": token})
		if err != nil {
			t.Fatal(err)
		}
		status, _, err := requestTLS(t, server, client, http.MethodPost, "/v1/pair/redeem", body)
		if err != nil || status != expected {
			t.Fatalf("pairing returned %d, want %d: %v", status, expected, err)
		}
	}

	if status, _, err := requestTLS(t, server, client, http.MethodGet, "/v1/bootstrap", nil); err != nil ||
		status != http.StatusUnauthorized {
		t.Fatalf("unpaired bootstrap: %d, %v", status, err)
	}
	redeem(testToken(3), client.Token, http.StatusUnauthorized)
	redeem(code.Invite, code.Invite, http.StatusBadRequest)
	redeem(code.Invite, client.Token, http.StatusNoContent)
	redeem(code.Invite, client.Token, http.StatusNoContent)
	redeem(code.Invite, testToken(3), http.StatusConflict)
	clock.Store(expires.Unix())
	redeem(code.Invite, client.Token, http.StatusGone)

	files, err := os.ReadDir(filepath.Join(store.Dir, ".setrelay", "devices"))
	hash, _ := credentialHash(client.Token)
	if err != nil || len(files) != 1 || files[0].Name() != hash+".device" {
		t.Fatalf("expected a single stored credential hash: %v, %v", files, err)
	}
	restarted, err := loadEnrollment(store.Dir, now)
	if err != nil {
		t.Fatal(err)
	}
	restartedServer := tlsTestServer(t, newHandler(store, restarted, logger), creds, "")
	if status, _, err := requestTLS(t, restartedServer, client, http.MethodGet, "/v1/bootstrap", nil); err != nil ||
		status != http.StatusOK {
		t.Fatalf("paired bootstrap after restart: %d, %v", status, err)
	}

	other, err := newCredentials(now())
	if err != nil {
		t.Fatal(err)
	}
	client.CA = other.CAPEM
	if _, _, err := requestTLS(t, restartedServer, client, http.MethodGet, "/v1/bootstrap", nil); err == nil {
		t.Fatal("accepted an unrelated CA")
	}
}

func TestPairingAddressUsesAdvertisedPort(t *testing.T) {
	bound := &net.TCPAddr{IP: net.ParseIP("192.0.2.12"), Port: 31000}
	if addr, err := advertisedAddress(bound, ""); err != nil || addr != "192.0.2.12:31000" {
		t.Fatalf("bound address = %q, %v", addr, err)
	}
	if addr, err := advertisedAddress(bound, "[2001:db8::2]:8443"); err != nil || addr != "[2001:db8::2]:8443" {
		t.Fatalf("explicit address = %q, %v", addr, err)
	}
	if _, err := advertisedAddress(bound, "https://example.test:8443"); err == nil {
		t.Fatal("accepted URL where only a host and port are allowed")
	}
}
