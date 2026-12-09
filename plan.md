# SetRelay v1 implementation plan

## Project and development setup

**SetRelay** is the app name. Use `setrelay` for the new source directory and the CLI executable. The source repository contains the Go CLI, Kotlin Android app, tests, and release workflow. The existing `~/notes/workoutlog` repository is the data directory. The CLI takes an explicit `--data-dir` so it can run from anywhere.

- **Go:** Install the toolchain with `brew install go`, then check `go version`. The root module uses Go 1.25 or newer. The published CLI is a standalone executable. [Homebrew Go formula](https://formulae.brew.sh/formula/go)
- **Android:** Use Apple-silicon Android Studio and its bundled JetBrains Runtime as the Gradle JDK. Install SDK Platform 37.0, Build-Tools 37.0.0, and Platform-Tools. Build with the root `./gradlew`. The scaffold compiles against API 37.0, targets API 36, and supports devices on API 26 or later. Add and test the Android 17 LAN runtime permission before raising the target to API 37. For the first device smoke test, use a phone with USB debugging enabled. [Android Studio setup](https://developer.android.com/studio/install) · [Gradle JDK setup](https://developer.android.com/build/jdks) · [Android 17 LAN access](https://developer.android.com/about/versions/17/behavior-changes-17#local-network-permission) · [Testing on a phone](https://developer.android.com/studio/run/device)
- **Skills:** See [AGENTS.md](AGENTS.md) for the selected local skills and when to use them.

## Main use cases

1. **Prepare at home.** Edit `plan.yaml` in the data repo. Start the CLI with `serve --pair` and scan the code under **Connection** on the phone. The app pairs and downloads the plan and latest result for each exercise. Use **Sync** for subsequent transfers.
2. **Train offline.** Pick A–D, view targets and warm-up instructions, and record working sets as you go. Save each set immediately and resume after closing the app. Allow skipped exercises, extra sets, and substitutions or additions from the plan and historical exercise catalog.
3. **Review and sync.** Finish the workout and review the recorded sets. Delete a completed workout before its first upload attempt. Open **Connection** and tap **Sync** when the server is reachable. The phone shows pending and synced workouts it recorded, and the CLI prints the resulting files for Git review. Make corrections after sync in the Mac’s YAML file.

## Data schemas

| Where | Format | Contents |
|---|---|---|
| Mac plan | `plan.yaml` | Schema version, stable exercise IDs and exact log names, ordered workout slots, set and rep targets, starting loads, warm-up instructions, superset groups, and dated set-count overrides. Workouts are selectable on any date, and each set-count override uses its own date range. Older `block` stanzas are ignored. |
| Mac workouts | One YAML file per session under `log/sessions/YYYY/MM/` | Schema version, full session UUID, local workout date, completion timestamp, plan revision, workout ID, original submission digest, and ordered exercise entries. Each entry records the actual exercise, the planned exercise and slot when applicable, and its working sets. The filename includes the date, workout ID, and a UUID suffix. |
| Android | Private SQLite database managed by Room | Cached plan and exercise catalog, latest result per exercise, workouts recorded on the phone, and upload state. Store session, exercise, and set rows so a set can be saved independently. [Android Room documentation](https://developer.android.com/training/data-storage/room) |
| Transfer | Versioned JSON over HTTPS | Download the plan and latest results. Upload one completed workout per request. |

Each working set stores reps and a load type. Use **resistance** for values such as `57.5 kg`, **assistance** for values such as `14 kg` on Gravitron, and **bodyweight** with no kilogram value for Leg Raise. Preserve decimal loads exactly across JSON, YAML, and SQLite.

- **Plan conversion.** Preserve the two-set overrides in weeks 1 and 8, both supersets, and the optional D workout. Give calf raises performed on the Leg Press their own exercise ID. The existing `Seated Calf Raise` history names a separate movement.
- **Legacy CSV.** Both files use the exact header `number,subnumber,date,exersize,sets` and semicolon-separated `repsxload` sets. Session numbering restarts each year. Preserve existing rows and exact exercise names, including `LowRow` and `Low Row`. Interpret legacy Leg Raise `x1` as bodyweight and export bodyweight sets using that convention. Interpret Gravitron loads as assistance. Allocate new session numbers after the last legacy number for that year in deterministic session order.
- **CSV import.** Group rows by date and original session number. Write each group as its own YAML session with a stable UUID, `legacy` workout ID, source provenance, and original exercise positions. Historical records omit completion timestamps, plan revisions, and upload digests. Prefer the YAML for imported sessions and continue reading any sessions that still exist only in CSV.
- **History order.** Use the workout's local date first. On the same day, order historical sessions by their original session number and phone sessions by completion timestamp, then UUID. Place historical sessions before phone sessions on the same day. File modification time has no effect on which result appears as latest.
- **Room.** Use the UUID as the session primary key. Use foreign keys and explicit positions for ordered exercise and set rows. Commit each recorded set locally, and keep the started session’s plan snapshot through cache refreshes. Persist the frozen upload payload and its state together.

**Weight default:** Show both the planned load and the previous result. Prefill the first set with the previous workout’s first working-set load, falling back to the plan when there’s no history. Reps start blank.

## Transfer and conflict handling

- **Connection:** Show a QR code with `serve --pair`. The code contains the advertised address, CA fingerprint, and a short-lived invitation. The phone verifies the CA fingerprint and TLS name before redeeming the invitation for a device credential. The app downloads the plan on pairing. Pending uploads wait for manual **Sync**. The connection screen shows the last successful sync and how many workouts are waiting. Editing the address for the same server keeps its certificate verification intact.
- **Pull:** `GET /v1/bootstrap` returns the plan and its revision, catalog, and latest results. Apply a validated download in one local transaction. Keep the current cache if the download fails. A workout already started keeps the plan snapshot it started with.
- **Push:** `PUT /v1/sessions/{uuid}` submits one completed session and requires the path and payload UUIDs to match. Accept sessions logged against older plan revisions. Enforce one writer per data directory and serialize each full UUID lookup and write. Store the SHA-256 of the original request bytes in the same YAML as the session so both commit in a single atomic write. Return `201` after a durable write or `200` for a matching retry. Extend the filename suffix if it collides with a different session. If the same UUID arrives with different content, return `409 Conflict`, preserve the Mac file, and show the conflict on the phone. Preserve the original digest when making later corrections to workout fields.
- **Lost reply:** Once an upload starts, keep its payload fixed until the Mac confirms the result. On reconnect, retry that same payload. If the original transfer succeeded, the retry adds no file and any subsequent correction happens on the Mac. A refresh pulls the corrected latest results.

The weight default and lost-reply behavior use the recommended options from the unanswered second round.

## Build, release, and verify

- Create one Go executable with `version`, `validate`, `serve`, `import-csv`, and `export`. Use the Go standard library for the CLI and server, plus a YAML parser and a QR encoder. A version tag builds macOS and Linux binaries for `arm64` and `amd64` with `CGO_ENABLED=0` and publishes archives and SHA‑256 checksums to GitHub Releases. Build the Android APK with the Gradle wrapper.
- Use synthetic fixtures for the existing plan and CSV formats. Cover two workouts on one date, substitutions, bodyweight and assistance, a plan change during an offline session, a lost acknowledgment followed by a Mac correction, and duplicate and conflicting uploads. Exercise TLS verification while changing the connection address.
- On the phone, download the plan, turn on airplane mode, log a workout, and reopen the app midway. Reconnect and sync twice. Verify exactly one complete YAML file, then edit a set on the Mac and confirm the corrected result appears on the phone after refresh.
