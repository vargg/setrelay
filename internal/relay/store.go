package relay

import (
	"encoding/csv"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"os"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	"go.yaml.in/yaml/v3"
)

var ErrConflict = errors.New("session UUID already exists with different content")

type Store struct {
	Dir string
}

type legacyRow struct {
	number int
	pos    int
	date   string
	name   string
	sets   []Set
	fields []string
}

type sessionFile struct {
	StoredSession
	path      string
	completed time.Time
	csvRows   []legacyRow
}

var legacyHeader = []string{"number", "subnumber", "date", "exersize", "sets"}

func (s Store) LoadPlan() (Plan, error) {
	var plan Plan
	data, err := os.ReadFile(filepath.Join(s.Dir, "plan.yaml"))
	if err != nil {
		return plan, err
	}
	// The old block field remains readable in existing YAML files.
	var source struct {
		Plan        `yaml:",inline"`
		LegacyBlock yaml.Node `yaml:"block"`
	}
	if err := decodeYAML(data, &source); err != nil {
		return plan, fmt.Errorf("plan.yaml: %w", err)
	}
	plan = source.Plan
	if err := plan.Validate(); err != nil {
		return plan, fmt.Errorf("plan.yaml: %w", err)
	}
	for i := range plan.Workouts {
		plan.Workouts[i].Warmup = nonNil(plan.Workouts[i].Warmup)
		plan.Workouts[i].SetOverrides = nonNil(plan.Workouts[i].SetOverrides)
	}
	return plan, nil
}

func nonNil[T any](items []T) []T {
	if items == nil {
		return []T{}
	}
	return items
}

func legacySet(name, raw string) (Set, error) {
	reps, kg, ok := strings.Cut(raw, "x")
	count, err := strconv.Atoi(strings.TrimSpace(reps))
	kg = strings.ReplaceAll(strings.TrimSpace(kg), ",", ".")
	load := "resistance"
	switch {
	case name == "Gravitron":
		load = "assistance"
	case name == "Leg Raise" && kg == "1":
		load, kg = "bodyweight", ""
	}
	if !ok || err != nil || count < 1 || count > 1000 || !validLoad(load, kg) {
		return Set{}, fmt.Errorf("invalid legacy set %q for %q", raw, name)
	}
	return Set{Reps: count, LoadType: load, Kg: kg}, nil
}

func readCSV(path, year string) ([]legacyRow, error) {
	file, err := os.Open(path)
	if err != nil {
		return nil, err
	}
	defer file.Close()
	reader := csv.NewReader(file)
	reader.FieldsPerRecord = len(legacyHeader)
	header, err := reader.Read()
	if err != nil || !slices.Equal(header, legacyHeader) {
		return nil, fmt.Errorf("expected CSV header %v", legacyHeader)
	}
	var rows []legacyRow
	for line := 2; ; line++ {
		fields, err := reader.Read()
		if err == io.EOF {
			break
		}
		if err != nil {
			return nil, fmt.Errorf("record %d: %w", line, err)
		}
		number, nerr := strconv.Atoi(fields[0])
		pos, perr := strconv.Atoi(fields[1])
		if nerr != nil || perr != nil || number < 1 || pos < 1 || !validDate(fields[2]) ||
			fields[2][:4] != year || !validName(fields[3]) || !utf8.ValidString(fields[3]) {
			return nil, fmt.Errorf("record %d: invalid session number, position, date, or name", line)
		}
		row := legacyRow{number: number, pos: pos, date: fields[2], name: fields[3], fields: fields}
		for _, raw := range strings.Split(fields[4], ";") {
			set, err := legacySet(row.name, raw)
			if err != nil {
				return nil, fmt.Errorf("record %d: %w", line, err)
			}
			row.sets = append(row.sets, set)
		}
		rows = append(rows, row)
	}
	return rows, nil
}

func (s Store) legacy() ([]legacyRow, error) {
	entries, err := os.ReadDir(filepath.Join(s.Dir, "log"))
	if errors.Is(err, fs.ErrNotExist) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	var rows []legacyRow
	for _, entry := range entries {
		name := entry.Name()
		if entry.IsDir() || len(name) != 8 || !strings.HasSuffix(name, ".csv") {
			continue
		}
		year := name[:4]
		if !validDate(year + "-01-01") {
			continue
		}
		path := filepath.Join(s.Dir, "log", name)
		yearRows, err := readCSV(path, year)
		if err != nil {
			return nil, fmt.Errorf("%s: %w", path, err)
		}
		rows = append(rows, yearRows...)
	}
	slices.SortStableFunc(rows, func(a, b legacyRow) int {
		if c := strings.Compare(a.date, b.date); c != 0 {
			return c
		}
		if a.number != b.number {
			return a.number - b.number
		}
		return a.pos - b.pos
	})
	return rows, nil
}

