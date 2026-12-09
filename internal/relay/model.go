package relay

import (
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"io"
	"regexp"
	"slices"
	"strings"
	"time"

	"go.yaml.in/yaml/v3"
)

const SchemaVersion = 1

type Plan struct {
	SchemaVersion int        `json:"schema_version" yaml:"schema_version"`
	Block         Block      `json:"block" yaml:"block"`
	Exercises     []Exercise `json:"exercises" yaml:"exercises"`
	Workouts      []Workout  `json:"workouts" yaml:"workouts"`
}

type Block struct {
	Start string `json:"start" yaml:"start"`
	End   string `json:"end" yaml:"end"`
}

type Exercise struct {
	ID       string `json:"id" yaml:"id"`
	Name     string `json:"name" yaml:"name"`
	LoadType string `json:"load_type" yaml:"load_type"`
}

type Workout struct {
	ID           string        `json:"id" yaml:"id"`
	Name         string        `json:"name" yaml:"name"`
	Weekday      string        `json:"weekday" yaml:"weekday"`
	Optional     bool          `json:"optional" yaml:"optional"`
	Warmup       []string      `json:"warmup" yaml:"warmup"`
	Notes        string        `json:"notes,omitempty" yaml:"notes,omitempty"`
	DefaultSets  int           `json:"default_sets" yaml:"default_sets"`
	SetOverrides []SetOverride `json:"set_overrides" yaml:"set_overrides"`
	Slots        []Slot        `json:"slots" yaml:"slots"`
}

type SetOverride struct {
	Start string `json:"start" yaml:"start"`
	End   string `json:"end" yaml:"end"`
	Sets  int    `json:"sets" yaml:"sets"`
}

type Slot struct {
	ExerciseID string `json:"exercise_id" yaml:"exercise_id"`
	MinReps    int    `json:"min_reps" yaml:"min_reps"`
	MaxReps    int    `json:"max_reps" yaml:"max_reps"`
	StartKg    string `json:"start_kg,omitempty" yaml:"start_kg,omitempty"`
	Superset   string `json:"superset,omitempty" yaml:"superset,omitempty"`
}

type Set struct {
	Reps     int    `json:"reps" yaml:"reps"`
	LoadType string `json:"load_type" yaml:"load_type"`
	Kg       string `json:"kg,omitempty" yaml:"kg,omitempty"`
}

type Entry struct {
	ExerciseID        string `json:"exercise_id" yaml:"exercise_id"`
	Name              string `json:"name" yaml:"name"`
	PlannedExerciseID string `json:"planned_exercise_id,omitempty" yaml:"planned_exercise_id,omitempty"`
	PlannedSlot       *int   `json:"planned_slot,omitempty" yaml:"planned_slot,omitempty"`
	Sets              []Set  `json:"sets" yaml:"sets"`
	LegacySubnumber   int    `json:"-" yaml:"legacy_subnumber,omitempty"`
}

type Session struct {
	SchemaVersion int     `json:"schema_version" yaml:"schema_version"`
	UUID          string  `json:"uuid" yaml:"uuid"`
	Date          string  `json:"date" yaml:"date"`
	CompletedAt   string  `json:"completed_at" yaml:"completed_at,omitempty"`
	PlanRevision  string  `json:"plan_revision" yaml:"plan_revision,omitempty"`
	WorkoutID     string  `json:"workout_id" yaml:"workout_id"`
	Exercises     []Entry `json:"exercises" yaml:"exercises"`
}

type StoredSession struct {
	Session          `yaml:",inline"`
	SubmissionSHA256 string     `yaml:"submission_sha256,omitempty"`
	LegacyCSV        *LegacyCSV `yaml:"legacy_csv,omitempty"`
}

type LegacyCSV struct {
	Date   string `yaml:"date"`
	Number int    `yaml:"number"`
	SHA256 string `yaml:"sha256"`
}

