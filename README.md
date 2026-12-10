# SetRelay

SetRelay lets you prepare a workout on your Mac, log sets offline on Android, and sync the completed session back to a Git-friendly YAML file.

## Build and pair

For a ready-to-install build, look for `setrelay-vX.Y.Z-android.apk` and the CLI archive for your computer on the same [GitHub release](https://github.com/vargg/setrelay/releases).

From the source repository, run `make` to build both the CLI and the debug APK.
`make cli` builds `bin/setrelay` and `make app` builds `android/app/build/outputs/apk/debug/app-debug.apk`.
The Makefile uses the standard Android Studio JDK and SDK locations on macOS. Set `JAVA_HOME` and `ANDROID_HOME` if yours are elsewhere.

For regular use, run the CLI against your separate workout data directory. Start with the [guide to writing and updating `plan.yaml`](docs/plan-guide.md) for a complete example and the validation rules.

```sh
./bin/setrelay validate --data-dir "$HOME/notes/workoutlog"
./bin/setrelay serve --data-dir "$HOME/notes/workoutlog" --pair
```

Open **Connection → Scan QR code** and point the phone at the terminal. The QR expires after five minutes. The app verifies the server, pairs, and downloads the plan and latest results. If SetRelay finds multiple network addresses, pass `--pair-address HOST:PORT` using the address the phone can reach. Restart with `--pair` for another code. For routine use after pairing, start the server with `serve --data-dir DIR`.

Phones upgrading from file-based pairing need to scan once. Existing drafts and pending workouts remain on the phone. Use **Connection → Sync** to upload them when ready. If the same server moves to a new address, update the address under **Connection**.

## Test on an Android phone

1. On the phone, find **Build number** in **Settings** and tap it seven times. Open **Developer options**, enable **USB debugging**, and connect the unlocked phone using a USB data cable. Accept the debugging prompt on the phone. [Android device setup](https://developer.android.com/studio/run/device) · [Finding Build number](https://developer.android.com/studio/debug/dev-options#enable)

2. From the source repository, build and install the debug APK. In `adb devices`, the phone should appear with status `device`. If it says `unauthorized`, unlock the phone and accept the debugging prompt. [ADB reference](https://developer.android.com/tools/adb)

   ```sh
   make
   ADB="${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb"
   "$ADB" devices
   "$ADB" install -r android/app/build/outputs/apk/debug/app-debug.apk
   ```

3. Start a test server using a copy of the plan, so the sample workout lands in a temporary folder. Keep this terminal open while testing.

   ```sh
   TEST_DATA="$(mktemp -d)"
   cp "$HOME/notes/workoutlog/plan.yaml" "$TEST_DATA/"
   ./bin/setrelay serve --data-dir "$TEST_DATA" --pair
   ```

4. Put the phone and Mac on the same Wi-Fi. Open **SetRelay → Connection → Scan QR code** and scan the QR in the terminal. You should see workouts under **Plan** and a timestamp under **Connection** after the first download.

   This temporary server starts with a plan and no workout history. **Latest results** fills in after the first workout syncs. For your full exercise history, run the server against `~/notes/workoutlog` as described above.

5. Turn on airplane mode and verify Wi-Fi is off. Start a workout and save one set. Open **Settings → Apps → SetRelay → Force stop**, then reopen SetRelay and check that the set is still there. Tap **Review workout** and **Finish workout**. The workout should show **Pending sync**.

6. Turn airplane mode off and reconnect to Wi-Fi. Open **Connection** and tap **Sync** twice. The phone should show **Synced** under **Workouts**, and the server should print one new YAML path under the temporary data directory. Edit the set’s reps in that YAML, sync again, and check the corrected value under **Plan → Latest results**.

## Log and sync

1. Choose a workout under **Plan**. Use **Workout date** to log a previous day. You can change it before the first upload. In the workout, tap the sets-per-exercise button to change the plan’s set target for this workout. Open **Warm-up and instructions** for the session guidance.
2. Enter reps and save each working set. The first set uses the latest downloaded load when available. An exercise can be swapped or skipped before it has recorded sets.
3. Tap **Review workout**, then **Finish workout**. Under **Workouts**, the session shows as pending until a sync confirms it.
4. Open **Connection** and tap **Sync** while the Mac is reachable. The server prints the saved YAML path. Correct a synced set in that file while keeping `submission_sha256` intact. The next sync refreshes **Latest results**.

To remove a workout before its first upload attempt, open it under **Workouts** and tap **Delete workout**. Use **Discard workout** while a workout is still in progress. If an upload was attempted, sync again to confirm what the server saved.

**Connection → Reset app data** clears the cached plan, pairing, and all workouts stored on the phone, including unsynced workouts. Workouts already saved on your Mac stay there. Scan a QR code to pair again.

You can choose any workout on any date. A dated `set_overrides` rule applies on its own dates. On other days, the workout uses its default set count. Older plans can retain their `block` stanza for reference.

## Use two phones with one server

Pair the first phone, then restart the server with `--pair` and the same data directory to get a fresh QR code for the second phone. The first phone stays paired. Both phones can use **Sync** with the same server.

- Each phone keeps its own drafts, pending uploads, and **Workouts** list. Both download the same plan and see results from the shared archive in **Latest results** after syncing.
- If both phones log workout A on the same date, the server saves two separate records. If both describe the same real workout, keep the intended record in the server's YAML archive. **Latest results** uses the workout date first and then the completion time for workouts logged on the same day.
- Retrying an upload of the same record is safe. If the same unique session ID arrives with different contents, the server keeps the saved YAML and the phone shows **Conflict**.

## Convert older CSV workouts

With the server stopped, run the import once for the yearly CSVs.

```sh
./bin/setrelay import-csv --data-dir "$HOME/notes/workoutlog"
```

The command writes one YAML per dated CSV session under `log/sessions/YYYY/MM/` and preserves the original CSV files. The YAML records retain the source session number and exercise positions. They carry the `legacy` workout ID because the CSVs have no workout type, completion time, or plan revision. History and exports use the YAML for each imported session. Make corrections there. Re-running the import skips matching sessions and reports a conflict if an archived source session has changed.

```sh
./bin/setrelay export --data-dir "$HOME/notes/workoutlog" > "$HOME/workout-history.csv"
```

## Verify

- Run `make test` for the CLI and HTTPS tests.
- Run `make test-android` with a phone or emulator connected. It runs Android lint and tests for draft recovery, plan snapshots, malformed downloads, and frozen upload retries.
