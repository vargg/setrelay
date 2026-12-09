# SetRelay

Read [the decision history](docs/decisions.md) before revisiting a design choice. Keep the CLI executable and app name as `setrelay` and SetRelay, respectively.

## Project principles

- Keep workout data under the user's control. The separate data repository owns the plan and the synced workout history. Write records that users can review and correct in Git, and preserve the exact exercise names and decimal loads in historical data.
- Make recording dependable offline. Save each set as it is recorded and preserve the plan a draft started with, so a restart or plan refresh cannot change the workout in progress.
- Treat an upload without a reply as possibly saved. Retry with the original workout identity and payload to avoid duplicates and preserve edits made on the Mac. Allow individual deletion while a completed workout is still known to exist only on the phone.
- Give the user control over transfers and deletion. Pairing establishes trust and downloads the plan. Wait for an explicit sync before sending workouts, and ask for confirmation before erasing local app data.
- Draw trust from the paired server identity. A change in network address should preserve certificate verification, while a new server identity requires a new pairing.
- Keep durable rationale in `docs/`. When a choice changes, record what prompted it and which constraints still matter. Leave implementation details to the code and tests.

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

- Use the repo's `make` targets and Gradle wrapper so local verification matches the project's build setup. Run `make test` for Go changes and `make test-android` for Android changes with a phone or emulator attached. Keep Kotlin and the Compose compiler plugin aligned with the Android Gradle plugin.
- Use a temporary `--data-dir` and synthetic records for tests. Treat `~/notes/workoutlog` as the user's separate data repository. Keep real records and server credentials out of source control.
- When changing storage or transfers, verify the failure cases that protect user data, including interrupted uploads, app restarts, and a server address change. Exercise user-facing changes on an emulator or phone.
- Verify local-network permission handling on a physical device before raising Android's target to API 37. Pairing and sync depend on reaching the local server.