func (s Store) sessions() ([]sessionFile, error) {
	root := filepath.Join(s.Dir, "log", "sessions")
	var sessions []sessionFile
	seen := make(map[string]string)
	err := filepath.WalkDir(root, func(path string, entry fs.DirEntry, err error) error {
		if errors.Is(err, fs.ErrNotExist) && path == root {
			return nil
		}
		if err != nil {
			return err
		}
		if entry.IsDir() || !slices.Contains([]string{".yaml", ".yml"}, filepath.Ext(path)) {
			return nil
		}
		if !entry.Type().IsRegular() {
			return fmt.Errorf("session file is not a regular file: %s", path)
		}
		raw, err := os.ReadFile(path)
		if err != nil {
			return err
		}
		file := sessionFile{path: path}
		if err := decodeYAML(raw, &file.StoredSession); err != nil {
			return fmt.Errorf("%s: %w", path, err)
		}
		if err := file.StoredSession.validate(); err != nil {
			return fmt.Errorf("%s: %w", path, err)
		}
		if original, ok := seen[file.UUID]; ok {
			return fmt.Errorf("duplicate session UUID in %s and %s", original, path)
		}
		seen[file.UUID] = path
		if file.LegacyCSV == nil {
			file.completed, _ = time.Parse(time.RFC3339Nano, file.CompletedAt)
		}
		sessions = append(sessions, file)
		return nil
	})
	slices.SortFunc(sessions, compareSessions)
	return sessions, err
}

func (s Store) Bootstrap() (Bootstrap, error) {
	plan, err := s.LoadPlan()
	if err != nil {
		return Bootstrap{}, err
	}
	encoded, err := json.Marshal(plan)
	if err != nil {
		return Bootstrap{}, err
	}
	sessions, err := s.history()
	if err != nil {
		return Bootstrap{}, err
	}
	byName := make(map[string]Exercise)
	byID := make(map[string]Exercise)
	for _, exercise := range plan.Exercises {
		byName[exercise.Name] = exercise
		byID[exercise.ID] = exercise
	}
	latest := make(map[string]Result)
	latestSource := make(map[string]string)
	add := func(source, id, name, date string, sets []Set) {
		exercise, ok := byID[id]
		if !ok {
			exercise, ok = byName[name]
		}
		if !ok {
			exercise = Exercise{ID: historicalExerciseID(name), Name: name, LoadType: sets[0].LoadType}
			byName[name] = exercise
			byID[exercise.ID] = exercise
		}
		if previous, ok := latest[exercise.ID]; !ok || previous.Date <= date {
			if latestSource[exercise.ID] == source {
				previous.Sets = slices.Concat(previous.Sets, sets)
				latest[exercise.ID] = previous
				return
			}
			latestSource[exercise.ID] = source
			latest[exercise.ID] = Result{ExerciseID: exercise.ID, Date: date, Sets: sets}
			if strings.HasPrefix(exercise.ID, "history-") {
				exercise.LoadType = sets[0].LoadType
				byName[exercise.Name] = exercise
				byID[exercise.ID] = exercise
			}
		}
	}
	for _, session := range sessions {
		for _, entry := range session.Exercises {
			add(session.UUID, entry.ExerciseID, entry.Name, session.Date, entry.Sets)
		}
	}
	out := Bootstrap{SchemaVersion: SchemaVersion, PlanRevision: digest(encoded), Plan: plan, Catalog: []Exercise{}, Latest: []Result{}}
	for _, exercise := range byName {
		out.Catalog = append(out.Catalog, exercise)
		if result, ok := latest[exercise.ID]; ok {
			out.Latest = append(out.Latest, result)
		}
	}
	slices.SortFunc(out.Catalog, func(a, b Exercise) int { return strings.Compare(a.Name, b.Name) })
	slices.SortFunc(out.Latest, func(a, b Result) int { return strings.Compare(a.ExerciseID, b.ExerciseID) })
	return out, nil
}