type Result struct {
	ExerciseID string `json:"exercise_id"`
	Date       string `json:"date"`
	Sets       []Set  `json:"sets"`
}

type Bootstrap struct {
	SchemaVersion int        `json:"schema_version"`
	PlanRevision  string     `json:"plan_revision"`
	Plan          Plan       `json:"plan"`
	Catalog       []Exercise `json:"catalog"`
	Latest        []Result   `json:"latest"`
}

var (
	safeID    = regexp.MustCompile(`^[A-Za-z0-9][A-Za-z0-9_-]{0,79}$`)
	uuidRE    = regexp.MustCompile(`^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$`)
	digestRE  = regexp.MustCompile(`^[0-9a-f]{64}$`)
	decimalRE = regexp.MustCompile(`^[0-9]{1,9}(\.[0-9]{1,9})?$`)
)

func validDate(date string) bool {
	parsed, err := time.Parse(time.DateOnly, date)
	return err == nil && parsed.Year() > 0 && parsed.Format(time.DateOnly) == date
}

func validName(name string) bool {
	return strings.TrimSpace(name) != "" && len(name) <= 300 && !strings.ContainsAny(name, "\r\n\x00")
}

func validLoad(loadType, kg string) bool {
	switch loadType {
	case "bodyweight":
		return kg == ""
	case "resistance", "assistance":
		return decimalRE.MatchString(kg)
	default:
		return false
	}
}

func (p Plan) Validate() error {
	if p.SchemaVersion != SchemaVersion {
		return fmt.Errorf("unsupported plan schema version %d", p.SchemaVersion)
	}
	if !validDate(p.Block.Start) || !validDate(p.Block.End) || p.Block.Start > p.Block.End {
		return fmt.Errorf("invalid training block")
	}
	if len(p.Exercises) == 0 || len(p.Workouts) == 0 {
		return fmt.Errorf("plan requires exercises and workouts")
	}
	exercises := make(map[string]Exercise)
	names := make(map[string]bool)
	for _, exercise := range p.Exercises {
		if !safeID.MatchString(exercise.ID) || strings.HasPrefix(exercise.ID, "history-") ||
			!validName(exercise.Name) || names[exercise.Name] || exercises[exercise.ID].ID != "" ||
			!slices.Contains([]string{"bodyweight", "resistance", "assistance"}, exercise.LoadType) {
			return fmt.Errorf("invalid or duplicate exercise %q", exercise.ID)
		}
		exercises[exercise.ID] = exercise
		names[exercise.Name] = true
	}
	workouts := make(map[string]bool)
	for _, workout := range p.Workouts {
		if !safeID.MatchString(workout.ID) || workouts[workout.ID] || !validName(workout.Name) ||
			workout.DefaultSets < 1 || workout.DefaultSets > 100 || len(workout.Slots) == 0 || len(workout.Slots) > 200 {
			return fmt.Errorf("invalid or duplicate workout %q", workout.ID)
		}
		workouts[workout.ID] = true
		if !slices.Contains([]string{"Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"}, workout.Weekday) {
			return fmt.Errorf("invalid weekday for workout %s", workout.ID)
		}
		for i, override := range workout.SetOverrides {
			if !validDate(override.Start) || !validDate(override.End) || override.Start > override.End ||
				override.Start < p.Block.Start || override.End > p.Block.End || override.Sets < 1 || override.Sets > 100 {
				return fmt.Errorf("invalid set override in workout %s", workout.ID)
			}
			for _, previous := range workout.SetOverrides[:i] {
				if override.Start <= previous.End && previous.Start <= override.End {
					return fmt.Errorf("overlapping set overrides in workout %s", workout.ID)
				}
			}
		}
		supersets := make(map[string]int)
		for _, slot := range workout.Slots {
			exercise, found := exercises[slot.ExerciseID]
			if !found || slot.MinReps < 1 || slot.MaxReps < slot.MinReps || slot.MaxReps > 1000 ||
				!validLoad(exercise.LoadType, slot.StartKg) {
				return fmt.Errorf("invalid slot for %q in workout %s", slot.ExerciseID, workout.ID)
			}
			if slot.Superset != "" {
				supersets[slot.Superset]++
			}
		}
		for group, count := range supersets {
			if count < 2 {
				return fmt.Errorf("superset %q in workout %s has only one member", group, workout.ID)
			}
		}
	}
	return nil
}

