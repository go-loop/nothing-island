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
