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
        self.assertIn("EVENT_DURATION_MS = 4_500L", SERVICE)
        self.assertIn("IDLE_COLLAPSE_DELAY_MS", SERVICE)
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
        for name in ("IslandSpring", "IslandOutline", "SonyBatteryParser", "IslandLayout", "StageChoreographer", "MediaActionMatcher", "HeadphoneParsing"):
            imports = re.findall(r"^import (\S+)", SRC[name], re.M)
            bad = [i for i in imports if i.startswith(("android.", "androidx."))]
            self.assertEqual(bad, [], f"{name}.kt must stay pure Kotlin: {bad}")

    # 29. v0.6.0: new platform features use public APIs, behind the right SDK guards.
    def test_29_ios_style_features_are_guarded_and_public(self):
        # Corner radius: Android 12+, public Display API, with a fallback.
        corner = body_of(SERVICE, "private fun displayCornerDp")
        self.assertIn("SDK_INT >= 31", corner)
        self.assertIn("getRoundedCorner", corner)
        self.assertIn("IslandLayout.CARD_RADIUS", corner)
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


if __name__ == "__main__":
    suite = unittest.defaultTestLoader.loadTestsFromTestCase(NothingIslandAudit)
    result = unittest.TextTestRunner(verbosity=2).run(suite)
    sys.exit(0 if result.wasSuccessful() else 1)
