# Changelog

## Unreleased — Quieter island, stronger collapsed pill, black-card fix

- **Fixed: the open island sometimes showed an empty black card.** When the card's content changed while it was open and a second update arrived before the content fade finished (for example while closing), the fade stayed at zero and nothing ever raised it again. The fade is now always pointed back at fully visible, with a safety net in the motion loop.
- **No more captions that state the obvious.** Removed the app-name / PAUSED / NOW PLAYING label on music, `LIVE / TIMER / <APP>` on timers, `HEADPHONES / CONNECTED`, and the Charging, Battery, Ringer, Focus, Incoming call and On call captions, plus the "CALL" text in the collapsed pill. Also removed filler lines: "Counting down", "Running", "Live update", "Power connected", "On battery", "Connected", "Ringer and alerts are off" and "Notifications are back". Cards with one line of text now centre it. "Low battery" stays, as a real warning. The link to a headset's own app now sits under the device name.
- **Stronger collapsed pill.** Music shows the cover in a ring that fills as the track plays, with moving bars. Timers and live updates show the app's own icon with a soft pulse and a larger readout. Calls show the caller's initial, a spreading ring while ringing and the running time once answered. Wings are slightly wider (36 dp, or 48 dp for timers and ongoing calls).
- Timer and headphone strips are shorter now that they have no caption row.
- `qa/run_preview.sh` did not list `IslandAgenda.kt` and no longer compiled; fixed. Preview screenshots regenerated.
- Still **not built as an APK or run on a phone**; checked with the source audit (37), JVM tests (59) and the preview renderer.

## 0.8.0 — First-run setup

- **A guided setup opens the first time you launch the app.** Six pages, with the real island pinned at the top reacting to every choice: **Welcome**, **Look** (style, accent colour, cover tint, matched corners), **Features** (ten tiles: music, calls, notifications, timers, calendar, quick actions, charging, headphones, ringer, haptics; tapping one plays that card on the island above), **Privacy** (app name only, or sender and text too), **Allow** (only the permissions your choices need, each explained, with one button to walk through them), and **Ready** (camera is centred automatically, optional start after restart, then the island starts and plays a short demo).
- Nothing is asked until you tap. Skipping keeps every default. Everything chosen is an ordinary setting, so it can still be changed in the app, and **Run the setup guide again** is under Setup.
- Choices made earlier are kept: if you already configured the app, the guide shows your current settings instead of resetting them.
- Notification cards start switched on in the guide (message text stays hidden unless you pick Show details).
- **Fewer double notifications.** Removing the normal copy of a notification the island has taken over used to be a single attempt. It now looks again about half a second later (some apps post again), and also removes a leftover "N new messages" summary row once nothing else in that group remains. The setup guide now asks about **Move notifications into the island** on the Privacy page; it needs Show details, so you can still read the message. Android may still flash its own pop-up for a split second before the island removes it.

## 0.7.1 — Review fixes

- **Low-battery warning is no longer lost.** If another card (a notification, a ringer change) was showing at the moment the level fell to 20 / 10 / 5 %, the warning was consumed and never shown. It now waits and appears as soon as that card goes away.
- **Calendar line skips events you will not attend.** Events you declined, cancelled events and calendars you switched off in your calendar app no longer appear on the home card. If a phone's calendar provider rejects the extra filter, the plain query is used so the line never disappears because of it.
- **Idle clock flips on the minute.** The home card rebuilt its time every 15 seconds, so the minute could show up to 15 seconds late. It now updates exactly when the minute changes.
- **Pulling the island down now opens it, no need to hold.** A slow, short pull used to spring shut because it had to travel about 45 dp. The pull now counts as 60 dp of travel and opens once it passes a quarter of the way (or is flicked), the drag starts a little sooner and tolerates a slightly diagonal pull, and the invisible touch zone under the pill is 6 dp taller. Closing the open card by pulling it up asks slightly more, so a stray touch does not fold it away. Without Cover mode Android owns the status-bar strip, so only the handle below it can be pulled; turn Cover mode on in Setup to pull from the whole pill.
- **`qa/stress_adb.sh`**: a device stress test run over adb (pulls, taps, long-presses, notifications, battery changes, rotation, screen off/on), which then checks for crashes and ANRs.
- Still **not compiled or run** (no Kotlin compiler, Android SDK or device in the review environment). The source audit passes (37 checks).

## 0.7.0 — Made by Nothing: dot-matrix everywhere, real permissions, quick actions

### Look

- **Dot matrix stays the default.** The island is the Nothing look: a dot clock and dot rings, mono capitals, one red signal, a hairline edge, a faint dot grid. A **Clean** style (pure black, system font, smooth rings) is an option for anyone who wants it.
- The settings app is in the same language: black and white, mono capitals, a red dot before each section, outlined controls, and a dot-matrix ON / OFF readout at the top. Red outlines mean "this needs you".
- Accent colour is a setting (eight presets, optional tint from the music cover). Danger (low battery, Decline, Hang up) and Answer keep fixed colours.

