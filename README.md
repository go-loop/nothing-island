# Nothing Island — Personal Edition

An unofficial, privacy-first Dynamic Island-style overlay for Android. It is designed for a centred punch-hole camera: the pill stays horizontally centred near the top edge and has a fine-adjustable vertical offset.

> This is a personal beta, not a replacement for Android's system UI. It is not affiliated with Nothing Technology Limited. Android can draw some system surfaces above application overlays, and the exact camera alignment must be tuned on the device.

## What's new in v0.4.0

- **Nothing look:** black, white and one red, dot-matrix numbers, dotted progress bars, and app icons on notifications.
- **Notifications in one place:** the last five notifications stay in the island, and an optional switch removes the system copy so you are not notified twice. The expanded card is 90% of the screen width.
- **Fits the camera:** the idle pill is only as wide as the cut-out, so it no longer covers status-bar icons.
- **Tappable:** Android never delivers touches inside the status bar to an app, so the island now has a small grip just below the status bar. Tap or swipe down on the grip.
- **Music card** with album art, scrub bar and controls, and tap-to-open for Spotify and other players.
- **Calls:** Answer, Decline and Hang up, with a call timer (uses the call notification's own buttons).
- **Live wings** beside the camera for calls, music and charging.
- **Live activities:** a running timer or stopwatch, a download or upload with a progress bar, and navigation appear as a strip under the island's card (and a live readout beside the camera in cover mode). Tap the strip to open the app. Titles are shown only when Show message text is on.

### Limits (Android, not this app)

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
- **Notification access**: optional. It is required only when you turn on notification pulses or now playing. Android's notification listener API gives the app access to notification content and to active media sessions. In the default mode, the app displays only the source app name and a generic “New notification” label. Message text requires a separate in-app opt-in.
- **Receive boot completed**: used only if you switch on "Start when phone boots".
- **Post notifications**: requested so Android can show the foreground-service status notification. If denied, Android may still run the foreground service but makes its notification less visible; use the Stop control in the app to stop the island.

Notification text and track titles are not written to preferences, files, databases, or network requests. The listener ignores notifications unless the island is running and previews are enabled, and media sessions are only observed while "Now playing" is on. Text remains in process memory while the preview is active, and is cleared when the notification is dismissed, the preview times out, previews are switched off, or the service is stopped. The app's preferences store only settings such as the top offset and privacy toggles.

## QA and regression tests

Run the source audit with `python3 qa/run_audit.py`. The test list, results, executable event-bus harness, and device smoke-test checklist are in `qa/TEST_REPORT.md`. These source tests do not replace an Android SDK build or physical-device verification.

## Build with GitHub Actions

The repository includes `.github/workflows/build-apk.yml`. Push to `main` or `master`, or manually start **Build Nothing Island APK** from the Actions tab.

1. Create a GitHub repository.
2. Upload the **contents** of this project to the repository root. Include the hidden `.github` directory.
3. Open **Actions → Build Nothing Island APK**. The workflow runs automatically after a push; you can also select **Run workflow**.
4. Open the successful run and download the `nothing-island-debug-apk` artifact.
5. Extract the downloaded artifact ZIP. It contains `app-debug.apk` and `app-debug.apk.sha256`.
6. Open `app-debug.apk` on your Nothing phone and allow installation from the file source when Android asks.
7. Open Nothing Island, grant **Display over other apps**, then tap **START ISLAND**.
8. Open **Camera Alignment** and tap **AUTO-ALIGN TO CAMERA** (portrait orientation). Fine-tune with the slider if needed.

To enable notification pulses or now playing, switch the feature on and enable Nothing Island in Android's Notification Access settings. Message text remains hidden until you explicitly enable **Show message text**.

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

- App version: 0.4.0 (versionCode 6)
- Android Gradle Plugin: 9.5.0
- Gradle: 9.6.0
- Compile SDK: 36
- Target SDK: 35
- Minimum SDK: 26
- Java bytecode: 17
- GitHub Actions runner: Ubuntu with JDK 17

The source audit has been run, but the environment this version was written in had no Android SDK, Kotlin compiler or emulator, so v0.4.0 has not been compiled or tested on a physical Nothing Phone. The GitHub Actions build is the first compiler verification step; treat the resulting APK as a test build and report any build or runtime error.

## License

MIT. See `LICENSE`.
