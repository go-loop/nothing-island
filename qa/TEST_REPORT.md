# v0.7.0 verification

## What was actually run

| Gate | Result |
| --- | --- |
| `python3 qa/run_audit.py` | 37 passed (29 earlier checks, two updated for settings that replaced constants, eight new) |
| Exact-match patching | Every source edit was applied by a script that aborts unless the text to replace occurs exactly the expected number of times. It aborted twice on my own miscounts and wrote nothing |
| Kotlin lexer (Pygments) over every `.kt` file | 0 error tokens, same as before the edits |
| Introduced-identifier scan | Every name added by the edits is declared in the project or is a hand-vetted Android/Kotlin API |
| Python transliteration of the appearance and agenda logic | The assumptions in `qa/jvm/AppearanceTest.kt` and `AgendaTest.kt` hold (presets visible on black, distinct; countdown rounding and relevance) |
| Diff review | Every changed hunk of `IslandPillView.kt` read against the original |

## What was NOT run (be sceptical of anything here)

- **No compiler.** This environment had no `kotlinc`, `javac`-for-Kotlin, Gradle, Android SDK or network. The lexer and audit catch unbalanced quotes, missing symbols and ordering mistakes, not type errors or wrong signatures. A compile error on the first GitHub Actions build is possible; please report the message.
- **`qa/jvm/AppearanceTest.kt`, `qa/jvm/AgendaTest.kt` and the updated `LayoutTest.kt` were never executed.** `qa/run_jvm_tests.sh` needs `kotlinc`.
- **The preview harness was not run**, so the Clean look has not been rendered even once. `docs/preview/` shows the v0.6.0 dot look, which is still the default. Run `qa/run_preview.sh` (and `JAVA_TOOL_OPTIONS=-Dpreview.style=clean qa/run_preview.sh` for the clean look) before trusting proportions. The three-button quick-action row, the calendar line and the clean style's numeral size (`HERO_SIZE_PER_PITCH`) are the layouts most likely to want a nudge.
- Nothing ran on a phone: touch, TalkBack, the settings preview, the torch and the quiet-apps list are verified by reading only.

## Device checklist for v0.7.0

1. **Build and launch.** Settings opens with the island preview at the top and animates open. Tap each scene chip (Home, Music, Call, Charging, Alert): the card should swap smoothly.
2. **Style.** Dot matrix is selected on a fresh install and the island has the grey outline and dot grid. Switch to Clean: the preview and the real island ("Show on island") lose both.
3. **Accent and cover tint.** Tap each swatch: unread dot, equaliser, charging ring, seek fill change. With a real player, cover tint on/off changes the music card's colour. Low battery and Decline stay red whatever the accent is.
4. **Width and corners.** Drag Card width to both ends on your phone: the card must not clip at the screen edges while opening (96% is the cap). Turn off Match phone corners and drag Corner radius.
5. **Placeholders gone.** Idle card: time, date and battery only, no caption. A notification with message text off shows the app name and icon, centred, with no second line. Music with no artist shows only the title.
6. **Quick actions.** Tap the idle island: Light (only with a back flash), Ring and, once Do Not Disturb access is granted, Focus sit under the clock. Each turns white when on and follows the real state if you change it from quick settings or the volume keys. Turn the island off with the torch on: the torch goes off. With another app using the camera, Light does nothing and must not crash. Ring only toggles ring/vibrate. TalkBack reads each as a toggle with its state.
7. **Quiet apps.** Choose an app, post a notification from it with Notification cards on: no card. A timer or call from the same app still appears. Un-choose it: cards return.
8. **Durations.** Close an opened card after N seconds; keep notification cards for N seconds.
9. **Permissions.** Under Setup, tap each optional row: the right prompt or system screen appears, the pill turns ON when granted, and nothing is asked at launch. Tap **Allow everything**: it works through the missing ones once each and stops, even if you decline. Deny calls twice: it should open App info.
10. **Calls.** With the phone-calls permission, Answer / Decline / Hang up act on the call from the island. Turn "Answer calls directly" off, or revoke the permission: the notification's own buttons are used instead.
11. **Calendar.** With a calendar event in the next 12 hours the home card shows its time, title and countdown; an event with no title shows just the time. Revoke the permission or turn the toggle off: the line disappears.
12. **Regressions to re-check from v0.6.0.** Collapse jump (open and close 20 times), clearing notifications, call Answer/Decline, music seek, headphone strip.

---

# v0.6.0 additions to the verification

| Gate | Result |
| --- | --- |
| `qa/run_preview.sh` renders 25 cards from the real `IslandPillView.onDraw` (Java2D stand-in for `android.graphics`) | all rendered, reviewed by eye |
| `qa/run_preview.sh clear` (real springs stepped through clear-notifications) | card 420 -> 202 dp over 30 frames, never grows, whole-card fade stays 1.00, settles at the expected height |
| JVM tests | 46 passed (adds Sound Connect parsing) |
| Source audit | 28 passed |

