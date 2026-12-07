#!/usr/bin/env python3
"""Repeatable source-level QA checks for Nothing Island.

These tests inspect source/configuration and run small semantic models. They are NOT a
compiler: they cannot replace an Android Gradle build, an emulator, or a test on the phone.
What they do try to catch is the class of mistakes a compiler would otherwise find first
(unmatched brackets, references to symbols/resources that do not exist) plus ordering
invariants that string-matching alone cannot see (e.g. startForeground before early exits).
"""
from __future__ import annotations

import re
import sys
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app"
MAIN = APP / "src/main"
JAVA = MAIN / "java/com/nothingisland/app"
RES = MAIN / "res"
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"

SRC = {p.stem: p.read_text() for p in JAVA.glob("*.kt")}
SERVICE, ACTIVITY, LISTENER = SRC["IslandService"], SRC["MainActivity"], SRC["IslandNotificationListener"]
BUS, PILL, BOOT = SRC["IslandConstants"], SRC["IslandPillView"], SRC["BootReceiver"]
MANIFEST = ET.parse(MAIN / "AndroidManifest.xml").getroot()
WORKFLOW = (ROOT / ".github/workflows/build-apk.yml").read_text()


def strip_kotlin(src: str) -> str:
    """Remove comments and string/char literals so structural checks are not fooled."""
    out, i, n = [], 0, len(src)
    while i < n:
        if src.startswith("//", i):
            j = src.find("\n", i)
            i = n if j < 0 else j
        elif src.startswith("/*", i):
            j = src.find("*/", i + 2)
            i = n if j < 0 else j + 2
        elif src.startswith('"""', i):
            j = src.find('"""', i + 3)
            i = n if j < 0 else j + 3
            out.append('""')
        elif src[i] in "\"'":
            q, j = src[i], i + 1
            while j < n and src[j] != q:
                j += 2 if src[j] == "\\" else 1
            out.append(q + q)
            i = j + 1
        else:
            out.append(src[i])
            i += 1
    return "".join(out)


def body_of(src: str, signature: str) -> str:
    """Return the text of the function/block that starts at `signature`."""
    start = src.index(signature)
    brace = src.index("{", start)
    depth, i = 0, brace
    while i < len(src):
        depth += {"{": 1, "}": -1}.get(src[i], 0)
        if depth == 0:
            return src[start : i + 1]
        i += 1
    raise AssertionError("unbalanced braces after " + signature)


def permissions() -> set[str]:
    return {n.attrib.get(ANDROID_NS + "name", "") for n in MANIFEST.findall("uses-permission")}


def defined_resources() -> dict[str, set[str]]:
    found: dict[str, set[str]] = {}
    for folder in RES.iterdir():
        kind = folder.name.split("-")[0]
        for f in folder.glob("*.xml"):
            if kind == "values":
                for node in ET.parse(f).getroot():
                    found.setdefault(node.tag if node.tag != "item" else node.attrib["type"], set()).add(node.attrib["name"])
            else:
                found.setdefault(kind, set()).add(f.stem)
    return found