func (s Session) Validate() error {
	if !digestRE.MatchString(s.PlanRevision) {
		return fmt.Errorf("invalid session metadata")
	}
	if _, err := time.Parse(time.RFC3339Nano, s.CompletedAt); err != nil {
		return fmt.Errorf("invalid completion timestamp")
	}
	return s.validateEntries(false)
}

func (s StoredSession) validate() error {
	source := s.LegacyCSV
	if source == nil {
		if !digestRE.MatchString(s.SubmissionSHA256) {
			return fmt.Errorf("invalid submission digest")
		}
		return s.Session.Validate()
	}
	if !validDate(source.Date) || source.Number < 1 || !digestRE.MatchString(source.SHA256) ||
		s.UUID != legacyUUID(source.Date, source.Number) || s.WorkoutID != legacyWorkoutID ||
		s.CompletedAt != "" || s.PlanRevision != "" || s.SubmissionSHA256 != "" {
		return fmt.Errorf("invalid CSV session provenance")
	}
	return s.Session.validateEntries(true)
}

func (s Session) validateEntries(legacy bool) error {
	if s.SchemaVersion != SchemaVersion || !uuidRE.MatchString(s.UUID) || !validDate(s.Date) || !safeID.MatchString(s.WorkoutID) {
		return fmt.Errorf("invalid session metadata")
	}
	if len(s.Exercises) == 0 || (!legacy && len(s.Exercises) > 200) {
		return fmt.Errorf("session requires 1–200 exercises with working sets")
	}
	usedSlots := make(map[int]bool)
	lastSubnumber := 0
	for _, entry := range s.Exercises {
		if !safeID.MatchString(entry.ExerciseID) || !validName(entry.Name) || len(entry.Sets) == 0 ||
			(!legacy && len(entry.Sets) > 200) {
			return fmt.Errorf("invalid session exercise %q", entry.ExerciseID)
		}
		if legacy {
			if entry.LegacySubnumber <= lastSubnumber || entry.PlannedExerciseID != "" || entry.PlannedSlot != nil {
				return fmt.Errorf("invalid or unordered CSV exercise position %d", entry.LegacySubnumber)
			}
			lastSubnumber = entry.LegacySubnumber
		} else if entry.LegacySubnumber != 0 {
			return fmt.Errorf("phone session contains CSV exercise positions")
		}
		if entry.PlannedSlot == nil {
			if entry.PlannedExerciseID != "" {
				return fmt.Errorf("planned exercise requires a slot")
			}
		} else {
			slot := *entry.PlannedSlot
			if slot < 0 || usedSlots[slot] || !safeID.MatchString(entry.PlannedExerciseID) {
				return fmt.Errorf("invalid or duplicate planned slot %d", slot)
			}
			usedSlots[slot] = true
		}
		for _, set := range entry.Sets {
			if set.Reps < 1 || set.Reps > 1000 || !validLoad(set.LoadType, set.Kg) {
				return fmt.Errorf("invalid working set for %q", entry.Name)
			}
		}
	}
	return nil
}

func decodeYAML(data []byte, out any) error {
	decoder := yaml.NewDecoder(bytes.NewReader(data))
	decoder.KnownFields(true)
	if err := decoder.Decode(out); err != nil {
		return err
	}
	if err := decoder.Decode(new(any)); err != io.EOF {
		return fmt.Errorf("expected exactly one YAML document")
	}
	return nil
}

func digest(data []byte) string {
	sum := sha256.Sum256(data)
	return hex.EncodeToString(sum[:])
}