The preview caught three real bugs before shipping: status glyphs drawn ~3x too large, a leaving row that never retargeted, and a duplicated "CHARGING" caption. It cannot show touch, window, TalkBack or Bluetooth behaviour. Device checks to add to the list below: tap on the pill with a call / timer / music live (opens the app) versus idle (expands); long-press expands; flip the ringer switch and Do Not Disturb; check the card corners against the screen corners; clear notifications and watch the rows; with Sound Connect running, open *Player capabilities* and confirm the notification text and the parsed battery.

# v0.5.0 verification report

## What was actually run

| Gate | Result |
| --- | --- |
| Original v0.4.0 sources compiled with `kotlinc` 2.1.20 against the API 36 `android.jar` | 0 errors (baseline) |
| v0.5.0 sources compiled the same way | 0 errors |
| `qa/run_jvm_tests.sh` (pure Kotlin: spring, choreography, outline, layout, matching, parsing) | 44 passed, 0 failed |
| `python3 qa/run_audit.py` | 28 passed |
| Mutation check of the choreographer tests | Re-introducing each bug class (resize a visible window, hide the pill early, start a spring before the first frame, shrink a visible stage) makes a test fail |

## What was NOT run (be sceptical of anything here)

- No Gradle build, no AAPT/resource merge, no APK, no lint. Gradle and Maven were unreachable from the build environment.
- Nothing ran on a phone, an emulator or Robolectric. Drawing, touch handling, the WindowManager calls, TalkBack and Bluetooth are therefore verified by compilation, reading and the pure-logic tests only.
- The collapse-jump fix is verified at the level of window sequencing (the rules in `StageChoreographer`). Whether it removes the jump on your device is the first thing to check.
- The Sony WH-CH720N, Spotify and Sony's companion app were not available. Whether the headset reports battery over HFP, whether Spotify advertises a repeat action, and whether `com.sony.songpal.mdr` is the right package are all unverified.

## Device smoke checklist for v0.5.0

1. **Collapse jump.** Tap to open, tap to close, 20 times, watching the pill centre. Repeat with a notification preview auto-collapsing, with music playing (wings on), and with cover mode on and off. Note the Android version.
2. **Interactive drag.** Pull the pill down slowly (card follows the finger), release before halfway (springs shut), pull past halfway (springs open), flick quickly from a short distance (should open). Open the card and drag it up. Grab it mid-animation and reverse it.
3. **Wings.** Start and stop music, a timer and charging: the pill should grow and shrink smoothly with no sideways shift. Do it while the card is open, then close it.
4. **Music card.** Check proportions and spacing on your screen width. Hold a control down (scales), release. Drag the seek bar.
5. **Loop.** Open Headphones & music, play a Spotify track, read *Player capabilities*. If a repeat action is listed it must appear on the card and toggle in Spotify; if not, no loop button should appear. Try another player (YouTube Music, Poweramp) for comparison.
6. **Headphones.** Connect the WH-CH720N: a greeting card should appear without any permission. Grant Bluetooth access and reconnect: see whether a battery figure appears. Move the volume bar and compare with the system volume. If Sound Connect is installed, check the button opens it.
7. **TalkBack.** With the card open, swipe through controls: each should be named, the loop button should use the player's own label, and the seek bar and volume should be adjustable.
8. **Settings → Remove animations.** The island should snap, not spring.
9. **Landscape, screen off/on, switching cover mode mid-session, stopping the island while open.** No leftover windows, no crash.

---

# Nothing Island v0.4.0 — QA report

**Source revision:** 0.4.0 / versionCode 6

## Status: not yet compiled

The environment this version was written in had **no Android SDK, no Kotlin compiler and no network**.
The Kotlin has therefore never been through a compiler, and nothing has run on a device. The first real
compile is the GitHub Actions build. Everything below is static checking.

## What `python3 qa/run_audit.py` covers (23 tests)

