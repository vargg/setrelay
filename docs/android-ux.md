# SetRelay on Android

**Plan** opens at startup. **History** holds completed workouts and previous sets. **Sync** holds pairing and transfers. The tab labels identify the three destinations, and each has a Settings gear. Detail screens use a title and Back. Android Back from History or Sync returns to Plan. Settings returns to the tab that opened it.

The app follows Android's light or dark setting. In dark mode, neutral surfaces and controls distinguish pages, cards, and selections. Warnings and errors include text or an icon. Controls use accessible labels, and the set editor supports scrolling when large text or the keyboard reduces the available height.

## Choose a workout

| Screen | Use case and result |
| --- | --- |
| **Plan** | Open a named workout to preview it. The name is the one in the plan, and duplicate names show extra workout information. A planned weekday can mark a workout **Suggested today** until a session for it has been completed that day on this phone. All workouts remain selectable. |
| **Plan without a download** | Use **Pair server** or **Open Sync** to reach Sync. Loading and a local storage error have their own messages. A draft can be resumed even when the downloaded plan is unavailable. |
| **Workout preview** | Inspect the suggested weekday, optional status, warm-up, instructions, and prescriptions for each exercise. **Start workout** records today by default. **Log for another date** lets you choose the day the workout happened and see the targets for that date. Cancelling the picker keeps the selected date. Back leaves the preview. |
| **Resume workout** | Plan puts the existing draft first. The preview also offers Resume while a draft exists. Sets persist as they are saved, so a draft can resume offline and after a restart. A draft uses the plan it started with even after a refresh. |

## Record and finish

| Screen | Use case and result |
| --- | --- |
| **Active exercise** | Enter reps and load for one exercise. The screen shows its prescribed target, previous sets when available, and sets saved in this workout. Reps start blank. Load starts with the last recorded load in this exercise, a compatible previous load, or the planned starting load, in that order. **Fill from last set** copies reps and load into the editor. Bodyweight sets use a reps field. |
| **Save set** | Save persists the set immediately. Reps clear and the current load remains ready. Reaching an exercise's target advances to the next unfinished, unskipped exercise. Completed exercises can be revisited and can take extra sets. The rest countdown starts on a new set and keeps running while browsing. It lives in app memory and clears when the process is stopped. |
| **Saved set** | Tap a set to edit its exact recorded values. **Save changes** updates that set, and **Remove set** confirms before deleting it. An edit leaves the rest deadline as it was. |
| **Exercises** | View every exercise with set progress and skipped status. Select an exercise to return to logging. Back returns to the current exercise. **Add exercise** opens the picker. **Discard workout** confirms before deleting the draft and returning to Plan. |
| **Exercise options and picker** | Swap or skip an exercise before it has saved sets. Skipping advances to another unfinished exercise when one is available. Open a skipped exercise to resume it. Search the picker by exercise name. Selecting an exercise returns to logging, and Back returns to the caller. |
| **Workout details** | Correct the date, change the sets per exercise, or read the warm-up and instructions. A manual target takes precedence until you choose **Use plan default**. The default follows the session date and the saved plan. |
| **Review workout** | Inspect all saved sets and exercises without sets. Edit the workout date or return to logging. **Finish workout** requires a saved set and opens the completed record in History as **Pending sync**. |

## Look back

- **History** lists completed workouts recorded on the phone, ordered by workout date. Rows show the name from each session's saved plan and its upload status. An empty History links to Plan.
- A **workout summary** shows the recorded exercises, reps, and loads. While **Pending sync**, the date can be corrected and the workout can be deleted after confirmation. **Upload unconfirmed** means a server save may have happened. Retry from Sync with the frozen session and payload. **Synced** shows the phone's saved record. **Conflict** points to the existing server record for review.
- **Previous sets** shows the latest downloaded sets per exercise from the server archive, including imported records or another phone's uploads. Search by exercise and check the result date. The screen distinguishes no download, an empty archive, and a search with no match. A refresh picks up server-side edits.

## Connect a server and manage the phone

- **Sync before pairing** offers QR scanning, with recovery instructions for camera permission, an invalid or expired invitation, or a connection failure. Successful pairing downloads the plan and previous sets. If the download fails, the phone can retry from Sync while paired.
- **Sync after pairing** shows the saved address, the last successful data refresh, and how many workouts need sending or confirmation. **Sync now** starts uploads and then refreshes server data. Failed operations show a retry action. Earlier confirmations in a partly completed sync still show in History.
- **Server address** edits the host and port while retaining the paired server's identity. Use a new pairing QR code to change identity. Pairing preserves local workout drafts and completed records. The user starts uploads with **Sync now**.
- **Settings → Load increment** controls how much the load and assistance buttons add or subtract. The default is 2.5 kg, and the value is shared across exercises on this phone. Reps step by one. Use the load field to enter an exact decimal value.
- **Settings → Phone data → Clear phone data** asks for confirmation before clearing pairing, downloaded plan and previous sets, workout drafts and history, and app preferences. A workout with no server copy is lost when cleared. After confirmation, Sync returns to pairing setup.
