# SetRelay

Read [plan.md](plan.md) before changing product behavior. The root Go module builds the CLI in `cmd/setrelay`. The Android app is the Gradle module `:android:app`. Keep the CLI executable and app name as `setrelay` and SetRelay, respectively.

## Local skills

Read `~/.agent/AGENTS.md` and its `make_no_mistakes.md` and `grilling.md` references. Use the verification guidance on all work. Use the grilling interview when reopening product or architecture decisions with the user.

Load the relevant `SKILL.md` and any referenced sections before working in these areas. The catalog and skill roots are listed in `~/.agent/AGENTS.md`.

| Work | Catalog | Skill |
| --- | --- | --- |
| JSON/HTTPS contracts and retry semantics | `antigravity-skills` | `api-design-principles` |
| Room schema, transactions, and migrations | `antigravity-awesome-skills` | `database-design` |
| CLI, data formats, server, and release builds | `antigravity-skills` | `golang-pro` |
| Android architecture, storage, and builds | `antigravity-awesome-skills` | `android-dev` |
| Android screens and state | `antigravity-awesome-skills` | `android-jetpack-compose-expert` |

## Build and verify

- From the repo root, run `make` for both local builds, or `make cli` and `make app` individually. The executable is at `bin/setrelay` and the APK is at `android/app/build/outputs/apk/debug/app-debug.apk`.
- Run `make test` for Go verification and `make test-android` with a phone or emulator attached for Android lint and instrumentation tests. The Makefile finds the standard macOS JDK and SDK locations. Set `JAVA_HOME` and `ANDROID_HOME` for custom locations.
- Use the root Gradle wrapper and the version catalog in `gradle/libs.versions.toml`. Keep Kotlin and the Compose compiler plugin aligned with the Android Gradle plugin.

## Data and sync

- Use explicit `--data-dir` for CLI commands that access workout data. Treat `~/notes/workoutlog` as the user's separate data repository. Use temporary data directories and synthetic fixtures for tests. Keep real records, pairing files, tokens, and private keys out of the source repository.
- Preserve exact legacy exercise names and decimal loads. Use the full session UUID to identify an upload and keep its stored digest through Mac-side corrections.
- Keep plan refresh and upload state transitions transactional in Room. A workout in progress keeps the plan snapshot it started with. Retry uploads using the same recorded payload.
- Verify HTTPS using the paired CA and TLS name even if the server address changes.