| # | Suite | What is checked |
|---:|---|---|
| 1 | Toolchain / versions | AGP 9.5.0 + Gradle 9.6.0, compileSdk, version in build file matches README and changelog, changelog heading order. |
| 2 | Manifest | Permissions, exported flags, every declared component has a Kotlin file, boot receiver filters only `BOOT_COMPLETED`. |
| 3 | Permission surface | No INTERNET, Accessibility, SMS, contacts, call log, mic, location or QUERY_ALL_PACKAGES; no network/WebView code. |
| 4 | **Foreground-service ordering** | In `onStartCommand`, `startForeground` happens before the overlay-permission check and before any early exit of a START/DEMO command. This is the crash the old audit missed. |
| 5 | Overlay flags / API guards | Overlay flags, cutout-mode constants guarded by API level, window never resized from the animation loop. |
| 6 | Battery logic | Percent/charging model plus a model of the 20/10/5 % low-battery tiers. |
| 7 | Notification + media privacy | Overlay-alive gate first, filters, title/body not read unless opted in, media tracking gated by its own switch. |
| 8 | Event bus | Revision guards, key matching, nothing cacheable while the overlay is inactive, no persisted "running" flag. |
| 9 | Timers / policy changes | Event expiry, idle collapse, identity-based clearing, cleanup in `onDestroy`. |
| 10 | CI workflow | Triggers, JDK 17, SDK 36, build command, checksum, artifact, audit step, optional signing key. |
| 11 | Brackets | Balanced `() [] {}` in every Kotlin file, ignoring strings and comments. |
| 12 | Cross-file symbols | Every `IslandBus.x`, `IslandConstants.X`, `IslandService.X`, `IslandPillView.X`, `IslandKind.X` that is used is defined. |
| 13 | Resources | Every `R.*` and `@type/name` reference resolves to a defined resource; all XML parses. |
| 14 | Kotlin pitfalls | No `scaledDensity`, no UTF-16 `dropLast` truncation, no `getRunningServices`; every enum `when` has `else`. |
| 15 | Pill / boot receiver | Timers removed on detach, `performClick` override, boot receiver gated on switch + overlay permission. |
| 16 | Status-bar handle | The collapsed pill reaches below the status bar, the service reads `status_bar_height`, and both collapsed-window sizing sites use the taller touch window. |
| 17 | Calls | Answer/decline/hang-up use the call notification's own PendingIntents, behind the overlay-alive gate and the calls switch; API 34 background-start opt-in. |
| 22 | Recent list | Memory only, wiped on stop and on privacy changes, capped at five. |
| 23 | Live activities | Gated on the overlay-alive flag and the Live activities switch, title and text only with Show message text, memory only, every pill action handled by the service. |
| 21 | Move notifications | Opt-in; a single cancelNotification call, gated on the switch, shown text, dismissible, openable, not ongoing, safe categories, and only after the island holds the notification. |
| 20 | Cover mode | The accessibility service is a window lender only: no event types, no window content, empty event handler, no other API use, off by default. |
| 19 | Dot-matrix font | Pure drawing code (no font files, no network); every glyph has seven rows of five bits. |
| 18 | Package visibility | The manifest `<queries>` block is a single launcher-icon intent, not QUERY_ALL_PACKAGES. |

Each new structural test was mutation-checked: deliberately injecting a typo'd bus member, a missing constant,
an undefined drawable, an unbalanced brace, a reordered permission check, an unguarded API-30 constant and an
enum `when` without `else` all made the audit fail.

## What these checks cannot do

They are text and structure checks, not a compiler. They will not catch a type error, a wrong overload, a
missing import, or a platform API whose signature differs from what was assumed. Expect that the first CI
build may report a compile error that needs a one-line fix.

## Event-bus harness (`qa/EventBusHarness.kt`, 8 scenarios, **not run in this environment**)

Updated for the new bus API (event kinds, overlay-active gate, media). Run where `kotlinc` is installed:

```bash
kotlinc qa/kotlin-stubs/android/os/Looper.kt qa/kotlin-stubs/android/os/Handler.kt \
  app/src/main/java/com/nothingisland/app/IslandConstants.kt qa/EventBusHarness.kt \
  -include-runtime -d /tmp/eventbus.jar && java -jar /tmp/eventbus.jar
```

## Phone smoke tests (after the APK builds)

1. Start the island, tap AUTO-ALIGN TO CAMERA; confirm the pill sits on the camera. Fine-tune with the slider.
2. Tap Preview an example; watch the expand/collapse for squashed text. Try swipe down/up and long-press.
3. Revoke "Display over other apps" while running, then press Start: it must stop cleanly with no crash or ANR.
4. Enable Notification pulse + Notification Access; confirm title/body stay hidden by default.
5. Send a notification with emoji and very long text; the ellipsis must not break an emoji.
6. Enable Now playing; play music; check equaliser, title/artist, progress bar, play/pause and skip buttons.
7. Plug/unplug power; confirm the charge card, and unplugged-full is not shown as charging.
8. Drain to 20 % unplugged (or use `adb shell dumpsys battery set level 19`); confirm one low-battery card.
9. Rotate to landscape; the island must hide and return in portrait.
10. Tap to expand and wait: it must fold away after about 6 seconds.
11. Switch on Start on boot, reboot, and confirm the island returns.
12. Start a phone timer or stopwatch, a download, and navigation; confirm the strip under the card, the readout beside the camera in cover mode, and that tapping the strip opens the app.
12. Stop the island; confirm the status card says READY and the foreground notification disappears.
