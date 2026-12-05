package com.nothingisland.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val prefs by lazy {
        getSharedPreferences(IslandConstants.PREFS_NAME, Context.MODE_PRIVATE)
    }

    private lateinit var statusText: TextView
    private lateinit var checklistText: TextView
    private lateinit var accessText: TextView
    private lateinit var contentPrivacyText: TextView
    private lateinit var offsetText: TextView
    private lateinit var offsetSeek: SeekBar
    private var pendingStart = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Survive rotation while the overlay-permission or notification dialog is open.
        pendingStart = savedInstanceState?.getBoolean(STATE_PENDING_START, false) ?: false

        window.statusBarColor = Color.rgb(242, 241, 236)
        window.navigationBarColor = Color.rgb(242, 241, 236)
        window.decorView.systemUiVisibility =
            android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        val scroll = ScrollView(this).apply {
            setBackgroundColor(PAPER)
            clipToPadding = false
            isFillViewport = true
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(30))
        }
        scroll.addView(content)
        scroll.setOnApplyWindowInsetsListener { view, insets ->
            val topInset: Int
            val bottomInset: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                topInset = bars.top
                bottomInset = bars.bottom
            } else {
                @Suppress("DEPRECATION")
                val top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                val bottom = insets.systemWindowInsetBottom
                topInset = top
                bottomInset = bottom
            }
            view.setPadding(dp(20), topInset + dp(12), dp(20), bottomInset + dp(20))
            insets
        }

        addBrandHeader(content)
        addStatusCard(content)
        addControlButtons(content)
        addCameraAlignment(content)
        addNotificationControls(content)
        addBehaviourControls(content)
        addHeadphonesAndMusic(content)
        addPrivacyCard(content)
        setContentView(scroll)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_PENDING_START, pendingStart)
    }

    private fun addBrandHeader(parent: LinearLayout) {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        brand.addView(TextView(this).apply {
            text = "NOTHING"
            textSize = 27f
            letterSpacing = 0.11f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(INK)
        })
        brand.addView(TextView(this).apply {
            text = "ISLAND  /  PERSONAL EDITION"
            textSize = 10f
            letterSpacing = 0.17f
            typeface = MONO_BOLD
            setTextColor(MUTED)
        })
        header.addView(brand)
        val version = TextView(this).apply {
            text = versionLabel()
            textSize = 9f
            letterSpacing = 0.08f
            typeface = MONO_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = roundedBackground(INK, dp(20).toFloat())
        }
        header.addView(version)
        parent.addView(header)

        parent.addView(TextView(this).apply {
            text = "A quieter kind of\nDynamic Island."
            textSize = 31f
            setLineSpacing(dp(1).toFloat(), 1f)
            letterSpacing = -0.025f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(INK)
        }, marginParams(top = 24, bottom = 8))
        parent.addView(TextView(this).apply {
            text = "Camera-centred. Music, calls and notifications. Private by default. Made for your Nothing phone."
            textSize = 14f
            setTextColor(SECONDARY)
            setLineSpacing(dp(3).toFloat(), 1f)
        }, marginParams(bottom = 20))
    }

    /** Read from the installed package so the label can never drift from build.gradle. */
    @Suppress("DEPRECATION")
    private fun versionLabel(): String {
        val name = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (ignored: Exception) {
            null
        }
        return "V${name ?: "?"}  ·  BETA"
    }

    private fun addStatusCard(parent: LinearLayout) {
        val card = darkPanel()
        val heading = TextView(this).apply {
            text = "01   /   ISLAND STATUS"
            textSize = 10f
            letterSpacing = 0.14f
            typeface = MONO_BOLD
            setTextColor(Color.rgb(155, 155, 149))
        }
        card.addView(heading)
        statusText = TextView(this).apply {
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
        }
        card.addView(statusText, marginParams(top = 11))
        checklistText = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.rgb(200, 200, 194))
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        card.addView(checklistText, marginParams(top = 10))
        val caption = TextView(this).apply {
            text = "The island is an overlay, not a system modification. It hugs your front camera and hides itself in landscape. If music or calls do not show up, the line above that is empty is the one to fix."
            textSize = 11f
            setTextColor(Color.rgb(160, 160, 154))
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        card.addView(caption, marginParams(top = 10))
        parent.addView(card, marginParams(bottom = 12))
    }

    private fun addControlButtons(parent: LinearLayout) {
        addActionButton(parent, "START ISLAND", primary = true) { beginStart() }
        addActionButton(parent, "STOP ISLAND", primary = false) { stopIsland() }
        addActionButton(parent, "PREVIEW AN EXAMPLE", primary = false) { showDemo() }
    }

    private fun addCameraAlignment(parent: LinearLayout) {
        addSectionTitle(parent, "02   /   CAMERA ALIGNMENT", top = 28)
        val card = lightPanel()
        card.addView(TextView(this).apply {
            text = "The idle pill is sized to your front camera so it does not cover the status bar. Tap AUTO-ALIGN to measure it again and centre the pill, then use the slider to fine-tune."
            textSize = 13f
            setTextColor(SECONDARY)
            setLineSpacing(dp(2).toFloat(), 1f)
        })
        offsetText = TextView(this).apply {
            textSize = 12f
            typeface = MONO_BOLD
            setTextColor(INK)
        }
        card.addView(offsetText, marginParams(top = 14))
        offsetSeek = SeekBar(this).apply {
            max = IslandConstants.MAX_TOP_OFFSET_DP
            progress = prefs.getInt(
                IslandConstants.KEY_TOP_OFFSET,
                IslandConstants.DEFAULT_TOP_OFFSET_DP
            ).coerceIn(0, IslandConstants.MAX_TOP_OFFSET_DP)
            progressTintList = ColorStateList.valueOf(RED)
            thumbTintList = ColorStateList.valueOf(RED)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    // The running service listens to this preference directly, so no Intent is
                    // sent per slider tick any more.
                    prefs.edit().putInt(IslandConstants.KEY_TOP_OFFSET, progress).apply()
                    updateOffsetLabel(progress)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        card.addView(offsetSeek, marginParams(top = 4, bottom = 4))
        updateOffsetLabel(offsetSeek.progress)
        addActionButton(card, "AUTO-ALIGN TO CAMERA", primary = true, top = 8) { autoAlign() }
        addActionButton(card, "RESET ALIGNMENT", primary = false, top = 8) { resetAlignment() }
        parent.addView(card, marginParams(top = 8))
    }

    private fun addNotificationControls(parent: LinearLayout) {
        addSectionTitle(parent, "03   /   MUSIC, CALLS & NOTIFICATIONS", top = 26)
        val card = lightPanel()
        card.addView(TextView(this).apply {
            text = "These features use Android's Notification Access, which stays off until you enable it. Each has its own switch. No phone, contacts or microphone permission is used."
            textSize = 13f
            setTextColor(SECONDARY)
            setLineSpacing(dp(2).toFloat(), 1f)
        })
        accessText = TextView(this).apply {
            textSize = 11f
            letterSpacing = 0.04f
            typeface = MONO_BOLD
            setTextColor(INK)
        }
        card.addView(accessText, marginParams(top = 13, bottom = 3))

        addToggle(
            card, "Now playing", IslandConstants.KEY_MEDIA_ENABLED, true, top = 14,
            hint = "Tap the island to open a music card with cover art, a seek bar and play, pause and skip. Tap the cover to open the player app. Track titles are read only while this is on."
        ) { checked ->
            if (checked && !hasNotificationAccess()) openNotificationAccessSettings()
            IslandNotificationListener.requestMediaSync()
            refreshStatus()
        }

        addToggle(
            card, "Calls", IslandConstants.KEY_CALLS_ENABLED, true, top = 14,
            hint = "Shows ringing and ongoing calls with Answer, Decline and Hang up buttons and a call timer. The caller's name stays hidden unless Show message text is on."
        ) { checked ->
            if (checked && !hasNotificationAccess()) openNotificationAccessSettings()
            IslandNotificationListener.requestMediaSync()
            refreshStatus()
        }

        addToggle(
            card, "Live activities", IslandConstants.KEY_LIVE_ACTIVITIES, true, top = 14,
            hint = "Shows a running timer or stopwatch, a download or upload with a progress bar, and navigation as a strip under the island's card, and as a live readout beside the camera in cover mode. Tap the strip to open the app. Titles are read only while Show message text is on; otherwise only the app name is shown."
        ) { checked ->
            if (checked && !hasNotificationAccess()) openNotificationAccessSettings()
            IslandNotificationListener.requestMediaSync()
            refreshStatus()
        }

        addToggle(
            card, "Notification pulse", IslandConstants.KEY_PREVIEWS_ENABLED, false, top = 14,
            hint = "A small card with the app name when a notification arrives. Tap it to open that notification."
        ) { checked ->
            if (checked) {
                if (!hasNotificationAccess()) openNotificationAccessSettings()
            } else {
                clearCurrentPreview()
            }
            refreshStatus()
        }

        addToggle(
            card, "Move notifications into the island", IslandConstants.KEY_REPLACE_SYSTEM, false, top = 14,
            hint = "Once the island has shown a notification it removes the system copy, so you do not get it twice. Needs Notification pulse and Show message text on. The island keeps the last five in a list (tap the island to see them, tap one to open it). Stopping the island or changing a privacy switch empties that list, and if it is already full of moved notifications the next one simply stays in the system shade. Alarms, calls, music, navigation, downloads and ongoing notifications are never touched. Android may still play the sound or flash its pop-up for a moment before the island takes over."
        ) { checked ->
            if (checked && !(prefs.getBoolean(IslandConstants.KEY_PREVIEWS_ENABLED, false) &&
                    prefs.getBoolean(IslandConstants.KEY_SHOW_NOTIFICATION_CONTENT, false))
            ) {
                Toast.makeText(
                    this,
                    "Also switch on Notification pulse and Show message text, otherwise nothing is moved.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        contentPrivacyText = addToggle(
            card, "Show message text", IslandConstants.KEY_SHOW_NOTIFICATION_CONTENT, false, top = 14,
            hint = ""
        ) {
            // Changing the visibility policy invalidates any preview created under the previous
            // policy, even if previews have since been switched off.
            clearCurrentPreview()
            // Re-read live activities so a title shown under the old policy does not linger.
            IslandNotificationListener.requestMediaSync()
            updateContentPrivacyLabel()
        }
        updateContentPrivacyLabel()

        addActionButton(card, "OPEN NOTIFICATION ACCESS", primary = false, top = 16) {
            openNotificationAccessSettings()
        }
        card.addView(TextView(this).apply {
            text = "On Android 13+ a sideloaded app may have this switch greyed out. Open App info, tap the ⋮ menu, choose “Allow restricted settings”, then try again."
            textSize = 11f
            setTextColor(MUTED)
            setLineSpacing(dp(2).toFloat(), 1f)
        }, marginParams(top = 8))
        addActionButton(card, "OPEN APP INFO", primary = false, top = 8) {
            try {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                )
            } catch (ignored: Exception) {
                Toast.makeText(this, "Open Android Settings → Apps → Nothing Island.", Toast.LENGTH_LONG).show()
            }
        }
        parent.addView(card, marginParams(top = 8))
    }

    private fun addBehaviourControls(parent: LinearLayout) {
        addSectionTitle(parent, "04   /   BEHAVIOUR", top = 26)
        val card = lightPanel()
        addToggle(
            card, "Cover the status bar", IslandConstants.KEY_COVER_MODE, true, top = 0,
            hint = "Android draws the status bar above normal overlays, so by default the island cannot hide the status icons and only the small grip under the camera is tappable. This optional mode draws the island above the status bar: it covers the icons, the whole island is tappable and it should also show on the lock screen and over the pulled-down shade. It needs Nothing Island to be switched on in Settings → Accessibility. It uses no accessibility events and cannot read your screen or any app. If the setting is greyed out, open App info → ⋮ → Allow restricted settings first.",
            onChanged = { checked ->
                if (checked && IslandAccessibilityService.instance == null) openAccessibilitySettings()
            }
        )
        addActionButton(card, "OPEN ACCESSIBILITY SETTINGS", primary = false, top = 10) {
            openAccessibilitySettings()
        }
        addToggle(
            card, "Live wings", IslandConstants.KEY_LIVE_WINGS, true, top = 16,
            hint = "Cover mode only: small side bulges beside the camera show music, a call timer or charging. Without cover mode the three grip dots under the camera ripple instead."
        )
        addToggle(
            card, "Low battery alert", IslandConstants.KEY_LOW_BATTERY_ALERT, true, top = 16,
            hint = "Expands briefly at 20%, 10% and 5% when not charging."
        )
        addToggle(
            card, "Start when phone boots", IslandConstants.KEY_START_ON_BOOT, false, top = 16,
            hint = "Restarts the island after a reboot. Needs the overlay permission to still be granted."
        )
        card.addView(TextView(this).apply {
            text = "Gestures: tap to open or close the card. Pull down on the island and the card follows your finger; let go and it springs open or back. Drag the open card upward to close it. Long-press to dismiss a preview. In the music card, drag the bar to seek."
            textSize = 11f
            setTextColor(MUTED)
            setLineSpacing(dp(2).toFloat(), 1f)
        }, marginParams(top = 16))
        parent.addView(card, marginParams(top = 8))
    }

    // ---------------------------------------------------------------------------------------
    // Headphones and music extras
    // ---------------------------------------------------------------------------------------

    private lateinit var capabilityText: TextView
    private lateinit var headphoneStatusText: TextView
    private val refreshHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val capabilityRefresh = object : Runnable {
        override fun run() {
            refreshCapabilities()
            refreshHandler.postDelayed(this, 1500L)
        }
    }

    private fun addHeadphonesAndMusic(parent: LinearLayout) {
        addSectionTitle(parent, "05   /   HEADPHONES  &  MUSIC", top = 26)
        val card = lightPanel()
        addToggle(
            card, "Headphones", IslandConstants.KEY_HEADPHONES_ENABLED, true, top = 0,
            hint = "Greets Bluetooth headphones when they connect (for example a Sony WH-CH720N) and adds a strip with a volume bar to the music card. The connection is detected with Android's audio-device API, which needs no permission. Battery is shown only if the headset itself reports it over the standard Hands-Free Profile, which needs the Bluetooth permission below. Android has no public call to read a headset's battery, so if your headset does not send one, no figure is shown.",
            onChanged = { checked ->
                if (checked) requestBluetoothPermissionIfNeeded()
                refreshCapabilities()
            }
        )
        headphoneStatusText = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(SECONDARY)
        }
        card.addView(headphoneStatusText, marginParams(top = 10))
        addActionButton(card, "ALLOW BLUETOOTH ACCESS (FOR BATTERY)", primary = false, top = 10) {
            requestBluetoothPermissionIfNeeded(force = true)
        }
        addToggle(
            card, "Loop, shuffle and like buttons", IslandConstants.KEY_MEDIA_EXTRAS, true, top = 18,
            hint = "Android has no public \"set repeat\" call for media controllers. A player can only offer these buttons as custom actions in its own media session, so the island shows one only when your player advertises it, and pressing it sends exactly that action back. The panel below lists what your player offers right now."
        )
        addToggle(
            card, "Tap opens the app", IslandConstants.KEY_TAP_OPENS_APP, true, top = 16,
            hint = "Like iOS: tapping the collapsed island opens whatever is live (the call, a timer's app, your player). With nothing live it expands. Turn off to always expand on tap. Long-press, or pull the island down, always expands it."
        )
        addToggle(
            card, "Ringer and Do Not Disturb", IslandConstants.KEY_STATUS_EVENTS, true, top = 16,
            hint = "A short indicator when the ringer switches between ring, vibrate and silent, and when Do Not Disturb turns on or off."
        )
        addToggle(
            card, "Match phone corners", IslandConstants.KEY_MATCH_CORNERS, true, top = 16,
            hint = "The open card uses your screen's own corner radius, so its corners run parallel to the display's. Needs Android 12 or newer; otherwise a standard radius is used."
        )
        addToggle(
            card, "Haptic feedback", IslandConstants.KEY_HAPTICS, true, top = 16,
            hint = "A light tick on taps and drags. Honours the system touch-feedback setting."
        )

        card.addView(TextView(this).apply {
            text = "PLAYER CAPABILITIES  /  LIVE"
            textSize = 10f
            typeface = MONO_BOLD
            letterSpacing = 0.12f
            setTextColor(RED)
        }, marginParams(top = 22))
        capabilityText = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(INK)
            setLineSpacing(dp(2).toFloat(), 1f)
            setTextIsSelectable(true)
        }
        card.addView(capabilityText, marginParams(top = 8))
        parent.addView(card, marginParams(top = 8))
        refreshCapabilities()
    }

    private fun requestBluetoothPermissionIfNeeded(force: Boolean = false) {
        if (HeadphoneMonitor.hasBluetoothPermission(this)) {
            if (force) Toast.makeText(this, "Bluetooth access is already allowed.", Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT >= 31) {
            requestPermissions(arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT), REQUEST_BLUETOOTH)
        }
    }

    private fun refreshCapabilities() {
        if (!::capabilityText.isInitialized) return
        val running = IslandBus.isOverlayActive
        val permitted = HeadphoneMonitor.hasBluetoothPermission(this)
        val hp = IslandBus.latestHeadphones
        val sony = packageManager.getLaunchIntentForPackage(HeadphoneMonitor.SONY_COMPANION_PACKAGE) != null
        headphoneStatusText.text = listOf(
            mark(permitted) + "  Bluetooth permission  (battery reports)",
            mark(hp != null) + "  " + (hp?.name ?: "No headphones connected"),
            if (hp != null) mark(hp.batteryPercent >= 0) + "  Battery  " +
                (if (hp.batteryPercent >= 0) hp.batteryPercent.toString() + "%  (from " + hp.batterySource.ifBlank { "headset" } + ")"
                else "not reported by the headset or Sound Connect")
            else "",
            if (IslandBus.sonyNotificationText.isNotEmpty())
                "·  Sound Connect says: " + IslandBus.sonyNotificationText
            else "",
            mark(sony) + "  Sony Sound Connect app  " + (if (sony) "installed" else "not found")
        ).filter { it.isNotEmpty() }.joinToString("\n")

        val media = IslandBus.latestMedia
        capabilityText.text = when {
            !running -> "Start the island, then play something."
            media == null -> "No player is being tracked.\nPlay music in your player app, and make sure notification access is on."
            else -> buildString {
                append("Player   ").append(media.packageName.ifBlank { "unknown" }).append('\n')
                append("State    ").append(if (media.playing) "playing" else "paused").append('\n')
                append("Seek     ").append(if (media.canSeek) "supported" else "not offered").append('\n')
                append("Buttons  ")
                append(if (media.slots.isEmpty()) "none matched" else media.slots.joinToString(", ") { it.slot.name.lowercase() })
                append("\n\nCustom actions this player advertises:\n")
                if (media.advertisedActions.isEmpty()) {
                    append("  (none)\n\nThis player offers no loop, shuffle or like action to other apps, so the island has nothing real to press. It does not invent one.")
                } else {
                    media.advertisedActions.forEach { append("  ").append(it).append('\n') }
                    if (media.slots.none { it.slot == MediaSlot.REPEAT }) {
                        append("\nNone of these is a repeat action.")
                    }
                }
            }
        }
    }

    private fun addPrivacyCard(parent: LinearLayout) {
        addSectionTitle(parent, "05   /   BUILT TO STAY LOCAL", top = 26)
        val card = darkPanel()
        val items = listOf(
            "NO INTERNET PERMISSION" to "The app cannot send data to a server.",
            "NO SCREEN READING" to "The optional cover-mode accessibility service has no events and cannot read content.",
            "NO ANALYTICS OR TRACKERS" to "No analytics SDKs or advertising IDs.",
            "NOTHING SAVED TO DISK" to "Recent notifications, track titles and call details live in memory only and vanish when the island stops."
        )
        items.forEachIndexed { index, item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            row.addView(TextView(this).apply {
                text = "●  ${item.first}"
                textSize = 10f
                letterSpacing = 0.05f
                typeface = MONO_BOLD
                setTextColor(if (index == 0) Color.rgb(242, 242, 238) else Color.rgb(215, 215, 209))
            })
            row.addView(TextView(this).apply {
                text = item.second
                textSize = 11f
                setTextColor(Color.rgb(150, 150, 144))
            }, marginParams(top = 3))
            card.addView(row, marginParams(bottom = if (index == items.lastIndex) 0 else 12))
        }
        parent.addView(card, marginParams(top = 8))
        parent.addView(TextView(this).apply {
            text = "Unofficial community project. Not affiliated with Nothing Technology Limited."
            textSize = 10f
            setTextColor(MUTED)
            gravity = Gravity.CENTER
        }, marginParams(top = 20))
    }

    override fun onStart() {
        super.onStart()
        // The service lives in this process, so it can tell us the moment it starts or stops.
        IslandBus.statusObserver = { refreshStatus() }
        refreshHandler.post(capabilityRefresh)
    }

    override fun onStop() {
        IslandBus.statusObserver = null
        refreshHandler.removeCallbacks(capabilityRefresh)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        if (pendingStart && Settings.canDrawOverlays(this)) {
            pendingStart = false
            continueStart()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        // This screen is a full-screen window, so it can measure the camera reliably. The overlay
        // window cannot, so the numbers are stored for the service to use.
        if (storeCutout() && !prefs.getBoolean(IslandConstants.KEY_ALIGNED_V4, false)) {
            // First launch of this version: the idle pill has a new size, so centre it once.
            prefs.edit().putBoolean(IslandConstants.KEY_ALIGNED_V4, true).apply()
            val offset = storedAutoOffset()
            if (offset != null && ::offsetSeek.isInitialized) offsetSeek.progress = offset
        }
    }

    @Deprecated("Deprecated in Android 13, retained for compatibility with the simple Activity flow.")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_BLUETOOTH) {
            // Tell the running service so it starts listening for battery reports straight away.
            prefs.edit().putLong(IslandConstants.KEY_HEADPHONES_PERMISSION_TICK, System.currentTimeMillis()).apply()
            refreshCapabilities()
            return
        }
        if (requestCode == REQUEST_POST_NOTIFICATIONS && pendingStart) {
            // The overlay can still run if notification permission is denied; the in-app Stop button remains available.
            pendingStart = false
            launchService(IslandService.ACTION_START)
        }
    }

    private fun beginStart() {
        if (!Settings.canDrawOverlays(this)) {
            pendingStart = true
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            Toast.makeText(this, "Allow Display over other apps, then return here.", Toast.LENGTH_LONG).show()
            return
        }
        continueStart()
    }

    private fun continueStart() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingStart = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_POST_NOTIFICATIONS)
            return
        }
        launchService(IslandService.ACTION_START)
    }

    private fun launchService(action: String) {
        val intent = Intent(this, IslandService::class.java).setAction(action)
        try {
            startForegroundService(intent)
        } catch (ignored: Exception) {
            Toast.makeText(this, "Android could not start the island. Check overlay permission and try again.", Toast.LENGTH_LONG).show()
        }
        refreshStatus()
    }

    private fun stopIsland() {
        // Cancel a deferred start from the overlay-permission screen as well.
        pendingStart = false
        stopService(Intent(this, IslandService::class.java))
        IslandBus.clear()
        refreshStatus()
        Toast.makeText(this, "Island stopped.", Toast.LENGTH_SHORT).show()
    }

    private fun showDemo() {
        if (!Settings.canDrawOverlays(this)) {
            beginStart()
            return
        }
        launchService(IslandService.ACTION_DEMO)
    }

    private fun clearCurrentPreview() {
        // Clears the in-process cache and tells a running service to drop what it shows.
        // The bus works even when the service is stopped, and never restarts it.
        IslandBus.clear()
    }

    private fun openNotificationAccessSettings() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (ignored: Exception) {
            Toast.makeText(this, "Open Android Settings and find Notification access.", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Measures the camera cut-out and stores it for the island service. Returns false when Android
     * reports no top cut-out, or the phone is not in portrait.
     */
    private fun storeCutout(): Boolean {
        if (Build.VERSION.SDK_INT < 28) return false
        if (resources.configuration.orientation != Configuration.ORIENTATION_PORTRAIT) return false
        val cutout = IslandGeometry.measure(window.decorView.rootWindowInsets, resources.displayMetrics)
            ?: return false
        prefs.edit()
            .putFloat(IslandConstants.KEY_CUTOUT_WIDTH_DP, cutout.width)
            .putFloat(IslandConstants.KEY_CUTOUT_HEIGHT_DP, cutout.height)
            .putFloat(IslandConstants.KEY_CUTOUT_CENTER_Y_DP, cutout.centerY)
            .apply()
        return true
    }

    /** The top offset that centres the idle pill on the stored camera position, or null if unmeasured. */
    private fun storedAutoOffset(): Int? {
        if (!prefs.contains(IslandConstants.KEY_CUTOUT_CENTER_Y_DP)) return null
        val centerY = prefs.getFloat(IslandConstants.KEY_CUTOUT_CENTER_Y_DP, 0f)
        val height = prefs.getFloat(IslandConstants.KEY_CUTOUT_HEIGHT_DP, IslandConstants.DEFAULT_CUTOUT_HEIGHT_DP)
        return IslandGeometry.topOffsetDp(centerY, IslandGeometry.pillHeightDp(height))
    }

    private fun autoAlign() {
        storeCutout()
        val offset = storedAutoOffset()
        if (offset == null) {
            Toast.makeText(
                this,
                "Android did not report a camera cut-out here. Use portrait orientation, or the slider.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        offsetSeek.progress = offset
        Toast.makeText(this, "Aligned to the camera ($offset dp). Fine-tune if needed.", Toast.LENGTH_SHORT).show()
    }

    private fun resetAlignment() {
        offsetSeek.progress = storedAutoOffset() ?: IslandConstants.DEFAULT_TOP_OFFSET_DP
    }

    private fun refreshStatus() {
        if (!::statusText.isInitialized) return
        val canOverlay = Settings.canDrawOverlays(this)
        val running = IslandBus.isOverlayActive
        val access = hasNotificationAccess()
        statusText.text = when {
            !canOverlay -> "○   WAITING  /  OVERLAY ACCESS NEEDED"
            running -> "●   RUNNING  /  TOP-CENTRE ACTIVE"
            else -> "○   READY  /  START WHEN YOU LIKE"
        }
        if (::checklistText.isInitialized) {
            checklistText.text = listOf(
                mark(canOverlay) + "  Display over other apps",
                mark(running) + "  Island running",
                mark(access) + "  Notification access  (music, calls, notifications)",
                mark(IslandAccessibilityService.instance != null) + "  Cover mode  (optional: Settings → Accessibility)"
            ).joinToString("\n")
        }
        if (::accessText.isInitialized) {
            accessText.text = if (access) {
                "●  NOTIFICATION ACCESS GRANTED"
            } else {
                "○  NOTIFICATION ACCESS NOT GRANTED"
            }
        }
        if (::contentPrivacyText.isInitialized) updateContentPrivacyLabel()
    }

    private fun mark(ok: Boolean): String = if (ok) "●" else "○"

    private fun updateContentPrivacyLabel() {
        if (!::contentPrivacyText.isInitialized) return
        contentPrivacyText.text = if (
            prefs.getBoolean(IslandConstants.KEY_SHOW_NOTIFICATION_CONTENT, false)
        ) {
            "Message titles, text and caller names may appear in the island. Only enable this if you are comfortable showing them on screen."
        } else {
            "OFF by default. App names appear, but message titles, bodies and caller names stay hidden. This is the recommended privacy setting."
        }
    }

    private fun hasNotificationAccess(): Boolean = IslandLaunch.hasNotificationAccess(this)

    private fun openAccessibilitySettings() {
        Toast.makeText(
            this,
            "Find Nothing Island in the list and switch it on.",
            Toast.LENGTH_LONG
        ).show()
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (ignored: Exception) {
            Toast.makeText(this, "Open Android Settings → Accessibility.", Toast.LENGTH_LONG).show()
        }
    }

    private fun updateOffsetLabel(progress: Int) {
        if (::offsetText.isInitialized) offsetText.text = "TOP OFFSET     ${progress} dp"
    }

    private fun addSectionTitle(parent: LinearLayout, text: String, top: Int) {
        parent.addView(TextView(this).apply {
            this.text = text
            textSize = 10f
            letterSpacing = 0.15f
            typeface = MONO_BOLD
            setTextColor(MUTED)
        }, marginParams(top = top))
    }

    /** Adds a labelled switch plus a muted hint line under it. Returns the hint view. */
    private fun addToggle(
        parent: LinearLayout,
        label: String,
        key: String,
        defaultValue: Boolean,
        top: Int,
        hint: String,
        onChanged: (Boolean) -> Unit = {}
    ): TextView {
        val toggle = Switch(this).apply {
            text = label
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(INK)
            isChecked = prefs.getBoolean(key, defaultValue)
            thumbTintList = ColorStateList.valueOf(RED)
            trackTintList = ColorStateList.valueOf(Color.rgb(210, 207, 199))
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(key, checked).apply()
                onChanged(checked)
            }
        }
        parent.addView(toggle, marginParams(top = top))
        val hintView = TextView(this).apply {
            text = hint
            textSize = 11f
            setTextColor(MUTED)
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        parent.addView(hintView, marginParams(top = 4))
        return hintView
    }

    private fun addActionButton(
        parent: LinearLayout,
        label: String,
        primary: Boolean,
        top: Int = 8,
        action: () -> Unit
    ) {
        val backgroundColor = if (primary) INK else Color.rgb(231, 230, 224)
        val foregroundColor = if (primary) Color.WHITE else INK
        val button = TextView(this).apply {
            text = label
            textSize = 11f
            letterSpacing = 0.07f
            gravity = Gravity.CENTER
            typeface = MONO_BOLD
            setTextColor(foregroundColor)
            setPadding(dp(15), dp(13), dp(15), dp(13))
            background = roundedBackground(backgroundColor, dp(14).toFloat())
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
        parent.addView(button, marginParams(top = top))
    }

    private fun darkPanel(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(17), dp(16), dp(17), dp(16))
        background = roundedBackground(INK, dp(18).toFloat())
    }

    private fun lightPanel(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(15), dp(16), dp(15))
        background = roundedBackground(Color.WHITE, dp(18).toFloat())
    }

    private fun roundedBackground(color: Int, radius: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
        }

    private fun marginParams(top: Int = 0, bottom: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(top)
            bottomMargin = dp(bottom)
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQUEST_POST_NOTIFICATIONS = 4201
        private const val REQUEST_BLUETOOTH = 4202
        private const val STATE_PENDING_START = "pending_start"
        private val PAPER = Color.rgb(242, 241, 236)
        private val INK = Color.rgb(12, 12, 12)
        private val SECONDARY = Color.rgb(83, 83, 78)
        private val MUTED = Color.rgb(117, 117, 110)
        private val RED = Color.rgb(215, 25, 33)
        private val MONO_BOLD: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
}
