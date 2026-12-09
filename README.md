# SetRelay

SetRelay lets you prepare a workout on your Mac, log sets offline on Android, and sync the completed session back to a Git-friendly YAML file.

## Build and pair

From the source repository, run `make` to build both the CLI and the debug APK.
`make cli` builds `bin/setrelay` and `make app` builds `android/app/build/outputs/apk/debug/app-debug.apk`.
The Makefile uses the standard Android Studio JDK and SDK locations on macOS. Set `JAVA_HOME` and `ANDROID_HOME` if yours are elsewhere.

For regular use, run the CLI against your separate workout data directory.

```sh
./bin/setrelay validate --data-dir "$HOME/notes/workoutlog"
./bin/setrelay pair --data-dir "$HOME/notes/workoutlog" --out "$HOME/setrelay.pairing.json"
./bin/setrelay serve --data-dir "$HOME/notes/workoutlog" --listen :8443
```

Transfer the pairing file privately to your phone and import it under **Connection**. It supplies the certificate to trust, the HTTPS name to verify, and the access token that authorizes sync. Enter your Mac’s reachable address and port, tap **Save address**, then tap **Sync**. You can change the address without pairing again as long as it reaches the same server identity. Keep the pairing file private. The server keeps its signing key in the data directory’s local `.setrelay/` folder.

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
   ./bin/setrelay pair --data-dir "$TEST_DATA" --out "$TEST_DATA/test.pairing.json"
   "$ADB" push "$TEST_DATA/test.pairing.json" /sdcard/Download/
   ./bin/setrelay serve --data-dir "$TEST_DATA" --listen :8443
   ```

4. Put the phone and Mac on the same Wi-Fi. Open **SetRelay → Connection**, import `test.pairing.json` from **Downloads**, then enter your Mac’s Wi-Fi IP address and port `8443`. Tap **Save address** and **Sync**. You should see workouts under **Plan**.

   This temporary server starts with a plan and no workout history. **Latest results** fills in after the first workout syncs. For your full exercise history, run the server against `~/notes/workoutlog` as described above.

5. Turn on airplane mode and verify Wi-Fi is off. Start a workout and save one set. Open **Settings → Apps → SetRelay → Force stop**, then reopen SetRelay and check that the set is still there. Tap **Review workout** and **Finish workout**. The workout should show **Pending sync**.

6. Turn airplane mode off and reconnect to Wi-Fi. Open **Connection** and tap **Sync** twice. The phone should show **Synced** under **Workouts**, and the server should print one new YAML path under the temporary data directory. Edit the set’s reps in that YAML, sync again, and check the corrected value under **Plan → Latest results**.

## Log and sync

1. Choose a workout under **Plan**. Use **Workout date** to log a previous day. You can change it before the first upload. In the workout, tap the sets-per-exercise button to change the plan’s set target for this workout. Open **Warm-up and instructions** for the session guidance.
2. Enter reps and save each working set. The first set uses the latest downloaded load when available. An exercise can be swapped or skipped before it has recorded sets.
3. Tap **Review workout**, then **Finish workout**. Under **Workouts**, the session shows as pending until a sync confirms it.
4. Open **Connection** and tap **Sync** while the Mac is reachable. The server prints the saved YAML path. Correct a synced set in that file while keeping `submission_sha256` intact. The next sync refreshes **Latest results**.

You can choose any workout on any date. The optional `block` records the original training cycle for reference. A dated `set_overrides` rule applies on its own dates. On other days, the workout uses its default set count.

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