### Nothing made up on the island

- Removed the "NOTHING ISLAND" caption, "Open your phone to view it", "Unknown artist", the idle hint lines, the generic "New notification" body and the fake "Messages" demo card. The idle band keeps only a lone red signal dot, like a Glyph LED that is simply on. "Show on island" opens the real home card.

### Permissions that make it better (all optional, all local)

Each is asked for only when you tap it in **Setup**, or when you tap **Allow everything**, which walks through whatever is missing once each and never loops if you decline.

- **Answer and end calls** (`ANSWER_PHONE_CALLS`): Answer, Decline and Hang up act on the call through Telecom, falling back to the notification's own buttons.
- **Next calendar event** (`READ_CALENDAR`): the home card shows your next event with its time and a countdown. Read-only, looked up off the main thread, held in memory, never stored.
- **Do Not Disturb control** (`ACCESS_NOTIFICATION_POLICY`): a Focus button on the home card.
- **Stay alive in the background** (`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`): stops Android putting the island to sleep.
- Headphone battery (`BLUETOOTH_CONNECT`) joins the same list. There is still no `INTERNET` permission.

### Quick actions

- The home card gains **Light**, **Ring / Silent** and **Focus** buttons (Light needs a back flash, Focus needs Do Not Disturb control). They follow the real state however it changes, are TalkBack toggles, and the flashlight is switched off if the island turned it on and then stops. Ring only switches between ring and vibrate.

### Customisation

- Style, accent, cover tint, card width (80-96%), corner radius, how long an opened card or a notification card stays, **Quiet apps** (apps that never get a notification card; calls, timers and music are unaffected), toggles for quick actions, the calendar line and direct call control.
- A **live preview** at the top of the app is the real island view.

### Tests

- Audit grew from 29 to 37 checks. New JVM tests cover the appearance and agenda logic.
- **Not built or run.** Written without a Kotlin compiler, Android SDK or device. See `qa/TEST_REPORT.md`.

## 0.6.0 — Nothing redesign, phone-matched corners, smooth clearing, iOS-style behaviour

### Design

- Every card redrawn: dot-matrix hero numerals, a ring-of-dots gauge for levels (charging, battery, clock card, charging wing), hairline ring buttons (solid white when primary or on), a red playhead bar on the music meter, a two-line notification body, and a call card with a pulsing ring. The top band now carries the label and a live status (equalizer while playing, battery otherwise) instead of an unused dot icon.
- Open card corner radius is the phone's own (`Display.getRoundedCorner`), a true circular arc; setting to turn it off.
- Wings: charging shows a mini ring with a bolt; the music equalizer is a tidy 4x4 grid.
- `docs/preview/` holds reference renders of every card.

### Motion

- Clearing notifications: rows leave in a staggered fade-and-slide while the card height springs down; the live strip and headphone strip slide in and out the same way. List and strip changes no longer trigger the whole-card content dip (only a genuine change of card type does).
- Fixed: the first leaving row never retargeted, leaving one row stuck on screen (found by the new animation test).

### Behaviour

- Tap on the collapsed island opens the live app (call, timer, player); long-press expands; setting to restore tap-to-expand.
- Ringer (ring/vibrate/silent) and Do Not Disturb indicators.
- Android 16 Live Updates (`FLAG_PROMOTED_ONGOING`, short critical text) shown as a live strip and wing text.
- Time to full on the charging card.
- Sound Connect battery read from its notification, source-labelled, raw text shown in diagnostics; HFP report preferred.

### Tests

- 46 JVM tests (adds Sound Connect parsing), 28 audits, and a preview harness that runs the real drawing code on the JVM and steps the real springs through a clear-notifications sequence.

## 0.5.0 — physics-based motion, no collapse jump, loop control, headphones

### Fixed

- **The island no longer jumps to the left on collapse.** The single overlay window was resized from card width to pill width the instant the collapse animation ended. It is now two windows (an always-visible pill and a temporary motion stage) sequenced by `StageChoreographer`, so a visible window never changes width. The sequencing rules are enforced by tests, including a fuzz test.
- A tap no longer risks hiding and re-showing the motion stage: the stage is warmed on touch-down and released only after the click has been handled.
- Wing changes while the card is open no longer leave the stage with stale wing widths (a pop at the end of the collapse).

### Motion