func (s Store) Export(out io.Writer) error {
	sessions, err := s.history()
	if err != nil {
		return err
	}
	numbers := make(map[string]int)
	for _, session := range sessions {
		if session.LegacyCSV != nil {
			year := session.Date[:4]
			numbers[year] = max(numbers[year], session.LegacyCSV.Number)
		}
	}
	writer := csv.NewWriter(out)
	if err := writer.Write(legacyHeader); err != nil {
		return err
	}
	for _, session := range sessions {
		var number int
		if session.LegacyCSV != nil {
			number = session.LegacyCSV.Number
		} else {
			year := session.Date[:4]
			numbers[year]++
			number = numbers[year]
		}
		for i, entry := range session.Exercises {
			if err := writer.Write(exportRow(session, number, i, entry)); err != nil {
				return err
			}
		}
	}
	writer.Flush()
	return writer.Error()
}

func exportRow(session sessionFile, number, index int, entry Entry) []string {
	position := index + 1
	if session.LegacyCSV != nil {
		position = entry.LegacySubnumber
		for _, original := range session.csvRows {
			if original.pos == position && original.date == session.Date &&
				original.name == entry.Name && slices.Equal(original.sets, entry.Sets) {
				return original.fields
			}
		}
	}
	sets := make([]string, 0, len(entry.Sets))
	for _, set := range entry.Sets {
		kg := set.Kg
		if set.LoadType == "bodyweight" {
			kg = "1"
		}
		sets = append(sets, strconv.Itoa(set.Reps)+"x"+kg)
	}
	return []string{strconv.Itoa(number), strconv.Itoa(position), session.Date, entry.Name, strings.Join(sets, ";")}
}

// Save assumes the serving process owns the data-directory lock and serializes calls.
func (s Store) Save(session Session, raw []byte) (path string, created bool, err error) {
	if err := session.Validate(); err != nil {
		return "", false, err
	}
	submission := digest(raw)
	sessions, err := s.sessions()
	if err != nil {
		return "", false, err
	}
	for _, file := range sessions {
		if file.UUID != session.UUID {
			continue
		}
		if file.SubmissionSHA256 != submission {
			return "", false, ErrConflict
		}
		return file.path, false, syncDirectory(filepath.Dir(file.path))
	}
	path, err = s.writeSession(StoredSession{Session: session, SubmissionSHA256: submission})
	return path, err == nil, err
}

func (s Store) writeSession(session StoredSession) (string, error) {
	root, err := filepath.Abs(s.Dir)
	if err != nil {
		return "", err
	}
	dir := filepath.Join(root, "log", "sessions", session.Date[:4], session.Date[5:7])
	if err := makeSessionDir(root, dir); err != nil {
		return "", err
	}
	encoded, err := yaml.Marshal(session)
	if err != nil {
		return "", err
	}
	prefix := session.Date + "-" + session.WorkoutID + "-"
	suffix := strings.ReplaceAll(session.UUID, "-", "")
	for length := 8; length <= len(suffix); length += 4 {
		path := filepath.Join(dir, prefix+suffix[:length]+".yaml")
		err := atomicCreate(path, encoded, 0644)
		if errors.Is(err, fs.ErrExist) {
			continue
		}
		return path, err
	}
	return "", fmt.Errorf("all filename suffixes are already in use")
}

func makeSessionDir(root, dir string) error {
	if err := os.MkdirAll(dir, 0755); err != nil {
		return err
	}
	for parent := filepath.Dir(dir); ; parent = filepath.Dir(parent) {
		if err := syncDirectory(parent); err != nil {
			return err
		}
		if parent == root {
			return nil
		}
	}
}

func atomicCreate(path string, data []byte, mode fs.FileMode) error {
	dir := filepath.Dir(path)
	file, err := os.CreateTemp(dir, ".setrelay-*")
	if err != nil {
		return err
	}
	defer os.Remove(file.Name())
	err = file.Chmod(mode)
	if err == nil {
		_, err = file.Write(data)
	}
	if err == nil {
		err = file.Sync()
	}
	if closeErr := file.Close(); err == nil {
		err = closeErr
	}
	if err != nil {
		return err
	}
	if err := os.Link(file.Name(), path); err != nil {
		return err
	}
	return syncDirectory(dir)
}

func syncDirectory(path string) error {
	dir, err := os.Open(path)
	if err != nil {
		return err
	}
	defer dir.Close()
	return dir.Sync()
}
