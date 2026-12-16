# Write and update `plan.yaml`

Put `plan.yaml` at the root of the directory you pass to `--data-dir`. Use one YAML document with `schema_version: 1`, an `exercises` list, and a `workouts` list. Use the field names shown here. SetRelay reports unknown fields as errors. An older top-level `block` can stay in the file for reference and has no effect on your training dates.

## Example

```yaml
schema_version: 1
exercises:
  - id: low-row
    name: Low Row
    load_type: resistance
  - id: assisted-pull-up
    name: Assisted Pull-up
    load_type: assistance
  - id: leg-raise
    name: Leg Raise
    load_type: bodyweight

workouts:
  - id: A
    name: Upper body and core
    weekday: Monday
    optional: false
    warmup:
      - Five minutes on the elliptical
    notes: Rest 90 seconds between sets.
    default_sets: 3
    rest_seconds: 90
    set_overrides:
      - start: "2027-01-04"
        end: "2027-01-10"
        sets: 2
    slots:
      - exercise_id: low-row
        min_reps: 6
        max_reps: 10
        start_kg: "57.5"
      - exercise_id: assisted-pull-up
        min_reps: 6
        max_reps: 10
        start_kg: "14"
        superset: pull-up-and-core
      - exercise_id: leg-raise
        min_reps: 10
        max_reps: 15
        superset: pull-up-and-core
```

## Field rules

- **Exercises.** Each exercise needs an `id`, `name`, and `load_type`. Give exercises unique IDs and unique names. Keep the ID stable when renaming a movement so workouts recorded under that ID stay linked. Preserve exact names when matching older CSV history. Use `resistance` for weight lifted, `assistance` for machine assistance, or `bodyweight` for unloaded movements.
- **Workouts.** Each workout needs a unique `id`, a `name`, an English `weekday` such as `Monday`, `default_sets` from 1 to 100, and 1 to 200 `slots` in exercise order. The app displays the configured name and uses the weekday to suggest a workout. Start any workout today or choose **Log for another date** in its preview. You can omit `optional`, `warmup`, `notes`, `rest_seconds`, and `set_overrides`. Use `optional: true` to mark a workout optional and `warmup` for a list of instructions. Set `rest_seconds` from 1 to 600 to show a rest countdown on the phone after each new set is saved. Leave it out for no countdown.
- **IDs and names.** IDs can use 1 to 80 ASCII letters, digits, underscores, or hyphens, starting with a letter or digit. Exercise IDs starting with `history-` are reserved. Use nonblank, single-line names of up to 300 UTF-8 bytes.
- **Slots.** `exercise_id` must match an exercise in the list. Set `min_reps` and `max_reps` to whole numbers from 1 to 1,000, with the maximum at least the minimum. For resistance and assistance, give `start_kg` in kilograms as a quoted decimal such as `"57.5"`, with up to nine digits on either side of the decimal point. Omit it for bodyweight. Repeat the same optional `superset` label on at least two slots in the workout to group them.
- **Set overrides.** Each override gives `start` and `end` dates in `YYYY-MM-DD` format and `sets` from 1 to 100. Both dates count. Keep ranges within a workout disjoint. Dates outside the ranges use `default_sets`.

## Change an existing plan

1. Edit `plan.yaml` in the server's data directory. Keep exercise IDs for movements you want to track across plan changes.
2. Validate it from your computer. From the source checkout, run the command below. Use `./setrelay` instead of `./bin/setrelay` if you downloaded the binary into the current directory.

   ```sh
   ./bin/setrelay validate --data-dir "$HOME/notes/workoutlog"
   ```

3. On each phone, tap **Sync → Sync now**. The server reads the saved file for that download, so you can leave it running. If the download fails, the app keeps its previous plan. Fix the reported error and sync again.

Workouts you start after a successful sync use the updated plan. A workout already in progress keeps the plan it started with, and queued workouts can still upload against their original plan. If you change `start_kg`, the app still uses a matching previous working load to prefill sets when it has one. The new planned load remains visible.
