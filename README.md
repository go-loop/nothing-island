# Nothing Island

An unofficial, privacy-first Dynamic Island-style overlay for Android. It is designed for a centred punch-hole camera: the pill stays horizontally centred near the top edge and has a fine-adjustable vertical offset.

> This is a personal beta, not a replacement for Android's system UI. It is not affiliated with Nothing Technology Limited. Android can draw some system surfaces above application overlays, and the exact camera alignment must be tuned on the device.

## What's new in v0.7.0

- **Made by Nothing.** Dot matrix is the default: dot clock and rings, mono capitals, one red signal. The settings app speaks the same language. A quieter **Clean** style is optional.
- **Nothing made up.** The brand caption, placeholder lines and the fake demo notification are gone from the island. *Show on island* opens the real home card.
- **Permissions that unlock real features** (all optional, asked only when you tap them, all local): answer and end calls directly, your next calendar event on the home card, a Do Not Disturb button, and a battery-optimisation exemption so Android does not stop the island. **Allow everything** walks through them once each.
- **Quick actions** on the home card: Light, Ring/Silent and Focus.
- **Make it yours.** Eight accent colours, optional tint from the music cover, card width, corner radius, how long cards stay, haptics, and **Quiet apps**.
- **Live preview.** The top half of the settings app is the real island view.

> **Not compiled or run.** v0.7.0 was written in an environment with no Kotlin compiler, Android SDK or device. The source audit (37 checks) passes and every edit was patched with exact-match assertions, but treat the first GitHub Actions build as the real test and report any compile error. `docs/preview/` shows the v0.6.0 dot-matrix renders, which the default style continues to match; `qa/run_preview.sh` regenerates the current look.

## What was new in v0.6.0