- Spring physics (exact analytic stepping, frame-rate independent) replaces `ValueAnimator` easing. The shape, card height, wings, content fade and button press are independent springs, interruptible with their velocity kept.
- Interactive drag: pull the island down and the card follows the finger; release decides open or closed by projected fling distance. Drag the open card up to close it.
- Continuous (superellipse) corners that ease from a capsule to a 34 dp card corner; content reveals after the shape grows and fades before it shrinks; content swaps dip and return instead of snapping; the card height springs when its content changes; wings grow and shrink with a spring instead of popping.
- Light haptics at gesture start and commit; controls scale when pressed; "remove animations" is honoured.

### Design

- Music card is 32 dp taller (160 dp of content, was 128 dp) with larger artwork, more room around the seek bar and transport, and the source app named when the top band is hidden.
- All card heights come from one metrics file on a 4 dp grid with 20 dp side padding; every card type got more breathing room.

### Features

- Loop, shuffle and like buttons appear when the player's own media session advertises them; pressing one sends that exact custom action. Nothing is invented and no player ids are hard-coded.
- Headphones: a greeting when Bluetooth headphones connect, a strip with the name, the battery if the headset reports it over HFP, a music-volume bar, and a button to open Sony's app if installed.
- TalkBack: every control is a virtual node with a role, label, state and action; the seek bar and volume are adjustable.
- App: new Headphones & music section with live "player capabilities" diagnostics.

### Tests

- 44 JVM tests (spring physics, window choreography with a fake window system and a fuzz test, layout metrics, outline geometry, action matching, headphone parsing) and 28 source audits. Compiled with kotlinc against the API 36 `android.jar`.

## 0.4.0 — a usable island: music card, calls, camera-fit, tappable handle

### Notifications live in the island

- The expanded card is now **90% of the screen width** (capped on tablets).
- **Recent list:** the island keeps the last five notifications (memory only). Tap the island to see up to five under the music or clock card, tap a row to open that app, or tap CLEAR. A red dot beside the grip shows that something is waiting.
- **Move notifications into the island** (off by default): after the island has shown a notification it removes the system copy, so you are not notified twice. It needs Notification pulse and Show message text on, and never touches alarms, calls, music, navigation, downloads or ongoing notifications. Android may still play its sound or flash its pop-up for a moment first.

### Live activities

- A **timer or stopwatch** (any ongoing notification with a chronometer), a **download or upload** (a determinate progress bar) and **navigation** are shown as a strip under the island's card, with a dot-matrix clock or percentage and a dotted progress bar. Tap the strip to open the app.
- In cover mode a running timer or download also gets a readout in the wing beside the camera. Without cover mode the grip dots ripple.
- Switch **Live activities** (on by default; needs Notification access). Titles and text are read only while Show message text is on, otherwise only the app name is shown. Nothing is saved.

### Cover mode (optional; on by default but needs the Accessibility switch)

- Switch **Cover the status bar** (on by default; it only takes effect once Nothing Island is switched on in Settings → Accessibility). Android draws the status bar above every normal overlay, so the island could neither hide the status icons nor receive taps in that strip. With cover mode the island is drawn above the status bar: it covers the icons, the whole island is tappable, wings and the top-band label appear, and it should also show on the lock screen and over the pulled-down shade.
- It needs Nothing Island switched on in Settings → Accessibility. The accessibility service declares no events, cannot read window content, and only lends the island a window. The audit enforces that.
- Without cover mode the idle pill is now only as wide as the camera, so no status icon is half-hidden, the grip under the camera ripples for music and calls, and the card's top band is left clear of the icons.

### Design

- A Nothing look throughout: pure black surface, one signal red, a faint dot-grid texture, and monospace capitals for labels.
- **Dot-matrix type** (drawn in code, no font file) for the clock, call timer, battery level and the initial on a badge.
- **Notifications** show the app's own icon as a white glyph (or a dot-matrix initial), a red unread dot and a clean title and text. With message text hidden, the card now reads "App name / New notification" instead of "Message content is hidden".
- **Dotted progress** for music and battery, a dot-matrix equaliser, thin outline skip icons, and a solid white play button.
- Calls: Answer is white, Decline is red, and the caller's initial sits in a badge.
- The app screen uses the same red and monospace labels.

### Fixed

