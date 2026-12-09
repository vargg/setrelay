package relay

import (
	"bytes"
	"os"
	"path/filepath"
	"reflect"
	"strings"
	"testing"
)

func TestImportCSVRoundTrip(t *testing.T) {
	store := fixtureStore(t)
	csvPath := filepath.Join(store.Dir, "log", "2026.csv")
	file, err := os.OpenFile(csvPath, os.O_APPEND|os.O_WRONLY, 0644)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := file.WriteString("1,3,2026-10-04,Low Row,\"8x57,125\"\n"); err != nil {
		t.Fatal(err)
	}
	if err := file.Close(); err != nil {
		t.Fatal(err)
	}
	before := requireBootstrap(t, store)
	var original bytes.Buffer
	if err := store.Export(&original); err != nil {
		t.Fatal(err)
	}
	result, err := store.ImportCSV()
	if err != nil || result != (ImportResult{Created: 3}) {
		t.Fatalf("import: %+v, %v", result, err)
	}
	files, err := store.sessions()
	if err != nil || len(files) != 3 {
		t.Fatalf("imported files: %+v, %v", files, err)
	}
	last := files[2]
	if last.UUID == files[1].UUID || last.LegacyCSV.Number != files[1].LegacyCSV.Number ||
		last.Exercises[0].LegacySubnumber != 3 || last.Exercises[0].ExerciseID != "row" ||
		last.Exercises[0].Sets[0].Kg != "57.125" || last.CompletedAt != "" || last.PlanRevision != "" {
		t.Fatalf("lost source data: %+v", last)
	}
	result, err = store.ImportCSV()
	if err != nil || result != (ImportResult{Existing: 3}) {
		t.Fatalf("repeat import: %+v, %v", result, err)
	}
	var after bytes.Buffer
	if err := store.Export(&after); err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(original.Bytes(), after.Bytes()) {
		t.Fatalf("CSV round trip changed result:\n%s\n%s", &original, &after)
	}
	if current := requireBootstrap(t, store); !reflect.DeepEqual(before, current) {
		t.Fatalf("bootstrap changed: before=%+v, after=%+v", before, current)
	}

	// Corrections belong in the YAML and are preserved on subsequent imports.
	replaceFile(t, last.path, "57.125", "60.125")
	if _, err := store.ImportCSV(); err != nil {
		t.Fatal(err)
	}
	assertLatest(t, requireBootstrap(t, store), "row", Set{Reps: 8, LoadType: "resistance", Kg: "60.125"})
	after.Reset()
	if err := store.Export(&after); err != nil {
		t.Fatal(err)
	}
	if strings.Count(after.String(), "2026-10-04") != 1 ||
		!strings.Contains(after.String(), "1,3,2026-10-04,Low Row,8x60.125\n") {
		t.Fatalf("expected only the corrected row:\n%s", &after)
	}

	// Changing the source is detectable without overwriting the YAML.
	replaceFile(t, csvPath, "57,125", "57,25")
	if _, err := store.ImportCSV(); err == nil {
		t.Fatal("import accepted changed source")
	}
	if err := os.Remove(csvPath); err != nil {
		t.Fatal(err)
	}
	if err := os.Remove(filepath.Join(store.Dir, "log", "2025.csv")); err != nil {
		t.Fatal(err)
	}
	withoutCSV := requireBootstrap(t, store)
	assertLatest(t, withoutCSV, "leg-raise", Set{Reps: 10, LoadType: "bodyweight"})
	assertLatest(t, withoutCSV, "gravitron", Set{Reps: 8, LoadType: "assistance", Kg: "14"})
	assertLatest(t, withoutCSV, "row", Set{Reps: 8, LoadType: "resistance", Kg: "60.125"})
}