- **A real Nothing look.** Every card was redrawn around one hero and one signal red: a bold dot-matrix number (charging, clock, timer, battery), a Glyph-style **ring of dots** for levels, hairline ring buttons with solid white for the primary or switched-on one, and the dead top band reclaimed (label left of the camera, a live status right of it). Reference renders of every card are in `docs/preview/`.
- **Corners match your phone.** The open card uses the display's own corner radius (`Display.getRoundedCorner`, Android 12+), as a true circular arc, so its corners run parallel to the screen's. Switch in settings; falls back to 40 dp if the phone doesn't report one.
- **Clearing notifications is smooth.** Rows leave one after another (fade and slide) while the card springs down in step; before, the whole card blanked, shrank, then faded back. The live strip and headphone strip slide in and out the same way.
- **More like iOS, where Android allows it:**
  - Tap the collapsed island to **open the live app** (the call, a timer's app, your player); with nothing live it expands. Long-press or pull down to expand. (Switch: *Tap opens the app*.)
  - **Ringer and Do Not Disturb indicators** when the ringer switches between ring, vibrate and silent, and when Do Not Disturb turns on or off.
  - **Android 16 Live Updates** (promoted ongoing notifications, Android's equivalent of Live Activities) appear in the island with their status-chip text. They are shown only with *Show notification content* on, because the chip text is content.
  - **Time to full** on the charging card (`BatteryManager.computeChargeTimeRemaining`).
  - Pull-to-open, flick, mid-flight grab and drag-up-to-close from v0.5.0.
- **Sound Connect.** Its package is confirmed as `com.sony.songpal.mdr`. The island also reads the battery figure from Sound Connect's own notification (the one supported way to get what you already see there), labels the source, and shows the raw notification text in *Player capabilities* so you can check it. The headset's own HFP report wins if it sends one.

### What iOS does that Android does not allow

Android has no public API for: Face ID or unlock animations, AirDrop or NFC progress, screen-recording or hotspot indicators, other apps' Live Activities (only Android 16 Live Updates, above), two simultaneous activities as a pill plus a bubble (the island shows the highest-priority one in its wings), or per-app island controls. None of these are faked.

### Seeing the design without a phone

`qa/run_preview.sh` renders every card from the real drawing code through a Java2D stand-in for `android.graphics`, so layout and proportions are checked by eye on a laptop. `qa/run_preview.sh clear` steps the real springs through "clear notifications" and fails unless the card shrinks smoothly. Fonts are the nearest installed equivalents, so it is representative, not pixel-identical.

## What was new in v0.5.0

- **No more jump on collapse.** The island is now two windows: a small always-visible pill (the touch target) and a wide temporary stage where every motion is drawn. No visible window is ever resized horizontally, which is what made the old collapse snap sideways. See *How the collapse fix works* below.
- **Springs, not easing curves.** Opening, closing, the wings and the card height are independent physical springs. Pull the island down and the card follows your finger; let go and it springs open or back, carrying your flick speed. Grab it mid-flight, reverse it, flick it: nothing jumps. Drag the open card up to close it the same way.
- **Refined card.** Slightly taller music card (160 dp of content, was 128), a 4 dp grid, 20 dp side padding, larger artwork, a 34 dp continuous (squircle) corner that eases out of the capsule, content that arrives after the shape and leaves before it, and a control that scales when pressed.
- **Loop, shuffle and like buttons, when your player really has them.** See *Loop, shuffle and like* below.
- **Headphones.** A greeting when Bluetooth headphones connect, a strip with name, battery (if the headset reports it) and a volume bar, and a button into the maker's own app. See *Headphones* below.
- **Accessible.** Every control on the card is a real TalkBack node with a role, a state and an action; the seek bar and volume are adjustable; the system "remove animations" setting is honoured.
- **Live diagnostics** in the app (Headphones & music section): exactly which custom actions your current player advertises, so nothing about the loop button is guesswork.

### How the collapse fix works

The old version resized its single window to the card's width before opening and back to pill width the moment the collapse ended. Android does not always change a window's size and its pixels in one atomic step: for a frame or two the old picture can be shown in the new frame, anchored to the wrong edge. For a window centred on the screen that reads as the island jumping sideways and snapping back.

Now the pill window never changes width while it is visible, and the stage window is shown only while something is moving (it covers the pill, so what the pill window does underneath cannot be seen). The sequencing lives in `StageChoreographer`, which is plain Kotlin and is tested against a fake window system that fails on any visible horizontal resize, hiding the pill before the stage has drawn, or starting a spring before the first frame. A seeded fuzz test throws thousands of interleaved taps, drags, wing changes and content changes at it.

**What this does not prove:** I could not run the app on a phone while writing this, so the fix is verified by the choreography tests and by reasoning about the cause, not by watching your screen. If a jump remains, please say when (opening, closing, or when wings appear) and on which Android version; it narrows the cause quickly.

### Loop, shuffle and like

Android has no public "set repeat mode" call for media controllers. A player can only offer extra buttons as *custom actions* in its media session. The island therefore shows a loop button only when your player advertises an action whose id or label clearly says repeat or loop, and pressing it sends exactly that action back. It never invents one, and it hard-codes no player ids. Shuffle and like work the same way.

- The icon is the player's own, so a green "on" state stays green. A state is claimed only when the player's wording makes it certain ("Turn off repeat"); otherwise the button is neutral.
- TalkBack reads the player's own localised label and exposes the button as a toggle when the state is known.
- **Spotify:** whether its session advertises repeat is something only your phone can tell. Open the app, play a track, and read *Player capabilities* under *Headphones & music*. If repeat is listed it will appear on the card; if it is not, Android gives the island no way to press it. The only other supported route is Spotify's own App Remote SDK, which needs an app registered in Spotify's developer dashboard and tied to your signing key, so it is not included.

### Headphones

Everything here uses supported public APIs, and only what they allow:

- **Connection and name:** `AudioManager.registerAudioDeviceCallback`. No permission needed.
- **Battery:** Android has no public call to read a headset's battery (`BluetoothDevice.getBatteryLevel` is hidden). The one supported route is the Hands-Free Profile vendor event the headset itself sends (`+IPHONEACCEV`), delivered by `BluetoothHeadset.ACTION_VENDOR_SPECIFIC_HEADSET_EVENT`. It needs the `BLUETOOTH_CONNECT` permission, and shows a figure only if your headset actually sends the report. I could not test whether the Sony WH-CH720N does; if it does not, no battery is shown and nothing is guessed.
- **Companion app:** if Sony's app (package `com.sony.songpal.mdr`, "Sound Connect") is installed, a button opens it. The package name was checked against Sony's published listings; if the app is not installed the button simply does not appear.
- **Not possible:** noise cancelling, ambient sound and EQ run over a private Sony protocol that Android does not expose, so the island does not offer them.

## What was new in v0.4.0

- **Nothing look:** black, white and one red, dot-matrix numbers, dotted progress bars, and app icons on notifications.
- **Notifications in one place:** the last five notifications stay in the island, and an optional switch removes the system copy so you are not notified twice. The expanded card is 90% of the screen width.
- **Fits the camera:** the idle pill is only as wide as the cut-out, so it no longer covers status-bar icons.
- **Tappable:** Android never delivers touches inside the status bar to an app, so the island now has a small grip just below the status bar. Tap or swipe down on the grip.
- **Music card** with album art, scrub bar and controls, and tap-to-open for Spotify and other players.
- **Calls:** Answer, Decline and Hang up, with a call timer (uses the call notification's own buttons).
- **Live wings** beside the camera for calls, music and charging.
- **Live activities:** a running timer or stopwatch, a download or upload with a progress bar, and navigation appear as a strip under the island's card (and a live readout beside the camera in cover mode). Tap the strip to open the app. Titles are shown only when Show message text is on.

### Limits (Android, not this app)

Without cover mode, Android 12 and later can drop a tap that passes through a non-touchable overlay on its way to another app. The motion stage is such an overlay for the few hundred milliseconds that it animates, so a tap on an app under it, right at that moment, may not register. Cover mode (a trusted accessibility overlay) is not affected.


A normal overlay cannot draw over the status bar, the pulled-down notification shade or the lock screen, and it does not follow one-handed mode: those system layers sit above every normal app window. So by default the island hugs the camera, shows only a small grip below the status bar, and the status icons stay visible above it.

**Optional cover mode** (takes effect only once you switch Nothing Island on in Settings → Accessibility): the *Cover the status bar* switch draws the island in a window above the status bar. The island then covers the status icons, is tappable everywhere, and should also show on the lock screen and over the pulled-down shade (Android decides, and some phones differ). Android only allows that for an accessibility service, so this mode needs *Nothing Island* to be switched on in Settings → Accessibility (and *Allow restricted settings* in App info on sideloaded apps). The service declares no event types and cannot read window content; its code is empty apart from lending the island a window, and the audit checks that. One-handed mode is still not followed.

## What was new in v0.3.0

- **Fixed a crash** where the foreground service could stop itself before calling `startForeground()`.
- **Smoother animation:** the island now morphs with a soft spring and the card content no longer squashes mid-transition.
- **Now playing:** track, artist, progress and play/pause/skip buttons (opt-in).
- **Auto-align to camera:** one tap measures your cut-out and centres the pill on it.
- **Gestures:** swipe down to expand, swipe up to collapse, long-press to dismiss.
- Low-battery alerts, optional start on boot, hides in landscape, adaptive and themed launcher icon.

The full list of fixes is in `CHANGELOG.md`.

## Privacy and permissions

The app deliberately has **no `INTERNET` permission**, no analytics SDK. The only accessibility service is the optional, off-by-default cover mode above, which cannot read the screen.

- **Display over other apps** (`SYSTEM_ALERT_WINDOW`): required to draw the island. Android asks you to grant this from Settings.
- **Foreground service**: keeps the user-started overlay alive. Android shows an ongoing status notification with a Stop action.
- **Notification access**: optional. It is required only when you turn on notification pulses or now playing. Android's notification listener API gives the app access to notification content and to active media sessions. In the default mode, the app displays only the source app name and its icon. Message text requires a separate in-app opt-in.
- **Flashlight** (the Light button): no permission. It uses `CameraManager.setTorchMode`, which does not open the camera.
- **Optional, asked only when you tap them:** `ANSWER_PHONE_CALLS` (answer/end calls), `READ_CALENDAR` (your next event, read-only, in memory only), `ACCESS_NOTIFICATION_POLICY` (lists the app under Do Not Disturb access), `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (battery exemption). None of them can send data anywhere, because the app has no `INTERNET` permission.
- **Receive boot completed**: used only if you switch on "Start when phone boots".
- **Bluetooth** (`BLUETOOTH_CONNECT`): optional, asked for only when you use the Headphones switch. Used solely to receive the battery report that an already-connected headset sends. The app never scans, pairs or connects to anything, and requests no location permission.
- **Post notifications**: requested so Android can show the foreground-service status notification. If denied, Android may still run the foreground service but makes its notification less visible; use the Stop control in the app to stop the island.

Notification text and track titles are not written to preferences, files, databases, or network requests. The listener ignores notifications unless the island is running and previews are enabled, and media sessions are only observed while "Now playing" is on. Text remains in process memory while the preview is active, and is cleared when the notification is dismissed, the preview times out, previews are switched off, or the service is stopped. The app's preferences store only settings such as the top offset and privacy toggles.

## QA and regression tests

Run the source audit with `python3 qa/run_audit.py` and the JVM tests (spring physics, window choreography, layout, outline geometry, media-action matching, headphone parsing) with `qa/run_jvm_tests.sh` (needs `kotlinc` and a JDK, no Android SDK). The test list, results, executable event-bus harness, and device smoke-test checklist are in `qa/TEST_REPORT.md`. These source tests do not replace an Android SDK build or physical-device verification.

## Build with GitHub Actions

The repository includes `.github/workflows/build-apk.yml`. Push to `main` or `master`, or manually start **Build Nothing Island APK** from the Actions tab.

1. Create a GitHub repository.
2. Upload the **contents** of this project to the repository root. Include the hidden `.github` directory.
3. Open **Actions → Build Nothing Island APK**. The workflow runs automatically after a push; you can also select **Run workflow**.
4. Open the successful run and download the `nothing-island-debug-apk` artifact.
5. Extract the downloaded artifact ZIP. It contains `app-debug.apk` and `app-debug.apk.sha256`.
6. Open `app-debug.apk` on your Nothing phone and allow installation from the file source when Android asks.
7. Open Nothing Island, grant **Display over other apps**, then tap **Start island**.
8. Under **Setup**, switch on **Cover the status bar** (Accessibility) for the full island look, and **Notification access** for music, calls and timers.
9. Open **Camera alignment** and tap **Auto-align to camera** (portrait orientation). Fine-tune with the slider if needed.

To enable notification cards or now playing, switch the feature on and enable Nothing Island in Android's Notification Access settings. Message text remains hidden until you explicitly enable **Show message text**.

**If the Notification Access switch is greyed out** (Android 13+, sideloaded APK): open **App info** (there is a button in the app), tap the ⋮ menu, choose **Allow restricted settings**, then go back and enable the switch.

**Gestures:** tap the grip under the camera to expand or collapse, swipe down to expand, swipe up to collapse, long-press to dismiss a preview. Pull the notification shade down from anywhere beside the camera as usual.

### Updating the APK

By default, GitHub-hosted runners create a temporary debug-signing key for each build, so Android refuses to install a new APK over an older one. Either uninstall the old version first (this resets its settings), or give the build a stable key once:

```bash
keytool -genkey -v -keystore debug.keystore -storepass android -alias androiddebugkey \
  -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
base64 -w0 debug.keystore      # on macOS: base64 -i debug.keystore
```

Paste the output into a repository secret named `DEBUG_KEYSTORE_BASE64` (Settings → Secrets and variables → Actions). Every later build is signed with that key and installs over the previous one. Keep `debug.keystore` private. The APK is still a debug build for personal use, not for public distribution or a Play Store release.

## Build configuration

- App version: 0.8.0 (versionCode 11)
- Android Gradle Plugin: 9.5.0
- Gradle: 9.6.0
- Compile SDK: 36
- Target SDK: 35
- Minimum SDK: 26
- Java bytecode: 17
- GitHub Actions runner: Ubuntu with JDK 17

v0.5.0 was compiled with `kotlinc` 2.1.20 against the real API 36 `android.jar` with no errors, the source audit and the JVM tests pass, but the environment it was written in had no Gradle, Android build tools or device. The APK has not been built and nothing has been run on a phone. The GitHub Actions build is the first full build; treat the resulting APK as a test build and report any build or runtime error.

## License

MIT. See `LICENSE`.