- **The island covered notification icons.** The idle pill was a fixed 132 dp wide. It is now only as wide as your camera (measured from Android's cut-out, plus a small margin), so the status-bar icons beside it stay visible.
- **Tapping the island opened the notification shade.** Android draws the status bar above every overlay, so a touch inside the status bar never reaches an app. The collapsed island now reaches a few dp below the status bar and shows a small grip there. Tap, swipe down or long-press **that part**. The expanded card is drawn entirely below the status bar, so every button on it is tappable.
- Tapping the island with music playing showed only a text line. It now opens a full music card.
- Now playing was off by default. It is on by default now (it still needs Notification access).

### New

- **Music card:** album art, track and artist, scrubbable progress bar, previous / play-pause / next. Tap the cover or title to open the player app (Spotify, YouTube Music, ...).
- **Calls:** a ringing call expands automatically with **Answer** and **Decline**. During a call the island shows a timer and **Hang up**. It uses the call notification's own buttons, so no phone or contacts permission is needed.
- **Live wings:** while a call, music or charging is active, small indicators appear on both sides of the camera (switchable).
- Tapping a notification preview opens the app it came from.
- First launch after this update re-centres the island on your camera automatically.
- Setup checklist on the main screen showing which permissions are still missing.

## 0.3.0 — bug fixes, smoother island, now playing

### Bug fixes

- **Crash:** the app starts the service with `startForegroundService()`, but the service could call `stopSelf()` before `startForeground()` (for example when the overlay permission had just been revoked). Android then raised `ForegroundServiceDidNotStartInTimeException`. The service now promotes itself to the foreground first, before any early exit.
- Squashed, overlapping text during expand/collapse. The window was resized every frame while the content was redrawn at the wrong size. The pill now morphs inside a window that is resized only twice per transition, and the card content keeps a fixed layout.
- Long notification text could cut an emoji in half before the ellipsis. Text is now ellipsized with `TextUtils.ellipsize`.
- `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS` (API 30) was passed on API 28/29; older releases now use `SHORT_EDGES`.
- A real app called "Power" was treated as the internal power event. Events now carry an explicit `IslandKind`.
- A manually expanded island never collapsed. It now folds away after 6 seconds of inactivity.
- Rotating the phone while the permission dialog was open silently dropped the pending start.
- "Running" was a saved preference, so it stayed true after the process died and the listener kept caching notification text with nothing to display or expire it. Running state now lives in-process, and nothing can be published while the overlay is not alive.
- Dragging the offset slider fired one `startService` per tick. The service now observes the preference directly.
- Text sizes used `scaledDensity` (deprecated, and it broke the fixed layout at large font scales). Sizes are fixed dp.
- App-name lookup now falls back gracefully on Android 11+ package-visibility limits instead of showing a raw package suffix.
- The version label was hard-coded; it is now read from the installed package.
- Changelog sections were out of order.

### New

- Spring-style expand with overshoot and a cross-fade between the pill and the card, drawn on the render thread.
- **Now playing:** track and artist, progress bar, and play/pause/skip buttons (opt-in, uses Notification Access, nothing is stored). An equaliser replaces the dot matrix while music plays.
- **Auto-align to camera:** measures Android's reported display cut-out and centres the pill on it.
- Gestures: swipe down to expand, swipe up to collapse, long-press to dismiss, with haptics.
- Low-battery alerts at 20%, 10% and 5% (switchable).
- Optional start on boot.
- Hides itself in landscape, where the camera is no longer top-centre.
- Adaptive launcher icon with a themed (monochrome) variant.
- Settings screen: separate switches for notification pulse, message text, and now playing; a hint for Android 13+ "restricted settings".
- CI: optional stable signing key via a repository secret, so new builds install over old ones.
- QA: the audit now cross-checks symbols and resources across files and asserts the foreground-service ordering that the old audit missed.

## 0.2.2

- Prevent maintenance actions from starting a stopped overlay service.
- Clear in-memory notification previews even when the overlay service is no longer running.
- Invalidate queued notification callbacks when the privacy visibility policy changes.
- Upgrade to AGP 9.5.0 / Gradle 9.6.0.
- Cancel a deferred start when Stop is pressed, and show an access-needed status if overlay permission is revoked.
- Re-check notification preferences immediately before publishing an event.
- Add a 10-suite repeatable source audit plus an executable event-bus harness.

## 0.2.1 — bug fixes

- Require a real plugged-in state before showing charging status; a full but unplugged battery is not treated as charging.
- Refresh the battery percentage while charging.
- Guard notification callbacks with revisions so stale callbacks cannot overwrite newer notifications.
- Clear only the specific notification that timed out.
- Preserve the automatic privacy timeout when the user taps to expand or collapse the pill.
- Handle foreground-service and overlay startup failures without leaving the app marked as running.
- Disable automatic sticky restart after process death and reconcile the running indicator when the app returns.
- Build on pull requests as well as pushes.

## 0.2.0 — privacy + visual redesign

- Replace the wordmark-heavy idle pill with a smaller dot-matrix state and a single status signal.
- Redesign the expanded card with improved hierarchy and a battery progress bar.
- Add long-press to dismiss the current preview.
- Hide notification titles and bodies by default; add a separate explicit opt-in to reveal message text.
- Ignore ongoing and group-summary notifications.
- Clear a preview when its source notification is removed or after the preview timeout.
- Refresh the setup screen, camera alignment controls, permission status, app icon, and build workflow.

## 0.1.0 — first prototype

- Top-centred floating overlay with adjustable vertical offset.
- Tap to expand/collapse.
- Battery and charging status.
- Optional notification preview.
- GitHub Actions debug APK build.
