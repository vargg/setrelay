package relay

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"slices"
	"strconv"
	"strings"
)

const legacyWorkoutID = "legacy"

type ImportResult struct {
	Created  int
	Existing int
}

func legacyUUID(date string, number int) string {
	sum := sha256.Sum256([]byte("setrelay/legacy-csv/v1/" + date + "/" + strconv.Itoa(number)))
	sum[6] = sum[6]&0x0f | 0x80 // Version 8, derived from the source session key.
	sum[8] = sum[8]&0x3f | 0x80
	id := hex.EncodeToString(sum[:16])
	return id[:8] + "-" + id[8:12] + "-" + id[12:16] + "-" + id[16:20] + "-" + id[20:]
}

func historicalExerciseID(name string) string {
	return "history-" + digest([]byte(name))[:32]
}

// legacySessions receives rows sorted by date, number and exercise position.
func legacySessions(rows []legacyRow, plannedIDs map[string]string) ([]sessionFile, error) {
	var sessions []sessionFile
	for len(rows) > 0 {
		first := rows[0]
		end := 1
		for end < len(rows) && rows[end].date == first.date && rows[end].number == first.number {
			end++
		}
		group := rows[:end]
		rows = rows[end:]
		session := Session{
			SchemaVersion: SchemaVersion,
			UUID:          legacyUUID(first.date, first.number),
			Date:          first.date,
			WorkoutID:     legacyWorkoutID,
		}
		records := make([][]string, 0, len(group))
		for _, row := range group {
			id := plannedIDs[row.name]
			if id == "" {
				id = historicalExerciseID(row.name)
			}
			session.Exercises = append(session.Exercises, Entry{
				ExerciseID: id, Name: row.name, Sets: row.sets, LegacySubnumber: row.pos,
			})
			records = append(records, row.fields)
		}
		raw, err := json.Marshal(records)
		if err != nil {
			return nil, err
		}
		stored := StoredSession{
			Session:   session,
			LegacyCSV: &LegacyCSV{Date: first.date, Number: first.number, SHA256: digest(raw)},
		}
		if err := stored.validate(); err != nil {
			return nil, fmt.Errorf("%s.csv session %d on %s: %w", first.date[:4], first.number, first.date, err)
		}
		sessions = append(sessions, sessionFile{StoredSession: stored, csvRows: group})
	}
	return sessions, nil
}

func (s Store) history() ([]sessionFile, error) {
	files, err := s.sessions()
	if err != nil {
		return nil, err
	}
	rows, err := s.legacy()
	if err != nil {
		return nil, err
	}
	fallback, err := legacySessions(rows, nil)
	if err != nil {
		return nil, err
	}
	imported := make(map[string]int)
	for i, session := range files {
		if session.LegacyCSV != nil {
			imported[session.UUID] = i
		}
	}
	for _, session := range fallback {
		if i, found := imported[session.UUID]; found {
			// YAML supplies the workout. Raw rows can preserve formatting in the CSV export.
			files[i].csvRows = session.csvRows
		} else {
			files = append(files, session)
		}
	}
	slices.SortFunc(files, compareSessions)
	return files, nil
}

func compareSessions(a, b sessionFile) int {
	if c := strings.Compare(a.Date, b.Date); c != 0 {
		return c
	}
	switch {
	case a.LegacyCSV != nil && b.LegacyCSV != nil:
		if a.LegacyCSV.Number != b.LegacyCSV.Number {
			return a.LegacyCSV.Number - b.LegacyCSV.Number
		}
	case a.LegacyCSV != nil:
		return -1
	case b.LegacyCSV != nil:
		return 1
	default:
		if c := a.completed.Compare(b.completed); c != 0 {
			return c
		}
	}
	return strings.Compare(a.UUID, b.UUID)
}

func (s Store) ImportCSV() (ImportResult, error) {
	var result ImportResult
	lock, err := s.lock()
	if err != nil {
		return result, err
	}
	defer lock.Close()
	plannedIDs := make(map[string]string)
	plan, err := s.LoadPlan()
	if err != nil && !errors.Is(err, fs.ErrNotExist) {
		return result, err
	}
	for _, exercise := range plan.Exercises {
		plannedIDs[exercise.Name] = exercise.ID
	}
	rows, err := s.legacy()
	if err != nil {
		return result, err
	}
	pending, err := legacySessions(rows, plannedIDs)
	if err != nil {
		return result, err
	}
	files, err := s.sessions()
	if err != nil {
		return result, err
	}
	existing := make(map[string]sessionFile)
	for _, file := range files {
		existing[file.UUID] = file
	}
	var newFiles []StoredSession
	for _, session := range pending {
		file, found := existing[session.UUID]
		if !found {
			newFiles = append(newFiles, session.StoredSession)
			continue
		}
		if file.LegacyCSV == nil || *file.LegacyCSV != *session.LegacyCSV {
			return result, fmt.Errorf("CSV session %d on %s conflicts with %s", session.LegacyCSV.Number, session.LegacyCSV.Date, file.path)
		}
		result.Existing++
	}
	for _, session := range newFiles {
		if _, err := s.writeSession(session); err != nil {
			return result, err
		}
		result.Created++
	}
	return result, nil
}
