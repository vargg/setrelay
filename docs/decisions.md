# Project decisions

## Keep the workout archive in the user's repository

SetRelay started with an existing Git archive of workouts. The Mac holds the plan and durable history so the user can inspect, correct, and back up their records with familiar tools. One file per workout keeps each addition or correction easy to review in Git. Keeping historical exercise names, source order, and decimal loads intact makes the converted archive faithful to the original logs. The phone saves progress locally because a workout has to survive poor reception and app restarts. A draft keeps its starting plan so a later plan edit cannot change the targets mid-session. (`047ff3e`, v0.1.0)

## Keep uploads safe to retry and corrections safe to keep

A connection can drop after the Mac saves a workout but before the phone receives confirmation. Retrying the same workout with the same contents lets the Mac recognize the earlier upload and preserve any correction made in the meantime. A finished workout can be removed individually while it is known to exist only on the phone. Once an upload has been attempted, the phone keeps the workout available for retry because the Mac may already have saved it. Reset is a separate, confirmed choice to erase the phone's copy and pairing. The Mac remains the archive. (`047ff3e`, `6f8e6a1`)

## Let the date describe when the workout happened

Retroactive logging matters when a workout is entered the next day or reconstructed from notes. The global training block originally described the programming period, but using it to control which dates were available got in the way of recording the actual date. Dated set-count overrides express the programming constraints on their own. Older plans can still be opened without asking their owners to edit historical files. (`016635d`, `a0fc1eb`, `6f8e6a1`)

## Use the last working load as a starting point

The previous workout gives the user a practical starting load, especially when it differs from the written plan. Keep both visible so the user can judge whether to follow the plan or repeat the last load. Start reps blank so each set records what the user actually completed. (`047ff3e`)

## Choose the starting date in the workout preview

The Plan list is for choosing a workout. The global date control looked like a filter for that list, while the date's actual job is to describe the logged session and apply the plan's dated set targets. The preview starts with today's date and offers an explicit action for another date. Corrections still belong to the draft or an unattempted completed session.

## Make the load step a phone preference

A fixed 2.5 kg step fits some equipment. Other weights and assistance machines use different jumps. Show the step beside the load input and let the user set one increment for the phone. The increment affects button presses. Direct entry remains available for exact loads, and any recorded load stays as entered.

## Keep the rest countdown in the plan and on screen

Rest length belongs to the workout in `plan.yaml`, so the Mac stays the single place to change training targets. The phone reads it from the plan snapshot a draft started with, so a plan edit during a session cannot change the countdown, the same rule that protects targets. The countdown runs only while SetRelay is open and is not restored after the app is killed. A notification would need a permission and background scheduling for a small convenience, so it waits until a user asks for it. Rest starts when a new set is saved. Editing an earlier set does not restart it.

## Give workout logging its own screen

Recording a set is the action the user repeats at the gym. The split view that showed the exercise list above the set editor left little space for recording a set on a phone. The editor now focuses on one exercise and keeps Save and rest visible. The full list is one tap away for switching exercises or changing workout details. When a saved set reaches the target, prepare the next unfinished exercise and keep completed exercises available for edits and extra sets. Back returns to Plan with the draft intact, so the user can check History or reach Sync and resume when ready.

## Make pairing easy and keep syncing deliberate

The first version used a pairing file carrying a shared credential. Copying that file to the phone made setup depend on a separate transfer and left a reusable credential in the copied file. The QR flow uses an expiring invitation to establish trust in the server and enroll the phone with its own credential. Keeping server identity independent of the network address lets a paired phone reconnect after an address change while preserving HTTPS verification. (`047ff3e`, `6f8e6a1`)

The Sync tab groups server status, queued workouts, and the data refresh timestamp with the manual transfer action. Settings is available from all three tabs and owns preferences and phone-data clearing. Pairing can load the plan immediately, while sending previously queued workouts remains an explicit choice. That distinction matters when pairing with a temporary test server or moving to another computer. (`a0fc1eb`, `6f8e6a1`)

## Distribute the Android app from the same Git tag as the CLI

Publishing both downloads together gives users a matched app and server without requiring them to install Android build tools. Reusing one release signing key lets Android accept updates in place and preserve offline workouts. The owner keeps a secure backup because future updates depend on that key. Release signing uses GitHub Actions secrets so the public source tree can be shared safely.
