# Changelog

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
