# Things to test on real devices

Claude keeps this list up to date as features land. Everything here has passed automated tests and simulated runs; these checks need a real phone, PC, or network. Newest builds: [Android](https://github.com/BarksAndBytes/Project-planner/releases/download/test-build/WorkDashboard-test.apk) · [Windows](https://github.com/BarksAndBytes/Project-planner/releases/download/test-build/WorkDashboard-test-x64.msi).

Tick items off (or tell Claude what happened) as you go. Report anything odd with a screenshot.

## Waiting for you

### Nov 30 changes
- [ ] **Reinstall the newest Windows installer** (it now opens TCP ports 47100-47109 in Windows Firewall), then sync over the laptop's hotspot: the phone connects
- [ ] Network check over the hotspot passes too
- [ ] Uninstalling Work Dashboard removes the "Work Dashboard sync" firewall rule (Windows Security → Firewall → Advanced settings → Inbound rules)
- [ ] Android: Scan code (Sync and Network check) opens the camera without crashing (fixed after the release-build switch)
- [ ] Android: open Quick log, press the phone's Back button: the sheet closes and you stay on the same screen (also works for the delete confirmation and kiosk unlock)
- [ ] After closing a sheet, Back still goes to the previous screen as before
- [ ] Dashboard "Latest update by project" shows each project's newest log entry, most recent first; projects with no entries say "No updates yet"

### Fix check (Nov 26 evening)
- [ ] Install the newest Android build over the current one: the "Couldn't load saved data" message is gone and your earlier projects are back

### Phase 1 basics on Windows
- [ ] Windows installer runs (More info → Run anyway) and the app opens
- [ ] Create a project, task and log entry; close the app fully; reopen: everything is still there (proves encryption at rest works with Windows Data Protection)
- [ ] Palettes and Light/Dark look right on the PC

### Network check (Settings → Network check)
- [ ] Home Wi-Fi: computer shows code, phone scans, both show ✓
- [ ] Windows asks about the firewall the first time; allowing it on private networks works
- [ ] **Work Wi-Fi** (the important one): does it pass? If not, what did the phone say?
- [ ] "Type the address instead" works if you skip the camera

### Sync group and sync (Settings → Sync and devices)
- [ ] Computer: Create a sync group, then Add a phone. Phone: Scan code. Both show the same 4 words; confirm on the computer; both say ✓
- [ ] Projects made on each device before joining appear on both afterwards
- [ ] Edit something on each device, then computer Sync now + phone Scan code: both edits arrive on both
- [ ] Same field edited on both devices: the later edit wins on both
- [ ] Delete a project on one device, sync: it disappears on the other
- [ ] Dashboard shows "Last synced …"; after a day without syncing it turns amber with "Sync now"
- [ ] Rename this device (Settings → Sync and devices → This device)
- [ ] Set the phone to View-only on the computer, sync: the phone refuses edits with a clear message; set back to Full
- [ ] Remove the phone on the computer, sync: refused with "isn't in your sync group"; add it back with Add a phone
- [ ] Second computer (if you have one): it shows "Join an existing group", a member phone scans it, it receives everything
- [ ] Close the app and reopen on both: still in the group and still syncing (identity keys survive restarts)
- [ ] Hotspot fallback: when sync times out, "Sync over this computer's hotspot instead" → Open hotspot settings opens Windows Mobile hotspot; phone joins it; Sync now + scan works

### Switching to the Kotlin app (test-build)
Save an encrypted backup in the old app first.
- [ ] Android: install WorkDashboard.apk over the old app. First start says it brought over your projects; check they're all there. Then uninstall "Work Dashboard (preview)"
- [ ] Windows: install WorkDashboard-x64.msi. First start brings over the preview's data (if you used it) or the old app's. Then uninstall the old Work Dashboard and the preview from Apps
- [ ] If anything is missing: Settings → Backup → Restore the backup (only adds)
- [ ] Projects of each type, stages (Next stage logs a success), tasks, CI measurements, log, Quick log with/without project, keywords, general notes
- [ ] Work summary: periods, scope, wording undo, Word file opens in Word, Copy text, CSV, Copy for Claude (turn on in Settings)
- [ ] Search all finds projects, tasks and log entries
- [ ] Backup: save (Windows → Downloads; Android → share sheet), restore on the other device
- [ ] App lock: on, close fully, reopen → asks; 5 wrong tries block 5 min. Kiosk mode: edits blocked until Unlock
- [ ] Sync (pair again; the preview doesn't use the current app's pairing):
  - [ ] Computer: Settings → Sync → Start a sync group → Add a device; phone: Scan code (allow camera), words match, both say Synced
  - [ ] Edit different fields of the same project on each device, Sync now + scan: both edits kept
  - [ ] Computer: turn on Sync from anywhere (Tor starts; "Connected…"); phone on mobile data: Sync with <computer>
  - [ ] Phone on another network scanning Sync now: falls back to "Trying through Tor…"
  - [ ] Remove the phone on the computer: it can't sync any more
- [ ] Updates: after the next push, Settings → Updates → Check now finds it; Install (Android asks to confirm; Windows closes and installs)

### Quick log on the lock screen (Android)
- [ ] Settings → Quick log on the lock screen → When a Wi-Fi network is in range → Use the network I'm on now; allow location (all the time), display over other apps, notification, microphone; on HyperOS also Show on Lock screen, pop-ups in background, Autostart, No battery restrictions
- [ ] "Right now" says the network is in range. Lock the phone and wake it: Quick log appears over the lock screen
- [ ] Log an entry (typed and with 🎤 Speak): "Saved ✓", it closes; after unlocking, the entry is there (and syncs)
- [ ] Nothing previously logged is visible on the lock screen; turning off "Show project names" hides the project list
- [ ] Leave the network's range: waking the phone shows the normal lock screen
- [ ] Place mode: Set to where I am now, 200 m; works at the shop, not at home
- [ ] Unlock button and fingerprint: the Quick log screen closes on unlock
- [ ] Reboot: the watcher comes back by itself; battery use over a day looks normal

### General notes (Quick log without a project)
- [ ] Quick log from the dashboard: Project defaults to "No project (general note)"; Save works
- [ ] Dashboard "Latest update by project" shows a **General notes** row; tapping it opens the General notes list
- [ ] Edit a general note and pick a project: it moves to that project's log
- [ ] Quick log from inside a project still defaults to that project
- [ ] Work summary for all projects includes general notes; a single-project summary doesn't
- [ ] Sync a general note to the other device (**update both devices first**: older builds skip notes without a project)

### Sync from anywhere (Tor)
- [ ] Computer: Settings → Sync → tick "Let my phone sync with this computer from any network". Status goes "Connecting to the Tor network… N%" then "Connected to the Tor network" (under a minute usually)
- [ ] Phone, same Wi-Fi as before: sync once by scanning, so it learns the computer's address. Afterwards the phone's Sync screen shows "Sync from anywhere: Sync with <computer>"
- [ ] Phone on **mobile data** (Wi-Fi off), computer app open: tap Sync with <computer>. Expect "Connecting to the Tor network…", then "Reaching the computer through Tor…", then ✓ Synced through Tor. Note how long it took
- [ ] The computer's status bar shows "✓ Synced with <phone> from anywhere"; changes made on each side show up on the other
- [ ] Phone on a different Wi-Fi (or the laptop hotspot fails again): Sync now on the computer, scan. If the direct connection fails it says "Trying through Tor…" and still syncs
- [ ] Add a phone from far away: a new phone scans the computer's Add a phone code over mobile data; it joins after the 4-word check
- [ ] Close the app on the computer: the phone's Sync with <computer> fails with "Couldn't reach the computer through Tor…" after a minute or so (not a hang)
- [ ] Untick the setting on the computer: Tor stops (Task Manager: no tor.exe), and after the next sync the phone no longer shows the Sync with button
- [ ] Windows: no console window flashes when Tor starts; Windows Defender doesn't flag tor.exe
- [ ] Work network: try it on the shop's Wi-Fi. If it says Tor couldn't connect, the network blocks Tor (bridges would be the next step)

### Work summary export (Projects → Work summary, or a project's Summary button)
- [ ] Preview looks right for "This quarter" with a few real entries; wording changes read well, and "undo wording" restores your words
- [ ] Windows: Word (.docx) saves to Downloads; "Show in folder" opens Explorer on it; it opens cleanly in Word
- [ ] Android: Word (.docx) opens the share sheet; sending to Word / Drive / email works and the file opens
- [ ] Copy as text, then paste into an email or Teams: layout is readable
- [ ] CSV opens in Excel with one row per log entry
- [ ] Windows: Print / PDF prints only the summary, black on white
- [ ] "Since my last review" uses the date set in Settings (once that setting has a screen; for now it falls back to Jan 1)

### Voice input (Quick log → 🎤 Speak)
- [ ] Android: Speak opens the phone's speech prompt; the words land in the box
- [ ] Android: works with Wi-Fi and mobile data off once offline speech is set up (Settings → Google → Voice → Offline speech, download English)
- [ ] Saying "Win: …", "Problem: …", "Blocked: …" sets Success / Failure / Blocker and drops the keyword
- [ ] Windows: Speak opens Windows voice typing in the box; speaking types the text
- [ ] Typing "Win: ..." by hand also sets the type when you leave the box

### Backup and reminders (Settings)
- [ ] Save encrypted backup: Windows saves a .wdbackup file to Downloads; Android opens the share sheet (save it to Drive or a USB stick)
- [ ] Restore from a backup on another device (or after reinstalling): choose the file, enter the passphrase, projects come back. **Android: check the file picker opens at all** (it may not, in which case restore on Windows for now)
- [ ] A wrong passphrase is refused with a clear message
- [ ] Dashboard shows "You haven't saved a backup yet" until you do, and again after a week
- [ ] Turn on the Friday reminder: on a Friday the dashboard asks about the week's wins and "Log a win" opens Quick log as a Success
- [ ] Set "Date of your last review", then Work summary → "Since my last review" starts there

### App lock, kiosk mode, search, Claude add-on (Settings)
- [ ] App lock: turn on, close the app fully, reopen: it asks for the passcode; wrong passcode is refused; 5 wrong tries block entry for 5 minutes
- [ ] Kiosk mode on a tablet or spare PC: everything visible but read-only; Unlock with its passcode allows changes; it relocks after 5 idle minutes and on Lock; touch targets are bigger
- [ ] Sync still works on a locked kiosk (it receives changes), but Add a phone and device changes are hidden
- [ ] Projects → Search all finds projects (by customer, part number…), tasks and log entries
- [ ] Settings → Claude add-on → Work summary shows Copy for Claude; pasting into Claude gives the prompt and entries
- [ ] Settings → About → Version and security log opens

## Done
- [x] Android: install, basic screens, status bar spacing, Quick log (Nov 26)
- [x] Android: network check on home Wi-Fi (Nov 26)