class NothingIslandAudit(unittest.TestCase):
    # 1. Project, version and toolchain coherence.
    def test_01_project_and_toolchain_consistency(self):
        app_build = (APP / "build.gradle.kts").read_text()
        root_build = (ROOT / "build.gradle.kts").read_text()
        readme = (ROOT / "README.md").read_text()
        changelog = (ROOT / "CHANGELOG.md").read_text()
        self.assertIn('version "9.5.0"', root_build)
        self.assertIn("gradle-version: '9.6.0'", WORKFLOW)
        self.assertIn("compileSdk = 36", app_build)
        code = re.search(r"versionCode = (\d+)", app_build).group(1)
        name = re.search(r'versionName = "([^"]+)"', app_build).group(1)
        self.assertIn(f"App version: {name} (versionCode {code})", readme)
        self.assertTrue(changelog.lstrip().startswith("# Changelog"), "changelog heading must come first")
        self.assertRegex(changelog, rf"## {re.escape(name)}\b")

    # 2. Manifest and component contract; every declared class has source.
    def test_02_manifest_components(self):
        perms = permissions()
        self.assertTrue({
            "android.permission.SYSTEM_ALERT_WINDOW",
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.RECEIVE_BOOT_COMPLETED",
        }.issubset(perms))
        declared = {}
        for tag in ("activity", "service", "receiver"):
            for node in MANIFEST.findall(f"./application/{tag}"):
                declared[node.attrib[ANDROID_NS + "name"]] = node
        for name in declared:
            self.assertIn(name.lstrip("."), SRC, f"manifest declares {name} but no such Kotlin file")
        island = declared[".IslandService"]
        self.assertEqual(island.attrib[ANDROID_NS + "exported"], "false")
        self.assertEqual(island.attrib[ANDROID_NS + "foregroundServiceType"], "specialUse")
        listener = declared[".IslandNotificationListener"]
        self.assertEqual(listener.attrib[ANDROID_NS + "permission"], "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE")
        boot = declared[".BootReceiver"]
        self.assertEqual(boot.attrib[ANDROID_NS + "exported"], "false")
        actions = [a.attrib[ANDROID_NS + "name"] for a in boot.iter("action")]
        self.assertEqual(actions, ["android.intent.action.BOOT_COMPLETED"])

    # 3. Permission minimisation / data egress.
    def test_03_no_network_accessibility_or_sensitive_permissions(self):
        forbidden = {
            "android.permission.INTERNET", "android.permission.BIND_ACCESSIBILITY_SERVICE",
            "android.permission.READ_SMS", "android.permission.READ_CONTACTS",
            "android.permission.READ_CALL_LOG", "android.permission.RECORD_AUDIO",
            "android.permission.ACCESS_FINE_LOCATION", "android.permission.QUERY_ALL_PACKAGES",
        }
        self.assertTrue(permissions().isdisjoint(forbidden))
        joined = "\n".join(SRC.values())
        for banned in ("WebView", "HttpURLConnection", "java.net.", "okhttp"):
            self.assertNotIn(banned, joined)

    # 4. THE crash fix: startForeground must precede every early exit of a START/DEMO command.
    def test_04_foreground_promotion_precedes_early_exits(self):
        body = body_of(SERVICE, "override fun onStartCommand")
        enter = body.index("enterForeground()")
        for later in ("Settings.canDrawOverlays(this)", "addIslandOverlay()"):
            self.assertLess(enter, body.index(later), f"{later} runs before startForeground")
        # Every shutDown that follows the promotion is fine; the only exits allowed before it
        # are the explicit STOP and the non-start (null/stale) commands, which were never
        # started through startForegroundService().
        before = body[: body.index("enterForeground()")]
        self.assertEqual(before.count("canDrawOverlays"), 0)
        self.assertIn("action != ACTION_START && action != ACTION_DEMO", body)
        self.assertIn("START_NOT_STICKY", body)
        self.assertNotIn("START_STICKY", SERVICE)
        self.assertIn("stopForeground(STOP_FOREGROUND_REMOVE)", SERVICE)

    # 5. Overlay geometry, flags and API-level guards.
    def test_05_overlay_flags_and_api_guards(self):
        for needle in ("TYPE_APPLICATION_OVERLAY", "Gravity.TOP or Gravity.CENTER_HORIZONTAL",
                       "FLAG_NOT_FOCUSABLE", "FLAG_NOT_TOUCH_MODAL", "manager.addView(rest, restLayout)",
                       "manager.addView(stage, stageLayout)", "manager.removeView(view)"):
            self.assertIn(needle, SERVICE)
        cutout = SERVICE[SERVICE.index("private fun overlayParams"): SERVICE.index("private fun centredPx")]
        always, short = cutout.index("CUTOUT_MODE_ALWAYS"), cutout.index("CUTOUT_MODE_SHORT_EDGES")
        self.assertLess(cutout.rindex("SDK_INT >= 30", 0, always), always)
        self.assertLess(cutout.rindex("SDK_INT >= 28", 0, short), short)
        # Windows are only touched through two helpers (and never from the pill's animation
        # loop), so a resize can only happen where the choreographer allows it.
        self.assertNotIn("updateViewLayout", PILL)
        self.assertEqual(SERVICE.count("manager.updateViewLayout("), 2, "only updateLayoutSafely and updatePosition may resize")
        self.assertIn("landscape", SERVICE)

    # 6. Battery and low-battery logic, modelled.
    def test_06_battery_and_low_battery_rules(self):
        self.assertIn("pluggedIn && (", SERVICE)
        self.assertIn("BATTERY_STATUS_FULL", SERVICE)
        self.assertIn("coerceAtLeast(1)", SERVICE)

        def percent(level, scale):
            return max(0, min(100, round(level * 100 / max(scale, 1)))) if level >= 0 else -1
        self.assertEqual([percent(50, 100), percent(3, 0), percent(150, 100), percent(-1, 100)], [50, 100, 100, -1])

        def tier(p):
            return 5 if p <= 5 else 10 if p <= 10 else 20 if p <= 20 else None

        def run(readings):
            """Mirror of checkLowBattery: announce once per newly entered tier, not on the first reading."""
            current, alerts, first = None, [], True
            for p in readings:
                t = tier(p)
                if t is None:
                    current = None
                elif current is None or t < current:
                    current = t
                    if not first:
                        alerts.append(t)
                first = False
            return alerts
        self.assertEqual(run([50, 21, 20, 19, 12, 10, 9, 5, 4]), [20, 10, 5])
        self.assertEqual(run([15, 14, 13]), [], "first reading must only prime the tier")
        self.assertEqual(run([50, 19, 25, 19]), [20, 20], "recovering above 20% re-arms the alert")
        self.assertIn("lowBatteryTier", SERVICE)

    # 7. Notification privacy gates.
    def test_07_notification_privacy_gates(self):
        body = body_of(LISTENER, "override fun onNotificationPosted")
        self.assertLess(body.index("IslandBus.isOverlayActive"), body.index("KEY_PREVIEWS_ENABLED"))
        for needle in ("sbn.packageName == packageName", "FLAG_GROUP_SUMMARY", "FLAG_ONGOING_EVENT",
                       "VISIBILITY_SECRET", "CATEGORY_TRANSPORT"):
            self.assertIn(needle, body)
        gate = body.index("if (revealContent)")
        self.assertLess(gate, body.index("EXTRA_TITLE"))
        self.assertLess(gate, body.index("EXTRA_BIG_TEXT"))
        self.assertIn('title = appLabel', body)
        self.assertGreater(body.rindex("KEY_SHOW_NOTIFICATION_CONTENT"), body.index("val title: String"))
        # Media is opt-in and only tracked while the overlay is alive.
        sync = body_of(LISTENER, "private fun syncMedia")
        self.assertIn("KEY_MEDIA_ENABLED, true", sync)
        self.assertIn("IslandBus.isOverlayActive", sync)

    # 8. Event bus invariants.
    def test_08_event_bus_invariants(self):
        for needle in ("private val lock = Any()", "++revision", "revision == eventRevision && latestEvent === event",
                       "latestEvent?.notificationKey != notificationKey", "revision == removalRevision && latestEvent == null",
                       "revision == clearRevision && latestEvent == null"):
            self.assertIn(needle, BUS)
        publish = body_of(BUS, "fun publish(")
        self.assertIn("if (!isOverlayActive) return", publish)
        self.assertIn("if (info != null && !isOverlayActive) return", body_of(BUS, "fun publishMedia"))
        off = body_of(BUS, "fun setOverlayActive")
        self.assertIn("latestEvent = null", off)
        self.assertIn("latestMedia = null", off)
        self.assertNotIn("KEY_SERVICE_RUNNING", "\n".join(SRC.values()), "running state must be in-process")

    # 9. Expiry, idle collapse and policy invalidation.
    def test_09_timers_and_policy_changes(self):
        # v0.7.0: both durations are settings, read through clamping helpers.
        self.assertIn("private fun alertDurationMs", SERVICE)
        self.assertIn("clampAlertSeconds", body_of(SERVICE, "private fun alertDurationMs"))
        self.assertIn("collapseDelayMs()", body_of(SERVICE, "private fun scheduleIdleCollapse"))
        self.assertIn("clampCollapseSeconds", body_of(SERVICE, "private fun collapseDelayMs"))
        drop = body_of(SERVICE, "private fun dropEvent")
        self.assertIn("IslandBus.clearIf(event)", drop)
        self.assertIn("removeCallbacks(eventExpiryRunnable)", drop)
        self.assertIn("removeCallbacks(idleCollapseRunnable)", body_of(SERVICE, "private fun showEvent"))
        self.assertIn("latestEvent == null", body_of(SERVICE, "private fun scheduleIdleCollapse"))
        self.assertIn("IslandKind.NOTIFICATION", SERVICE[SERVICE.index("IslandBus.observer ="):SERVICE.index("IslandBus.mediaObserver =")])
        self.assertIn("IslandBus.clear()", body_of(ACTIVITY, "private fun clearCurrentPreview"))
        self.assertIn("clearCurrentPreview()", ACTIVITY[ACTIVITY.index("Changing the visibility policy"):])
        destroy = body_of(SERVICE, "override fun onDestroy")
        self.assertIn("IslandBus.setOverlayActive(false)", destroy)
        self.assertIn("unregisterOnSharedPreferenceChangeListener", destroy)

    # 10. CI workflow.
    def test_10_ci_workflow(self):
        for needle in ("pull_request:", "actions/checkout@v4", "actions/setup-java@v4", "java-version: '17'",
                       '"platforms;android-36"', "gradle --no-daemon --stacktrace :app:assembleDebug",
                       "sha256sum", "actions/upload-artifact@v4", "nothing-island-debug-apk",
                       "python3 qa/run_audit.py", "DEBUG_KEYSTORE_BASE64"):
            self.assertIn(needle, WORKFLOW)

    # 11. Static stand-ins for the compiler: brackets, cross-file symbols, resources.
    def test_11_brackets_balance(self):
        pairs = {")": "(", "]": "[", "}": "{"}
        for name, text in SRC.items():
            stack = []
            for ch in strip_kotlin(text):
                if ch in "([{":
                    stack.append(ch)
                elif ch in ")]}":
                    self.assertTrue(stack and stack.pop() == pairs[ch], f"unmatched {ch} in {name}.kt")
            self.assertFalse(stack, f"unclosed bracket in {name}.kt")

    def test_12_cross_file_symbols_exist(self):
        bus_members = set(re.findall(r"^\s*(?:@Volatile\s+)?(?:fun|var|val)\s+(\w+)", BUS[BUS.index("internal object IslandBus"):], re.M))
        bus_members |= set(re.findall(r"@Volatile\s*\n\s*(?:var|val)\s+(\w+)", BUS))
        const_members = set(re.findall(r"const val (\w+)", BUS[: BUS.index("enum class IslandKind")]))
        service_members = set(re.findall(r"const val (\w+)", SERVICE[SERVICE.index("companion object"):]))
        pill_members = set(re.findall(r"const val (\w+)", PILL[PILL.index("companion object"):]))
        kinds = set(re.findall(r"\b([A-Z_]+)\b", re.search(r"enum class IslandKind \{([^}]*)\}", BUS).group(1)))
        for name, text in SRC.items():
            code = strip_kotlin(text)
            for member in re.findall(r"\bIslandBus\.(\w+)", code):
                self.assertIn(member, bus_members, f"{name}.kt uses IslandBus.{member}")
            for member in re.findall(r"\bIslandConstants\.(\w+)", code):
                self.assertIn(member, const_members, f"{name}.kt uses IslandConstants.{member}")
            for member in re.findall(r"\bIslandService\.(\w+)", code):
                self.assertIn(member, service_members, f"{name}.kt uses IslandService.{member}")
            for member in re.findall(r"(?<!@)\bIslandPillView\.(\w+)", code):
                self.assertIn(member, pill_members, f"{name}.kt uses IslandPillView.{member}")
            for member in re.findall(r"\bIslandKind\.(\w+)", code):
                self.assertIn(member, kinds, f"{name}.kt uses IslandKind.{member}")
        # Calls into IslandNotificationListener's companion.
        self.assertIn("fun requestMediaSync", LISTENER)

    def test_13_resources_resolve(self):
        have = defined_resources()
        used = set()
        for text in SRC.values():
            used |= set(re.findall(r"\bR\.(\w+)\.(\w+)", strip_kotlin(text)))
        for f in list(RES.rglob("*.xml")) + [MAIN / "AndroidManifest.xml"]:
            used |= set(re.findall(r"@(\w+)/(\w+)", f.read_text()))
        for kind, name in sorted(used):
            if kind in ("android", "string", "style", "color", "drawable", "mipmap", "id"):
                if kind in ("android", "id"):
                    continue
                self.assertIn(name, have.get(kind, set()), f"@{kind}/{name} is referenced but not defined")
        # Each XML resource file is well formed.
        for f in RES.rglob("*.xml"):
            ET.parse(f)

    def test_14_kotlin_pitfalls(self):
        joined = "\n".join(strip_kotlin(t) for t in SRC.values())
        self.assertNotIn("scaledDensity", joined, "deprecated and breaks fixed layouts")
        self.assertNotIn("dropLast(1)", joined, "UTF-16 truncation can split emoji; use TextUtils.ellipsize")
        self.assertNotIn("getRunningServices", joined, "running state comes from IslandBus")
        self.assertNotIn("setLayerType", joined)
        # Non-exhaustive `when` over an enum is a compile error in modern Kotlin: each must have else.
        for name, text in SRC.items():
            code = strip_kotlin(text)
            for m in re.finditer(r"when \((?:activeEvent\.kind|mode)\) \{", code):
                block = body_of(code, code[m.start():])
                # Either an else branch, or every enum entry named (kotlinc proves exhaustiveness).
                every_mode = all(("Mode." + e + " ->") in block for e in ("MEDIA", "CALL", "EVENT", "POWER", "READY"))
                self.assertTrue("else ->" in block or every_mode, f"{name}.kt: enum when is not exhaustive")

    def test_15_ui_never_blocks_on_window_updates(self):
        # The pill must not own timers that outlive it.
        self.assertIn("removeCallbacks(tickRunnable)", PILL)
        self.assertIn("removeCallbacks(longPressRunnable)", PILL)
        self.assertIn("TextUtils.ellipsize", PILL)
        self.assertIn("override fun performClick", PILL)
        self.assertIn("onReceive", BOOT)
        self.assertIn("KEY_START_ON_BOOT", BOOT)
        self.assertIn("Settings.canDrawOverlays", BOOT)

    # 16. v0.4.0: the collapsed island must be touchable below the status bar.
    def test_16_status_bar_handle(self):
        self.assertIn("fun setStatusBarHeight", PILL)
        self.assertIn("fun collapsedWindowHeightDp", PILL)
        self.assertIn("HANDLE_DP", PILL)
        self.assertIn("status_bar_height", SERVICE)
        self.assertIn("setStatusBarHeight", SERVICE)
        # The rest window (the touch target) must use the taller touch window everywhere.
        self.assertIn("rest.collapsedWindowHeightDp()", SERVICE)
        self.assertNotIn("rest.collapsedHeightDp()", SERVICE)
        self.assertNotIn("view.collapsedHeightDp()", SERVICE)

    # 17. v0.4.0: calls use the notification's own PendingIntents and stay behind their gates.
    def test_17_call_handling(self):
        for needle in ("android.answerIntent", "android.declineIntent", "android.hangUpIntent",
                       "CATEGORY_CALL", "KEY_CALLS_ENABLED"):
            self.assertIn(needle, LISTENER)
        body = body_of(LISTENER, "override fun onNotificationPosted")
        self.assertLess(body.index("IslandBus.isOverlayActive"), body.index("handleCall"))
        self.assertIn("if (info != null && !isOverlayActive) return", BUS)
        self.assertIn("MODE_BACKGROUND_ACTIVITY_START_ALLOWED", SRC["IslandSupport"])
        self.assertIn("SDK_INT >= 34", SRC["IslandSupport"])
        for action in ("ANSWER", "DECLINE", "HANG_UP", "OPEN_CALL", "OPEN_EVENT", "OPEN_PLAYER"):
            self.assertIn(f"PillAction.{action}", SERVICE)

    # 18. v0.4.0: manifest visibility query is narrow.
    def test_18_package_visibility_is_narrow(self):
        queries = MANIFEST.findall("./queries/intent")
        self.assertEqual(len(queries), 1)
        cats = [c.attrib[ANDROID_NS + "name"] for c in queries[0].iter("category")]
        self.assertEqual(cats, ["android.intent.category.LAUNCHER"])

    # 19. v0.4.0: the dot-matrix font is pure drawing code.
    def test_19_dot_font(self):
        font = SRC["DotFont"]
        self.assertIn("fun draw(", font)
        self.assertIn("drawCircle", font)
        for forbidden in ("Typeface", "assets", "Resources", "URL"):
            self.assertNotIn(forbidden, font)
        rows = re.findall(r'"(\S) ((?:[01]{5} ?){7})"', font)
        self.assertGreaterEqual(len(rows), 40)
        for char, bits in rows:
            self.assertEqual(len(bits.split()), 7, char)

    # 20. v0.4.0: optional cover mode. The accessibility service is allowed only as a window
    # lender: no events, no window content, off by default, and nothing in the app uses it for more.
    def test_20_accessibility_is_only_a_window_lender(self):
        cfg = (MAIN / "res/xml/island_accessibility_service.xml").read_text()
        self.assertIn('android:canRetrieveWindowContent="false"', cfg)
        for attr in ("accessibilityEventTypes", "accessibilityFlags", "canPerformGestures",
                     "canTakeScreenshot", "canRequestFilterKeyEvents", "packageNames",
                     "canControlMagnification", "canRequestTouchExplorationMode"):
            self.assertNotIn(attr, cfg)

        code = strip_kotlin(SRC["IslandAccessibilityService"])
        event = body_of(code, "override fun onAccessibilityEvent")
        self.assertEqual(re.sub(r"[\s{}]", "", event.split(")", 1)[1]), "")
        for banned in ("rootInActiveWindow", "getWindows", "windows", "performGlobalAction",
                       "dispatchGesture", "takeScreenshot", "findFocus", "getRootInActiveWindow",
                       "AccessibilityNodeInfo", "serviceInfo", "setServiceInfo"):
            self.assertNotIn(banned, code)

        # The rest of the app may only ask the service for a window manager.
        for name, text in SRC.items():
            if name == "IslandAccessibilityService":
                continue
            uses = re.findall(r"IslandAccessibilityService\.\w+", strip_kotlin(text))
            self.assertTrue(all(u == "IslandAccessibilityService.instance" for u in uses), name)

        # Off by default; the manifest entry is permission-protected and has no extras.
        self.assertIn("KEY_COVER_MODE, true", SERVICE)
        svc = [e for e in MANIFEST.findall("./application/service")
               if e.attrib[ANDROID_NS + "name"] == ".IslandAccessibilityService"][0]
        self.assertEqual(svc.attrib[ANDROID_NS + "permission"], "android.permission.BIND_ACCESSIBILITY_SERVICE")
        self.assertEqual(len(list(svc.iter("meta-data"))), 1)
        self.assertIn("TYPE_ACCESSIBILITY_OVERLAY", SERVICE)

    # 21. v0.4.0: moving notifications into the island is opt-in and cautious.
    def test_21_replace_system_notifications_is_gated(self):
        listener = SRC["IslandNotificationListener"]
        # cancelNotification exists in exactly one place.
        self.assertEqual(strip_kotlin(listener).count("cancelNotification("), 1)
        body = body_of(listener, "private fun replaceSystemNotification")
        for needle in ("revealContent", "KEY_REPLACE_SYSTEM", "isOverlayActive", "isClearable",
                       "contentIntent", "FLAG_FOREGROUND_SERVICE", "FLAG_NO_CLEAR",
                       "FLAG_ONGOING_EVENT", "KEEP_IN_SHADE", "IslandBus.recent()"):
            self.assertIn(needle, body)
        # It runs only after the island has published the notification.
        posted = body_of(listener, "override fun onNotificationPosted")
        self.assertLess(posted.index("IslandBus.publish("), posted.index("replaceSystemNotification("))
        for category in ("CATEGORY_ALARM", "CATEGORY_CALL", "CATEGORY_TRANSPORT", "CATEGORY_NAVIGATION",
                         "CATEGORY_PROGRESS", "CATEGORY_REMINDER"):
            self.assertIn(category, listener)
        # Our own cancellations must not empty the island's list.
        removed = body_of(listener, "override fun onNotificationRemoved")
        self.assertIn("REASON_LISTENER_CANCEL", removed)
        self.assertIn("forgetHistory", removed)
        # Off by default (the settings toggle defaults to false and the listener reads false).
        self.assertIn("KEY_REPLACE_SYSTEM, false", listener)
        self.assertIn('KEY_REPLACE_SYSTEM, false', ACTIVITY)

    # 22. v0.4.0: the recent list is memory only and wiped with the rest.
    def test_22_history_is_memory_only_and_wiped(self):
        bus = body_of(BUS, "internal object IslandBus")
        self.assertIn("history.clear()", bus)
        self.assertGreaterEqual(bus.count("history.clear()"), 3)
        self.assertIn("MAX_HISTORY", bus)
        self.assertNotIn("getSharedPreferences", strip_kotlin(bus))

    # 23. v0.4.0: live activities are gated, privacy-aware and memory only.
    def test_23_live_activities_are_gated_and_private(self):
        listener = SRC["IslandNotificationListener"]
        handle = body_of(listener, "private fun handleLive")
        self.assertIn("IslandBus.isOverlayActive", handle)
        self.assertIn("KEY_LIVE_ACTIVITIES", handle)
        self.assertIn("KEY_SHOW_NOTIFICATION_CONTENT", handle)
        self.assertIn("if (reveal)", handle)
        bus = body_of(SRC["IslandConstants"], "internal object IslandBus")
        publish = body_of(bus, "fun publishLive")
        self.assertIn("isOverlayActive", publish)
        self.assertNotIn("getSharedPreferences", strip_kotlin(bus))
        # The toggle exists, is on by default in the app and in the listener.
        self.assertIn("KEY_LIVE_ACTIVITIES, true", ACTIVITY)
        self.assertIn("KEY_LIVE_ACTIVITIES, true", listener)
        # Every pill action is handled by the service.
        pill = SRC["IslandPillView"]
        enum = body_of(pill, "enum class PillAction")
        service = SRC["IslandService"]
        for name in re.findall(r"[A-Z_]{3,}", enum):
            self.assertIn("PillAction." + name, service, name)

    # 24. v0.5.0: the collapse-jump fix. No visible window may ever change width.
    def test_24_two_window_architecture(self):
        choreo = SRC["StageChoreographer"]
        self.assertIn("enum class PillRole", PILL)
        self.assertIn("PillRole.REST", SERVICE)
        self.assertIn("PillRole.STAGE", SERVICE)
        self.assertIn("StageChoreographer(windowPort)", SERVICE)
        self.assertIn(": StagePort", SERVICE)
        # The motion path draws; it never asks for a window change.
        self.assertNotIn("WindowManager", PILL)
        # Windows must be centred identically, to the pixel.
        self.assertIn("fun centredPx", SERVICE)
        self.assertIn("(screen - px) % 2", SERVICE)
        # A window that cannot draw must not stall the sequence.
        self.assertIn("FRAME_TIMEOUT_MS", SERVICE)
        # The rules are written down next to the code that enforces them.
        for rule in ("never changes width", "only while the stage is visible AND has drawn", "first frame"):
            self.assertIn(rule, choreo.replace("\n * ", " ").replace("\n", " "), rule)

    # 25. v0.5.0: the loop button is real or absent, never invented.
    def test_25_media_extras_are_capability_driven(self):
        code = "\n".join(strip_kotlin(t) for t in SRC.values())
        self.assertNotIn("setRepeatMode", code, "not a public MediaController API; would be invented")
        self.assertNotIn("com.spotify", code, "no hard-coded player ids: the player's own actions are used")
        self.assertIn("MediaActionMatcher.match", LISTENER)
        press = body_of(LISTENER, "override fun pressSlot")
        self.assertIn("sendCustomAction", press)
        self.assertIn("controller.playbackState?.customActions", press)
        # The island only draws a slot the listener found.
        self.assertIn("slotLeft = left", PILL)
        self.assertIn("val byType = media.slots.associateBy", PILL)
        # State is only claimed when the wording is unambiguous.
        self.assertIn("SlotHint.UNKNOWN", SRC["MediaActionMatcher"])
        # TalkBack gets the player's own (localised) label.
        self.assertIn("ID_SLOT_L -> slotLeft?.label", PILL)

    # 26. v0.5.0: headphones use public APIs only, and ask for the least permission.
    def test_26_headphones_use_public_apis_only(self):
        hm = strip_kotlin(SRC["HeadphoneMonitor"])
        for needle in ("registerAudioDeviceCallback", "ACTION_VENDOR_SPECIFIC_HEADSET_EVENT", "TYPE_BLUETOOTH_A2DP"):
            self.assertIn(needle, hm)
        for hidden in ("getBatteryLevel", "getMetadata", "getMethod", "getDeclaredMethod", "Class.forName",
                       "setAccessible", "ACTION_BATTERY_LEVEL_CHANGED", "createRfcommSocket", "BluetoothGatt"):
            self.assertNotIn(hidden, "\n".join(strip_kotlin(t) for t in SRC.values()), hidden + " is hidden/unsupported or out of scope")
        perms = permissions()
        self.assertIn("android.permission.BLUETOOTH_CONNECT", perms)
        for bad in ("android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_ADMIN",
                    "android.permission.ACCESS_COARSE_LOCATION", "android.permission.ACCESS_FINE_LOCATION"):
            self.assertNotIn(bad, perms)
        # Connection detection must work with no permission at all.
        self.assertIn("hasBluetoothPermission", hm)
        self.assertIn("if (receiverRegistered || !hasBluetoothPermission(context)) return", hm)
        # Memory only, wiped with the overlay.
        self.assertIn("latestHeadphones = null", BUS)
        self.assertNotIn("getSharedPreferences", hm)

    # 27. v0.5.0: every control on the canvas is reachable by TalkBack.
    def test_27_accessibility_tree(self):
        for needle in ("AccessibilityNodeProvider", "HOST_VIEW_ID", "ACTION_SET_PROGRESS", "RangeInfo",
                       "setBoundsInScreen", "ACTION_CLICK", "isCheckable"):
            self.assertIn(needle, PILL)
        # Touch and TalkBack share one code path for every control, so they cannot disagree.
        self.assertIn("private fun activate(hit: Hit): Boolean", PILL)
        self.assertGreaterEqual(PILL.count("activate(hit)"), 2)
        # Reduce-motion is honoured.
        self.assertIn("ANIMATOR_DURATION_SCALE", SRC["IslandMotion"])
        self.assertIn("reduceMotion", PILL)

    # 28. v0.5.0: the files the JVM tests compile must stay free of Android classes.
    def test_28_pure_files_have_no_android_imports(self):
        for name in ("IslandSpring", "IslandOutline", "SonyBatteryParser", "IslandLayout", "StageChoreographer", "MediaActionMatcher", "HeadphoneParsing", "IslandStyle", "IslandAgenda"):
            imports = re.findall(r"^import (\S+)", SRC[name], re.M)
            bad = [i for i in imports if i.startswith(("android.", "androidx."))]
            self.assertEqual(bad, [], f"{name}.kt must stay pure Kotlin: {bad}")

    # 29. v0.6.0: new platform features use public APIs, behind the right SDK guards.
    def test_29_ios_style_features_are_guarded_and_public(self):
        # Corner radius: Android 12+, public Display API, with a fallback.
        corner = body_of(SERVICE, "private fun displayCornerDp")
        self.assertIn("SDK_INT >= 31", corner)
        self.assertIn("getRoundedCorner", corner)
        self.assertIn("customCornerDp()", corner)
        self.assertIn("IslandLayout.CARD_RADIUS", body_of(SERVICE, "private fun customCornerDp"))
        # Live Updates: Android 16 only; the chip text follows the content-privacy switch.
        self.assertIn("Build.VERSION.SDK_INT >= 36 && notification.flags and Notification.FLAG_PROMOTED_ONGOING", LISTENER)
        self.assertIn("reveal && Build.VERSION.SDK_INT >= 36", LISTENER)
        # Ringer / Focus use the documented broadcasts, and never cover a call or a notification.
        self.assertIn("AudioManager.RINGER_MODE_CHANGED_ACTION", SERVICE)
        self.assertIn("NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED", SERVICE)
        status = body_of(SERVICE, "private fun showStatusEvent")
        self.assertIn("CallState.INCOMING", status)
        self.assertIn("IslandKind.NOTIFICATION", status)
        # Charge estimate: public BatteryManager API, API 28+.
        self.assertIn("computeChargeTimeRemaining", SERVICE)
        self.assertIn("SDK_INT >= 28", SERVICE)
        # Sound Connect: only that package's notification is read, only a strict percentage is used.
        read = body_of(LISTENER, "private fun readSonyNotification")
        self.assertIn("SonyBatteryParser.percentIn", read)
        self.assertIn("SONY_COMPANION_PACKAGE", LISTENER)
        self.assertIn("com.sony.songpal.mdr", SRC["HeadphoneMonitor"])
        # iOS-style gestures: tap routes through a decision; long-press on the pill expands.
        self.assertIn("pill.onTapRest = { tapRest() }", SERVICE)
        self.assertIn("onLongPressRest?.invoke()", PILL)
        # The list/strip animations must not be part of the whole-card content dip.
        sig = body_of(PILL, "private fun structureSignature")
        for forbidden in ("historyState", "liveState", "headphoneState"):
            self.assertNotIn(forbidden, sig, forbidden + " would blank the card on every list change")

    # 30. v0.7.0: nothing branded or made-up is drawn on the island.
    def test_30_no_placeholder_or_brand_text_on_the_island(self):
        for needle in ("Open your phone to view it", "Unknown artist", "Play music to control it here",
                       "Notification access is off", "PREVIEW AN EXAMPLE", "New notification"):
            for name in ("IslandPillView", "IslandService", "IslandNotificationListener", "MainActivity"):
                self.assertNotIn(needle, SRC[name], f"{needle!r} must not appear in {name}")
        literals = re.findall(r'"[^"\n]*"', PILL)
        self.assertEqual([s for s in literals if "nothing" in s.lower()], [], "the view must not draw the brand")
        self.assertNotIn("IslandKind.DEMO", "\n".join(SRC.values()), "the demo notification is gone")
        # The preview opens the home card instead of inventing a notification.
        self.assertIn("setExpanded(true)", body_of(SERVICE, "private fun showDemo"))
        self.assertNotIn("IslandEvent(", body_of(SERVICE, "private fun showDemo"))
        # The idle card has no caption and the band skips it.
        self.assertIn('sectionText = ""', PILL)
        band = body_of(PILL, "private fun drawBand")
        self.assertIn("if (mode == Mode.READY) {", band)
        self.assertNotIn("sectionText", band[: band.index("return")], "the idle band draws no caption")
        for gone in ("hintPaint", "hintDisplay", "showHint", "computeHint"):
            self.assertNotIn(gone, PILL + SERVICE)

    # 31. v0.7.0: the two looks, the accent and the danger colour.
    def test_31_style_system(self):
        style = SRC["IslandStyle"]
        self.assertIn('CLEAN("clean")', style)
        self.assertIn('DOT("dot")', style)
        self.assertIn("?: DOT", style, "an unknown stored style must fall back to the Nothing dot look")
        self.assertNotIn("redPaint", PILL)
        self.assertIn("if (!isClean) canvas.drawPath(pillPath, gridPaint)", PILL)
        self.assertIn("if (!isClean) {", body_of(PILL, "override fun onDraw"), "the hairline edge is dot-look only")
        self.assertEqual(PILL.count("DotFont.draw("), 1, "all hero numerals go through heroText")
        # Danger and answer colours are fixed and never follow the accent.
        self.assertIn("IslandAppearance.DANGER", PILL)
        for needle in ("if (low) dangerPaint else whitePaint", '"DECLINE"' if False else "dangerPaint, WHITE"):
            self.assertIn(needle, PILL)
        self.assertIn("successPaint", PILL)
        apply_ = body_of(SERVICE, "private fun applyAppearanceTo")
        for needle in ("view.style", "view.accentColor", "view.tintFromArtwork", "view.widthFraction", "readableOnBlack"):
            self.assertIn(needle, apply_)
        self.assertIn("applyAppearanceTo(pill)", body_of(SERVICE, "private fun configurePill"))
        for key in ("KEY_STYLE", "KEY_ACCENT", "KEY_ART_TINT", "KEY_CARD_WIDTH"):
            self.assertIn(f"IslandConstants.{key}", body_of(SERVICE, "private val preferenceListener" if False else "val preferenceListener"))
        # Every stored setting has a clamp, so a bad value can never size the window absurdly.
        for fn in ("clampWidthPercent", "clampCornerDp", "clampCollapseSeconds", "clampAlertSeconds"):
            self.assertIn(fn, SERVICE)

    # 32. v0.7.0: new settings exist in the constants, the app and the service.
    def test_32_new_settings_are_wired_end_to_end(self):
        for key in ("KEY_STYLE", "KEY_ACCENT", "KEY_ART_TINT", "KEY_CARD_WIDTH", "KEY_CORNER_DP",
                    "KEY_COLLAPSE_SECONDS", "KEY_ALERT_SECONDS", "KEY_QUIET_APPS"):
            self.assertIn(f"const val {key} =", BUS)
            self.assertIn(f"IslandConstants.{key}", ACTIVITY, f"{key} has no control in the app")
            self.assertIn(f"IslandConstants.{key}", SERVICE + LISTENER, f"{key} is never read")
        self.assertIn("IslandPillView(this, PillRole.STAGE)", ACTIVITY, "the app embeds the real island")
        self.assertIn("onInterceptTouchEvent", ACTIVITY, "the preview must not react to touches")

    # 33. v0.7.0: quiet apps filter notification cards only, after calls/timers/music are handled.
    def test_33_quiet_apps(self):
        posted = body_of(LISTENER, "override fun onNotificationPosted")
        quiet = posted.index("KEY_QUIET_APPS")
        self.assertGreater(quiet, posted.index("CATEGORY_CALL"), "calls must never be silenced")
        self.assertGreater(quiet, posted.index("handleLive(sbn, notification, liveKind)"), "timers must never be silenced")
        self.assertGreater(quiet, posted.index("KEY_PREVIEWS_ENABLED"))
        self.assertLess(quiet, posted.index("IslandBus.publish("))
        self.assertLess(quiet, posted.index("resolveAppLabel(sbn)"), "no work for a silenced app")
        show = body_of(ACTIVITY, "private fun showQuietApps")
        self.assertIn("putStringSet(IslandConstants.KEY_QUIET_APPS, HashSet<String>(quiet))", show,
                      "SharedPreferences needs a fresh set each time")
        self.assertIn("filter { it.first != packageName }", show)
        # Private mode shows the app and nothing else: no stand-in body text.
        self.assertIn('body = ""', LISTENER)

    # 34. v0.7.0: flashlight quick action. No permission, no camera session, never left burning.
    def test_34_flashlight_is_permissionless_and_cleaned_up(self):
        perms = [e.get(ANDROID_NS + "name") for e in MANIFEST.iter("uses-permission")]
        self.assertNotIn("android.permission.CAMERA", perms)
        self.assertNotIn("android.permission.FLASHLIGHT", perms)
        self.assertIn("setTorchMode", SERVICE)
        self.assertNotIn("openCamera", SERVICE + PILL + ACTIVITY, "the torch must not open a camera session")
        self.assertIn("PillAction.TOGGLE_TORCH -> toggleTorch()", SERVICE)
        self.assertIn("releaseTorch()", body_of(SERVICE, "override fun onDestroy"))
        release = body_of(SERVICE, "private fun releaseTorch")
        self.assertIn("torchStartedHere", release)
        self.assertIn("unregisterTorchCallback", release)
        # Only a phone with a back-camera flash gets the button.
        self.assertIn("FLASH_INFO_AVAILABLE", SERVICE)
        self.assertIn("if (torchId != null) actions.add(QuickAction(QuickKind.TORCH, torchOn))",
                      body_of(SERVICE, "private fun buildQuickActions"))
        # Touch, TalkBack and the layout all know the quick-action buttons.
        for needle in ("Hit.QUICK -> dispatchQuick(hitQuick)", "in ID_QUICK0..ID_QUICK2 -> quickHits[id - ID_QUICK0]",
                       "ID_PLAY..ID_QUICK2", "in ID_QUICK0..ID_QUICK2 -> Hit.QUICK", "info.isCheckable = true",
                       "hitQuick != downQuick"):
            self.assertIn(needle, PILL)

    # 35. v0.7.0: every PillAction is handled by the service (the `when` has no else on purpose).
    def test_35_every_pill_action_is_handled(self):
        actions = re.search(r"enum class PillAction \{([^}]*)\}", PILL).group(1)
        handle = body_of(SERVICE, "private fun handleAction")
        for name in [a.strip() for a in actions.split(",") if a.strip()]:
            self.assertIn(f"PillAction.{name}", handle, f"PillAction.{name} is not handled")

    # 36. v0.7.0: optional permissions are declared, used, explained, and never asked at launch.
    def test_36_optional_permissions_are_declared_used_and_local(self):
        perms = permissions()
        everything = "\n".join(SRC.values())
        uses = {
            "android.permission.ANSWER_PHONE_CALLS": "acceptRingingCall",
            "android.permission.READ_CALENDAR": "CalendarContract",
            "android.permission.ACCESS_NOTIFICATION_POLICY": "setInterruptionFilter",
            "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS": "ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
        }
        for perm, api in uses.items():
            self.assertIn(perm, perms)
            self.assertIn(api, everything, f"{perm} is declared but nothing uses it")
        self.assertNotIn("android.permission.WRITE_CALENDAR", perms)
        self.assertNotIn("android.permission.INTERNET", perms)
        for needle in ("Manifest.permission.ANSWER_PHONE_CALLS, REQUEST_CALLS",
                       "Manifest.permission.READ_CALENDAR, REQUEST_CALENDAR",
                       "openPolicyAccessSettings()", "requestIgnoreBatteryOptimizations()", "startGrantChain()"):
            self.assertIn(needle, ACTIVITY)
        for lifecycle in ("override fun onCreate", "override fun onStart"):
            self.assertNotIn("requestPermissions", body_of(ACTIVITY, lifecycle), "permissions are never asked at launch")
        chain = body_of(ACTIVITY, "private fun grantNext")
        self.assertGreaterEqual(chain.count("grantTried.add("), 6, "every step of the chain is tried once")
        self.assertIn("if (grantChain) grantNext()", body_of(ACTIVITY, "override fun onResume"))

    # 37. v0.7.0: the calendar is read-only and in memory; calls fall back; toggles never go silent.
    def test_37_calendar_calls_and_toggles(self):
        reader = SRC["AgendaReader"] + SRC["IslandAgenda"]
        self.assertIn("CalendarContract.Instances.ALL_DAY", reader)
        for bad in ("insert(", "update(", "delete(", "putString", "SharedPreferences", "openFileOutput", "WRITE_CALENDAR"):
            self.assertNotIn(bad, reader)
        refresh = body_of(SERVICE, "private fun refreshAgenda")
        self.assertIn("Thread {", refresh)
        self.assertIn("agendaAlive", refresh)
        destroy = body_of(SERVICE, "override fun onDestroy")
        self.assertIn("agendaAlive = false", destroy)
        self.assertIn("removeCallbacks(agendaRunnable)", destroy)
        handle = body_of(SERVICE, "private fun handleAction")
        for needle in ("if (!answerCallDirect()) IslandLaunch.fire(this, call?.answer)",
                       "if (!endCallDirect()) IslandLaunch.fire(this, call?.decline)",
                       "if (!endCallDirect()) IslandLaunch.fire(this, call?.hangUp)"):
            self.assertIn(needle, handle)
        self.assertIn("KEY_DIRECT_CALLS", body_of(SERVICE, "private fun canControlCalls"))
        self.assertIn("SecurityException", body_of(SERVICE, "private fun answerCallDirect"))
        self.assertIn("isNotificationPolicyAccessGranted", body_of(SERVICE, "private fun toggleFocus"))
        self.assertNotIn("RINGER_MODE_SILENT", body_of(SERVICE, "private fun toggleRinger"))
        # Focus only exists once access is granted; the row is empty when switched off.
        build = body_of(SERVICE, "private fun buildQuickActions")
        self.assertIn("KEY_QUICK_ACTIONS", build)
        self.assertIn("isNotificationPolicyAccessGranted", build)
        # An empty event title shows the time alone: nothing is made up.
        self.assertIn("info.title.isNotEmpty()", body_of(PILL, "private fun drawAgendaRow"))


if __name__ == "__main__":
    suite = unittest.defaultTestLoader.loadTestsFromTestCase(NothingIslandAudit)
    result = unittest.TextTestRunner(verbosity=2).run(suite)
    sys.exit(0 if result.wasSuccessful() else 1)
