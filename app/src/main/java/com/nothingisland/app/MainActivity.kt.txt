package com.nothingisland.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.RoundedCorner
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** A word in the island's own dot-matrix font: the settings screen's version of the island's clock. */
internal class DotTextView(context: Context) : View(context) {
    var text: String = ""
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
            invalidate()
        }

    var dotColor: Int = Color.WHITE
        set(value) {
            field = value
            paint.color = value
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val pitch = 5.6f * context.resources.displayMetrics.density

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            (DotFont.width(text, pitch) + pitch).toInt(),
            (DotFont.height(pitch) + pitch / 2f).toInt()
        )
    }

    override fun onDraw(canvas: Canvas) {
        DotFont.draw(canvas, text, 0f, height / 2f, pitch, pitch * 0.38f, paint, DotFont.ALIGN_LEFT)
    }
}

/**
 * The settings screen. Its top half is the real island view, drawn by the same code that runs in
 * the overlay, so every change to style, accent, width or corners shows up there as you make it.
 */
class MainActivity : Activity() {
    private val prefs by lazy {
        getSharedPreferences(IslandConstants.PREFS_NAME, Context.MODE_PRIVATE)
    }

    private lateinit var statusText: TextView
    private lateinit var statusDots: DotTextView
    private lateinit var primaryButton: TextView
    private lateinit var overlayPill: TextView
    private lateinit var coverPill: TextView
    private lateinit var accessPill: TextView
    private lateinit var callsPill: TextView
    private lateinit var calendarPill: TextView
    private lateinit var dndPill: TextView
    private lateinit var bluetoothPill: TextView
    private lateinit var batteryPill: TextView
    private var grantChain = false
    private val grantTried = HashSet<Int>()
    private lateinit var contentPrivacyText: TextView
    private lateinit var offsetText: TextView
    private lateinit var offsetSeek: SeekBar
    private lateinit var quietSummary: TextView
    private lateinit var preview: IslandPillView
    private val styleButtons = ArrayList<Pair<IslandStyle, TextView>>()
    private val swatches = ArrayList<TextView>()
    private val sceneButtons = ArrayList<TextView>()
    private var scene = SCENE_HOME
    private var pendingStart = false
    private var sampleArt: Bitmap? = null

    /** True when this launch went to the first-run guide instead, so nothing below is set up. */
    private var redirected = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The very first launch opens the setup guide. Finishing or skipping it brings you back here.
        if (!getSharedPreferences(IslandConstants.PREFS_NAME, MODE_PRIVATE)
                .getBoolean(IslandConstants.KEY_ONBOARDED, false)
        ) {
            redirected = true
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }
        // Survive rotation while the overlay-permission or notification dialog is open.
        pendingStart = savedInstanceState?.getBoolean(STATE_PENDING_START, false) ?: false
        scene = savedInstanceState?.getInt(STATE_SCENE, SCENE_HOME) ?: SCENE_HOME

        useDarkSystemBars()

        val scroll = ScrollView(this).apply {
            setBackgroundColor(BG)
            clipToPadding = false
            isFillViewport = true
        }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(column)
        val band = buildPreviewBand()
        column.addView(band, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(30))
        }
        column.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        scroll.setOnApplyWindowInsetsListener { _, insets ->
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
            // The preview reaches to the very top of the screen, like the island does.
            band.setPadding(0, topInset, 0, 0)
            content.setPadding(dp(20), dp(20), dp(20), bottomInset + dp(24))
            insets
        }

        addHeader(content)
        addScenes(content)
        addSetup(content)
        addAppearance(content)
        addBehaviour(content)
        addNotificationControls(content)
        addHeadphonesAndMusic(content)
        addCameraAlignment(content)
        addPrivacyCard(content)
        setContentView(scroll)
        applyPreviewGeometry()
        refreshPreview()
        // Opens with a spring, the way the real island does.
        preview.post { preview.animateTo(true) }
    }

    @Suppress("DEPRECATION")
    private fun useDarkSystemBars() {
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        window.decorView.systemUiVisibility = 0
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (redirected) return
        outState.putBoolean(STATE_PENDING_START, pendingStart)
        outState.putInt(STATE_SCENE, scene)
    }

    // ---------------------------------------------------------------------------------------
    // Preview
    // ---------------------------------------------------------------------------------------

    private fun buildPreviewBand(): FrameLayout {
        val band = FrameLayout(this)
        val r = dp(28).toFloat()
        band.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.rgb(78, 78, 80), Color.rgb(26, 26, 28))
        ).apply { cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r) }

        // Touches on the preview belong to the page: it scrolls, and the card never reacts.
        val stage = object : FrameLayout(this@MainActivity) {
            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = true
        }
        preview = IslandPillView(this, PillRole.STAGE)
        preview.setCoverMode(true)
        preview.setStatusBarHeight(0f)
        preview.hapticsEnabled = false
        preview.reduceMotion = IslandMotionPrefs.reduceMotion(this)
        preview.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val previewParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(PREVIEW_HEIGHT_DP))
        previewParams.topMargin = dp(8)
        stage.addView(preview, previewParams)
        band.addView(stage, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(PREVIEW_HEIGHT_DP + 8 + 14)))
        return band
    }

    private fun applyPreviewGeometry() {
        if (!::preview.isInitialized) return
        preview.setGeometry(
            IslandGeometry.pillWidthDp(
                prefs.getFloat(IslandConstants.KEY_CUTOUT_WIDTH_DP, IslandConstants.DEFAULT_CUTOUT_WIDTH_DP),
                true
            ),
            IslandGeometry.pillHeightDp(
                prefs.getFloat(IslandConstants.KEY_CUTOUT_HEIGHT_DP, IslandConstants.DEFAULT_CUTOUT_HEIGHT_DP)
            )
        )
    }

    /** The corner radius the island will really use: the phone's own when matched, else the chosen one. */
    private fun previewCornerDp(): Float {
        val custom = IslandAppearance.clampCornerDp(
            prefs.getInt(IslandConstants.KEY_CORNER_DP, IslandAppearance.CORNER_DEFAULT_DP)
        ).toFloat()
        if (!prefs.getBoolean(IslandConstants.KEY_MATCH_CORNERS, true)) return custom
        if (Build.VERSION.SDK_INT >= 31) {
            val px = window.decorView.rootWindowInsets
                ?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0
            if (px > 0) return px / resources.displayMetrics.density
        }
        return custom
    }

    /** Pushes the stored look to the preview; its setters redraw it. */
    private fun applyPreviewAppearance() {
        if (!::preview.isInitialized) return
        val accent = prefs.getInt(IslandConstants.KEY_ACCENT, IslandAppearance.DEFAULT_ACCENT)
        preview.style = IslandStyle.fromId(prefs.getString(IslandConstants.KEY_STYLE, null))
        preview.accentColor = if (IslandAppearance.readableOnBlack(accent)) accent else IslandAppearance.DEFAULT_ACCENT
        preview.tintFromArtwork = prefs.getBoolean(IslandConstants.KEY_ART_TINT, true)
        preview.widthFraction = IslandAppearance.clampWidthPercent(
            prefs.getInt(IslandConstants.KEY_CARD_WIDTH, IslandAppearance.WIDTH_DEFAULT_PERCENT)
        ) / 100f
        preview.cardCornerDp = previewCornerDp()
    }

    private fun refreshPreview() {
        applyPreviewAppearance()
        showScene(scene)
    }

    private fun coverArt(): Bitmap {
        val existing = sampleArt
        if (existing != null) return existing
        val size = 96
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(
            0f, 0f, size.toFloat(), size.toFloat(),
            Color.rgb(58, 123, 213), Color.rgb(47, 209, 168), Shader.TileMode.CLAMP
        )
        Canvas(bitmap).drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
        sampleArt = bitmap
        return bitmap
    }

    private fun showScene(index: Int) {
        if (!::preview.isInitialized) return
        scene = index
        when (index) {
            SCENE_MUSIC -> preview.setIslandState(
                event = null,
                media = MediaInfo(
                    title = "Sample track",
                    artist = "Sample artist",
                    playing = true,
                    positionMs = 74_000L,
                    durationMs = 215_000L,
                    updatedAtMs = SystemClock.elapsedRealtime(),
                    speed = 1f,
                    appName = "Music",
                    art = coverArt(),
                    accent = Color.rgb(47, 209, 168),
                    canSeek = true
                ),
                call = null, batteryPercent = 82, charging = false
            )
            SCENE_CALL -> {
                val open = PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
                )
                preview.setIslandState(
                    event = null, media = null,
                    call = CallInfo(
                        key = "preview", state = CallState.INCOMING, name = "", appName = "Phone",
                        startedAtMs = System.currentTimeMillis(),
                        answer = open, decline = open, hangUp = null, open = null
                    ),
                    batteryPercent = 82, charging = false
                )
            }
            SCENE_CHARGING -> preview.setIslandState(
                event = null, media = null, call = null, batteryPercent = 64, charging = true,
                chargeRemainingMs = 41 * 60_000L
            )
            SCENE_ALERT -> preview.setIslandState(
                event = IslandEvent(IslandKind.NOTIFICATION, "Messages", "Alex", "Lunch at one?"),
                media = null, call = null, batteryPercent = 82, charging = false
            )
            else -> preview.setIslandState(event = null, media = null, call = null, batteryPercent = 82, charging = false)
        }
        refreshSceneButtons()
    }

    private fun refreshSceneButtons() {
        sceneButtons.forEachIndexed { index, button ->
            val selected = index == scene
            button.setTextColor(if (selected) Color.BLACK else SECONDARY)
            button.background = if (selected) roundedBackground(Color.WHITE, dp(16).toFloat())
            else outlinedBackground(Color.TRANSPARENT, LINE, dp(16).toFloat())
        }
    }

    // ---------------------------------------------------------------------------------------
    // Header, scenes, setup
    // ---------------------------------------------------------------------------------------

    private fun addHeader(parent: LinearLayout) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        statusDots = DotTextView(this)
        titles.addView(statusDots, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        statusText = TextView(this).apply {
            textSize = 11f
            typeface = MONO
            letterSpacing = 0.14f
            setTextColor(SECONDARY)
        }
        titles.addView(statusText, marginParams(top = 10))
        row.addView(titles)
        val version = TextView(this).apply {
            text = versionLabel()
            textSize = 11f
            typeface = MONO
            setTextColor(SECONDARY)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = outlinedBackground(Color.TRANSPARENT, LINE, dp(14).toFloat())
        }
        row.addView(version)
        parent.addView(row)

        primaryButton = TextView(this).apply {
            textSize = 13f
            typeface = MONO_BOLD
            letterSpacing = 0.14f
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(16), dp(16), dp(16))
            isClickable = true
            isFocusable = true
            setOnClickListener { if (IslandBus.isOverlayActive) stopIsland() else beginStart() }
        }
        parent.addView(primaryButton, marginParams(top = 18))
        addActionButton(parent, "Show on island", primary = false, top = 8) { showDemo() }
    }

    /** Read from the installed package so the label can never drift from build.gradle. */
    @Suppress("DEPRECATION")
    private fun versionLabel(): String {
        val name = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (ignored: Exception) {
            null
        }
        return "V${name ?: "?"}"
    }

    private fun addScenes(parent: LinearLayout) {
        addSectionTitle(parent, "Preview", top = 26)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val names = listOf("Home", "Music", "Call", "Charging", "Alert")
        names.forEachIndexed { index, name ->
            val chip = TextView(this).apply {
                text = name.uppercase()
                textSize = 10f
                typeface = MONO_BOLD
                letterSpacing = 0.08f
                gravity = Gravity.CENTER
                setPadding(dp(2), dp(10), dp(2), dp(10))
                isClickable = true
                isFocusable = true
                setOnClickListener { showScene(index) }
            }
            sceneButtons.add(chip)
            val params = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            if (index > 0) params.leftMargin = dp(6)
            row.addView(chip, params)
        }
        parent.addView(row, marginParams(top = 8))
        refreshSceneButtons()
    }

    private fun addSetup(parent: LinearLayout) {
        addSectionTitle(parent, "Setup", top = 26)
        val card = panel()
        overlayPill = addSetupRow(
            card, "Display over other apps", "Lets the island draw above your apps.", top = 0
        ) { beginStart() }
        coverPill = addSetupRow(
            card, "Cover the status bar",
            "Turn on Accessibility for this app. The island then sits over the status icons, shows live content beside the camera and works on the lock screen. It cannot read your screen.",
            top = 16
        ) { openAccessibilitySettings() }
        accessPill = addSetupRow(
            card, "Notification access", "Needed for music, calls, timers and notifications.", top = 16
        ) { openNotificationAccessSettings() }

        val optional = TextView(this).apply {
            text = "OPTIONAL. EACH ONE UNLOCKS ONE THING."
            textSize = 10f
            typeface = MONO
            letterSpacing = 0.1f
            setTextColor(MUTED)
        }
        card.addView(optional, marginParams(top = 24))
        callsPill = addSetupRow(
            card, "Answer and end calls", "Answer, Decline and Hang up act on the call itself, not on the notification's buttons.", top = 12
        ) { requestRuntime(Manifest.permission.ANSWER_PHONE_CALLS, REQUEST_CALLS) }
        calendarPill = addSetupRow(
            card, "Next calendar event", "A line on the home card. Read-only, and never stored.", top = 16
        ) { requestRuntime(Manifest.permission.READ_CALENDAR, REQUEST_CALENDAR) }
        dndPill = addSetupRow(
            card, "Do Not Disturb control", "Adds a Focus button to the home card.", top = 16
        ) { openPolicyAccessSettings() }
        bluetoothPill = addSetupRow(
            card, "Headphone battery", "Shows the battery level your headset reports.", top = 16
        ) { requestBluetoothPermissionIfNeeded(force = true) }
        batteryPill = addSetupRow(
            card, "Stay alive in the background", "Stops Android from putting the island to sleep.", top = 16
        ) { requestIgnoreBatteryOptimizations() }
        addActionButton(card, "Allow everything", primary = true, top = 20) { startGrantChain() }
        card.addView(TextView(this).apply {
            text = "If a switch is greyed out on a sideloaded app, open App info, tap the three dots, choose Allow restricted settings, then try again."
            textSize = 12f
            setTextColor(MUTED)
            setLineSpacing(dp(2).toFloat(), 1f)
        }, marginParams(top = 14))
        addActionButton(card, "Run the setup guide again", primary = false, top = 10) {
            startActivity(
                Intent(this, OnboardingActivity::class.java)
                    .putExtra(OnboardingActivity.EXTRA_REPLAY, true)
            )
        }
        addActionButton(card, "Open app info", primary = false, top = 10) {
            try {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                )
            } catch (ignored: Exception) {
                Toast.makeText(this, "Open Android Settings, then Apps.", Toast.LENGTH_LONG).show()
            }
        }
        parent.addView(card, marginParams(top = 8))
    }

    private fun addSetupRow(
        parent: LinearLayout, title: String, subtitle: String, top: Int, onClick: () -> Unit
    ): TextView {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(this).apply {
            text = title
            textSize = 15f
            typeface = MEDIUM
            setTextColor(INK)
        })
        texts.addView(TextView(this).apply {
            text = subtitle
            textSize = 12f
            setTextColor(MUTED)
            setLineSpacing(dp(2).toFloat(), 1f)
        }, marginParams(top = 2))
        row.addView(texts)
        val pill = TextView(this).apply {
            textSize = 12f
            typeface = MEDIUM
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        val pillParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        pillParams.leftMargin = dp(12)
        row.addView(pill, pillParams)
        parent.addView(row, marginParams(top = top))
        return pill
    }

    private fun setPill(pill: TextView, on: Boolean, offLabel: String) {
        pill.text = if (on) "ON" else offLabel.uppercase()
        pill.typeface = MONO_BOLD
        pill.letterSpacing = 0.1f
        pill.setTextColor(if (on) Color.BLACK else RED)
        // Red outline means "this needs you", the island's one signal colour.
        pill.background = if (on) roundedBackground(Color.WHITE, dp(16).toFloat())
        else outlinedBackground(Color.TRANSPARENT, RED, dp(16).toFloat())
    }

    // ---------------------------------------------------------------------------------------
    // Appearance
    // ---------------------------------------------------------------------------------------

    private fun addAppearance(parent: LinearLayout) {
        addSectionTitle(parent, "Appearance", top = 26)
        val card = panel()

        card.addView(makeLabel("Style"))
        val segment = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = outlinedBackground(Color.TRANSPARENT, LINE, dp(14).toFloat())
        }
        val options = listOf(IslandStyle.DOT to "Dot matrix", IslandStyle.CLEAN to "Clean")
        for ((style, name) in options) {
            val button = TextView(this).apply {
                text = name.uppercase()
                textSize = 11f
                typeface = MONO_BOLD
                letterSpacing = 0.08f
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(11), dp(8), dp(11))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    prefs.edit().putString(IslandConstants.KEY_STYLE, style.id).apply()
                    refreshStyleButtons()
                    refreshPreview()
                }
            }
            styleButtons.add(style to button)
            segment.addView(button, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        card.addView(segment, marginParams(top = 8))
        card.addView(makeHint("Dot matrix is the Nothing look: a dot clock, dot rings, mono capitals and one red signal. Clean is pure black with the system font."), marginParams(top = 8))
        refreshStyleButtons()

        card.addView(makeLabel("Accent"), marginParams(top = 20))
        val swatchRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (preset in IslandAppearance.PRESETS) {
            val swatch = TextView(this).apply {
                gravity = Gravity.CENTER
                textSize = 14f
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                contentDescription = preset.name
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    prefs.edit().putInt(IslandConstants.KEY_ACCENT, preset.color).apply()
                    refreshSwatches()
                    refreshPreview()
                }
            }
            swatches.add(swatch)
            val cell = FrameLayout(this)
            cell.addView(swatch, FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER))
            swatchRow.addView(cell, LinearLayout.LayoutParams(0, dp(40), 1f))
        }
        card.addView(swatchRow, marginParams(top = 8))
        refreshSwatches()

        addToggle(
            card, "Tint music with the cover", IslandConstants.KEY_ART_TINT, true, top = 18,
            hint = "The music card takes its colour from the cover art when the player provides one."
        ) { refreshPreview() }
        addSlider(
            card, "Card width", IslandConstants.KEY_CARD_WIDTH,
            IslandAppearance.WIDTH_MIN_PERCENT, IslandAppearance.WIDTH_MAX_PERCENT,
            IslandAppearance.WIDTH_DEFAULT_PERCENT, "%", top = 18
        ) { refreshPreview() }
        addToggle(
            card, "Match phone corners", IslandConstants.KEY_MATCH_CORNERS, true, top = 16,
            hint = "Uses your screen's own corner radius (Android 12 and newer). Turn off to choose a radius."
        ) { refreshPreview() }
        addSlider(
            card, "Corner radius", IslandConstants.KEY_CORNER_DP,
            IslandAppearance.CORNER_MIN_DP, IslandAppearance.CORNER_MAX_DP,
            IslandAppearance.CORNER_DEFAULT_DP, " dp", top = 12
        ) { refreshPreview() }
        addToggle(
            card, "Haptic feedback", IslandConstants.KEY_HAPTICS, true, top = 16,
            hint = "A light tick on taps and drags. Follows the system touch-feedback setting."
        )
        parent.addView(card, marginParams(top = 8))
    }

    private fun refreshStyleButtons() {
        val current = IslandStyle.fromId(prefs.getString(IslandConstants.KEY_STYLE, null))
        for ((style, button) in styleButtons) {
            val selected = style == current
            button.setTextColor(if (selected) Color.BLACK else SECONDARY)
            button.background = roundedBackground(if (selected) Color.WHITE else Color.TRANSPARENT, dp(11).toFloat())
        }
    }

    private fun refreshSwatches() {
        val current = prefs.getInt(IslandConstants.KEY_ACCENT, IslandAppearance.DEFAULT_ACCENT)
        val selectedIndex = IslandAppearance.presetIndexOf(current)
        swatches.forEachIndexed { index, swatch ->
            val swatchColor = IslandAppearance.PRESETS[index].color
            val selected = index == selectedIndex
            val ring = if (selected) Color.WHITE else CARD
            val disc = GradientDrawable()
            disc.shape = GradientDrawable.OVAL
            disc.setColor(swatchColor)
            disc.setStroke(dp(2), ring)
            swatch.background = disc
            val bright = Color.red(swatchColor) * 0.299f + Color.green(swatchColor) * 0.587f + Color.blue(swatchColor) * 0.114f > 150f
            swatch.setTextColor(if (bright) Color.BLACK else Color.WHITE)
            swatch.text = if (selected) "\u2713" else ""
        }
    }

    // ---------------------------------------------------------------------------------------
    // Behaviour
    // ---------------------------------------------------------------------------------------

    private fun addBehaviour(parent: LinearLayout) {
        addSectionTitle(parent, "Behaviour", top = 26)
        val card = panel()
        addToggle(
            card, "Use cover mode", IslandConstants.KEY_COVER_MODE, true, top = 0,
            hint = "Draws the island above the status bar when Accessibility is on. Off keeps it a normal overlay with a small grip under the camera."
        )
        addToggle(
            card, "Live wings", IslandConstants.KEY_LIVE_WINGS, true, top = 16,
            hint = "Cover mode only. Music, a call timer or charging appear beside the camera."
        )
        addToggle(
            card, "Quick actions", IslandConstants.KEY_QUICK_ACTIONS, true, top = 16,
            hint = "Light, Ring and Focus buttons on the home card. Light needs a flash, Focus needs Do Not Disturb control."
        )
        addToggle(
            card, "Next calendar event", IslandConstants.KEY_AGENDA, true, top = 16,
            hint = "A line on the home card with your next event. Needs the calendar permission under Setup."
        )
        addToggle(
            card, "Answer calls directly", IslandConstants.KEY_DIRECT_CALLS, true, top = 16,
            hint = "Uses the phone-calls permission. If Android refuses, the call notification's own buttons are used."
        )
        addToggle(
            card, "Tap opens the app", IslandConstants.KEY_TAP_OPENS_APP, true, top = 16,
            hint = "Tapping the collapsed island opens whatever is live. With nothing live it expands. Long-press or pull down always expands."
        )
        addToggle(
            card, "Ringer and Do Not Disturb", IslandConstants.KEY_STATUS_EVENTS, true, top = 16,
            hint = "A short indicator when the ringer or Do Not Disturb changes."
        )
        addToggle(
            card, "Low battery alert", IslandConstants.KEY_LOW_BATTERY_ALERT, true, top = 16,
            hint = "Expands briefly at 20%, 10% and 5% when not charging."
        )
        addToggle(
            card, "Start when phone boots", IslandConstants.KEY_START_ON_BOOT, false, top = 16,
            hint = "Restarts the island after a reboot. The overlay permission must still be granted."
        )
        addSlider(
            card, "Close an opened card after", IslandConstants.KEY_COLLAPSE_SECONDS,
            IslandAppearance.COLLAPSE_MIN_S, IslandAppearance.COLLAPSE_MAX_S,
            IslandAppearance.COLLAPSE_DEFAULT_S, " s", top = 20
        )
        addSlider(
            card, "Keep notification cards for", IslandConstants.KEY_ALERT_SECONDS,
            IslandAppearance.ALERT_MIN_S, IslandAppearance.ALERT_MAX_S,
            IslandAppearance.ALERT_DEFAULT_S, " s", top = 12
        )
        parent.addView(card, marginParams(top = 8))
    }

    // ---------------------------------------------------------------------------------------
    // Music, calls and notifications
    // ---------------------------------------------------------------------------------------

    private fun addNotificationControls(parent: LinearLayout) {
        addSectionTitle(parent, "Music, calls and notifications", top = 26)
        val card = panel()
        addToggle(
            card, "Now playing", IslandConstants.KEY_MEDIA_ENABLED, true, top = 0,
            hint = "A music card with cover art, a seek bar and transport buttons. Track titles are read only while this is on."
        ) { checked ->
            if (checked && !hasNotificationAccess()) openNotificationAccessSettings()
            IslandNotificationListener.requestMediaSync()
            refreshStatus()
        }
        addToggle(
            card, "Calls", IslandConstants.KEY_CALLS_ENABLED, true, top = 16,
            hint = "Ringing and ongoing calls with Answer, Decline and Hang up, and a call timer. The caller's name stays hidden unless Show message text is on."
        ) { checked ->
            if (checked && !hasNotificationAccess()) openNotificationAccessSettings()
            IslandNotificationListener.requestMediaSync()
            refreshStatus()
        }
        addToggle(
            card, "Live activities", IslandConstants.KEY_LIVE_ACTIVITIES, true, top = 16,
            hint = "Timers, stopwatches, downloads and navigation as a strip under the card, and as a readout beside the camera in cover mode."
        ) { checked ->
            if (checked && !hasNotificationAccess()) openNotificationAccessSettings()
            IslandNotificationListener.requestMediaSync()
            refreshStatus()
        }
        addToggle(
            card, "Notification cards", IslandConstants.KEY_PREVIEWS_ENABLED, false, top = 16,
            hint = "A small card when a notification arrives. Tap it to open that notification."
        ) { checked ->
            if (checked) {
                if (!hasNotificationAccess()) openNotificationAccessSettings()
            } else {
                clearCurrentPreview()
            }
            refreshStatus()
        }
        addToggle(
            card, "Move notifications into the island", IslandConstants.KEY_REPLACE_SYSTEM, false, top = 16,
            hint = "Once the island shows a notification it removes the system copy, so you do not get it twice. Needs Notification cards and Show message text. Alarms, calls, music, navigation, downloads and ongoing notifications are never touched."
        ) { checked ->
            if (checked && !(prefs.getBoolean(IslandConstants.KEY_PREVIEWS_ENABLED, false) &&
                    prefs.getBoolean(IslandConstants.KEY_SHOW_NOTIFICATION_CONTENT, false))
            ) {
                Toast.makeText(
                    this,
                    "Also switch on Notification cards and Show message text, otherwise nothing is moved.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        contentPrivacyText = addToggle(
            card, "Show message text", IslandConstants.KEY_SHOW_NOTIFICATION_CONTENT, false, top = 16,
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

        card.addView(makeLabel("Quiet apps"), marginParams(top = 20))
        quietSummary = makeHint("")
        card.addView(quietSummary, marginParams(top = 2))
        addActionButton(card, "Choose quiet apps", primary = false, top = 10) { showQuietApps() }
        updateQuietSummary()
        parent.addView(card, marginParams(top = 8))
    }

    private fun updateQuietSummary() {
        if (!::quietSummary.isInitialized) return
        val count = prefs.getStringSet(IslandConstants.KEY_QUIET_APPS, null)?.size ?: 0
        quietSummary.text = if (count == 0) {
            "Every app can show a notification card."
        } else if (count == 1) {
            "1 app never shows a notification card. Calls, timers and music from it still do."
        } else {
            "$count apps never show a notification card. Calls, timers and music from them still do."
        }
    }

    /** Lists the apps that have a launcher icon; ticked ones never get a notification card. */
    @Suppress("DEPRECATION")
    private fun showQuietApps() {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
            .filter { it.first != packageName }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
        if (apps.isEmpty()) {
            Toast.makeText(this, "No apps found.", Toast.LENGTH_SHORT).show()
            return
        }
        val quiet = HashSet<String>(prefs.getStringSet(IslandConstants.KEY_QUIET_APPS, null) ?: emptySet<String>())
        val checked = BooleanArray(apps.size) { apps[it].first in quiet }
        val labels = Array(apps.size) { apps[it].second }
        AlertDialog.Builder(this)
            .setTitle("Quiet apps")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                if (isChecked) quiet.add(apps[which].first) else quiet.remove(apps[which].first)
            }
            .setPositiveButton("Done") { _, _ ->
                // A fresh set every time: SharedPreferences ignores changes to the one it handed out.
                prefs.edit().putStringSet(IslandConstants.KEY_QUIET_APPS, HashSet<String>(quiet)).apply()
                updateQuietSummary()
            }
            .setNegativeButton("Cancel", null)
            .show()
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
        addSectionTitle(parent, "Headphones and music", top = 26)
        val card = panel()
        addToggle(
            card, "Headphones", IslandConstants.KEY_HEADPHONES_ENABLED, true, top = 0,
            hint = "Greets Bluetooth headphones when they connect and adds a name, battery and volume strip. The connection needs no permission. Battery appears only if the headset itself reports it, which needs the Bluetooth permission below.",
            onChanged = { checked ->
                if (checked) requestBluetoothPermissionIfNeeded()
                refreshCapabilities()
            }
        )
        headphoneStatusText = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(SECONDARY)
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        card.addView(headphoneStatusText, marginParams(top = 12))
        addActionButton(card, "Allow Bluetooth access (for battery)", primary = false, top = 10) {
            requestBluetoothPermissionIfNeeded(force = true)
        }
        addToggle(
            card, "Loop, shuffle and like buttons", IslandConstants.KEY_MEDIA_EXTRAS, true, top = 18,
            hint = "Android has no public repeat call, so a button appears only when your player offers it as a custom action, and pressing it sends exactly that action. The panel below lists what your player offers."
        )
        card.addView(makeLabel("Player capabilities"), marginParams(top = 20))
        capabilityText = TextView(this).apply {
            textSize = 12f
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

    // ---------------------------------------------------------------------------------------
    // Camera alignment
    // ---------------------------------------------------------------------------------------

    private fun addCameraAlignment(parent: LinearLayout) {
        addSectionTitle(parent, "Camera alignment", top = 26)
        val card = panel()
        card.addView(makeHint("The idle island is sized to your front camera. Auto-align measures it and centres the island; the slider fine-tunes the height."))
        offsetText = TextView(this).apply {
            textSize = 14f
            typeface = MEDIUM
            setTextColor(INK)
        }
        card.addView(offsetText, marginParams(top = 14))
        offsetSeek = SeekBar(this).apply {
            max = IslandConstants.MAX_TOP_OFFSET_DP
            progress = prefs.getInt(
                IslandConstants.KEY_TOP_OFFSET,
                IslandConstants.DEFAULT_TOP_OFFSET_DP
            ).coerceIn(0, IslandConstants.MAX_TOP_OFFSET_DP)
            tintSeekBar(this)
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
        addActionButton(card, "Auto-align to camera", primary = true, top = 8) { autoAlign() }
        addActionButton(card, "Reset alignment", primary = false, top = 8) { resetAlignment() }
        parent.addView(card, marginParams(top = 8))
    }

    private fun addPrivacyCard(parent: LinearLayout) {
        addSectionTitle(parent, "Stays on this device", top = 26)
        val card = panel()
        val items = listOf(
            "No internet permission" to "The app cannot send data to a server.",
            "No screen reading" to "The optional cover-mode accessibility service has no events and cannot read content.",
            "No analytics or trackers" to "No analytics SDKs or advertising IDs.",
            "Nothing saved to disk" to "Recent notifications, track titles and call details live in memory only and vanish when the island stops. Only your settings are stored."
        )
        items.forEachIndexed { index, item ->
            val title = TextView(this).apply {
                text = item.first
                textSize = 14f
                typeface = MEDIUM
                setTextColor(INK)
            }
            card.addView(title, marginParams(top = if (index == 0) 0 else 14))
            card.addView(makeHint(item.second), marginParams(top = 2))
        }
        parent.addView(card, marginParams(top = 8))
        parent.addView(TextView(this).apply {
            text = "Unofficial community project. Not affiliated with Nothing Technology Limited."
            textSize = 11f
            setTextColor(MUTED)
            gravity = Gravity.CENTER
        }, marginParams(top = 20))
    }

    // ---------------------------------------------------------------------------------------
    // Lifecycle
    // ---------------------------------------------------------------------------------------

    override fun onStart() {
        super.onStart()
        if (redirected) return
        // The service lives in this process, so it can tell us the moment it starts or stops.
        IslandBus.statusObserver = { refreshStatus() }
        refreshHandler.post(capabilityRefresh)
    }

    override fun onStop() {
        if (redirected) {
            super.onStop()
            return
        }
        IslandBus.statusObserver = null
        refreshHandler.removeCallbacks(capabilityRefresh)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (redirected) return
        refreshStatus()
        updateQuietSummary()
        // Something may have been allowed on a system screen: let the running island re-read it.
        prefs.edit().putLong(IslandConstants.KEY_PERMISSION_TICK, System.currentTimeMillis()).apply()
        if (grantChain) grantNext()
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
        applyPreviewGeometry()
        // The phone's corner radius is only known once the window is attached.
        if (::preview.isInitialized) preview.cardCornerDp = previewCornerDp()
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
        if (requestCode == REQUEST_CALLS || requestCode == REQUEST_CALENDAR) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            // Denied with no prompt left: only App info can change it now.
            if (!granted && permissions.isNotEmpty() && !shouldShowRequestPermissionRationale(permissions[0])) {
                Toast.makeText(this, "Allow it in App info, under Permissions.", Toast.LENGTH_LONG).show()
                openAppDetails()
            }
            refreshStatus()
            return
        }
        if (requestCode == REQUEST_ALL) {
            // The chain carries on from onResume, which runs right after this.
            refreshStatus()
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
        if (!::statusText.isInitialized || !::accessPill.isInitialized) return
        val canOverlay = Settings.canDrawOverlays(this)
        val running = IslandBus.isOverlayActive
        val access = hasNotificationAccess()
        val cover = IslandAccessibilityService.instance != null
        statusText.text = when {
            !canOverlay -> "NEEDS OVERLAY PERMISSION"
            running -> "RUNNING"
            else -> "STOPPED"
        }
        statusDots.text = if (running) "ON" else "OFF"
        statusDots.dotColor = if (running) INK else MUTED
        primaryButton.text = if (running) "STOP ISLAND" else "START ISLAND"
        primaryButton.setTextColor(if (running) INK else Color.BLACK)
        primaryButton.background = if (running) outlinedBackground(Color.TRANSPARENT, LINE, dp(16).toFloat())
        else roundedBackground(Color.WHITE, dp(16).toFloat())
        setPill(overlayPill, canOverlay, "Allow")
        setPill(coverPill, cover, "Enable")
        setPill(accessPill, access, "Enable")
        setPill(callsPill, hasPermission(Manifest.permission.ANSWER_PHONE_CALLS), "Allow")
        setPill(calendarPill, hasPermission(Manifest.permission.READ_CALENDAR), "Allow")
        setPill(dndPill, hasPolicyAccess(), "Enable")
        setPill(bluetoothPill, HeadphoneMonitor.hasBluetoothPermission(this), "Allow")
        setPill(batteryPill, ignoringBatteryOptimizations(), "Allow")
        if (::contentPrivacyText.isInitialized) updateContentPrivacyLabel()
    }

    private fun mark(ok: Boolean): String = if (ok) "●" else "○"

    private fun hasPermission(permission: String): Boolean =
        checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun requestRuntime(permission: String, code: Int) {
        if (hasPermission(permission)) {
            Toast.makeText(this, "Already allowed.", Toast.LENGTH_SHORT).show()
            return
        }
        requestPermissions(arrayOf(permission), code)
    }

    private fun hasPolicyAccess(): Boolean =
        (getSystemService(NOTIFICATION_SERVICE) as? NotificationManager)?.isNotificationPolicyAccessGranted == true

    private fun openPolicyAccessSettings() {
        Toast.makeText(this, "Find Nothing Island in the list and switch it on.", Toast.LENGTH_LONG).show()
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        } catch (ignored: Exception) {
            Toast.makeText(this, "Open Android Settings and search for Do Not Disturb access.", Toast.LENGTH_LONG).show()
        }
    }

    private fun ignoringBatteryOptimizations(): Boolean =
        (getSystemService(POWER_SERVICE) as? PowerManager)?.isIgnoringBatteryOptimizations(packageName) == true

    private fun requestIgnoreBatteryOptimizations() {
        if (ignoringBatteryOptimizations()) {
            Toast.makeText(this, "Already allowed.", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            )
        } catch (ignored: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (alsoIgnored: Exception) {
                Toast.makeText(this, "Open Android Settings, then Battery.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun openAppDetails() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } catch (ignored: Exception) {
            Toast.makeText(this, "Open Android Settings, then Apps.", Toast.LENGTH_LONG).show()
        }
    }

    private fun startGrantChain() {
        grantChain = true
        grantTried.clear()
        grantNext()
    }

    /**
     * Walks through everything not yet allowed, one system screen at a time. Each step is tried
     * once, so declining something never loops. It continues from onResume when you come back.
     */
    private fun grantNext() {
        val runtime = ArrayList<String>()
        if (!hasPermission(Manifest.permission.ANSWER_PHONE_CALLS)) runtime.add(Manifest.permission.ANSWER_PHONE_CALLS)
        if (!hasPermission(Manifest.permission.READ_CALENDAR)) runtime.add(Manifest.permission.READ_CALENDAR)
        if (Build.VERSION.SDK_INT >= 31 && !HeadphoneMonitor.hasBluetoothPermission(this)) {
            runtime.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= 33 && !hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
            runtime.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (runtime.isNotEmpty() && grantTried.add(STEP_RUNTIME)) {
            requestPermissions(runtime.toTypedArray(), REQUEST_ALL)
            return
        }
        if (!Settings.canDrawOverlays(this) && grantTried.add(STEP_OVERLAY)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (!hasNotificationAccess() && grantTried.add(STEP_ACCESS)) {
            openNotificationAccessSettings()
            return
        }
        if (!hasPolicyAccess() && grantTried.add(STEP_POLICY)) {
            openPolicyAccessSettings()
            return
        }
        if (!ignoringBatteryOptimizations() && grantTried.add(STEP_BATTERY)) {
            requestIgnoreBatteryOptimizations()
            return
        }
        if (IslandAccessibilityService.instance == null && grantTried.add(STEP_COVER)) {
            openAccessibilitySettings()
            return
        }
        grantChain = false
        refreshStatus()
        Toast.makeText(this, "Done. Anything still marked in red was not allowed.", Toast.LENGTH_LONG).show()
    }

    private fun updateContentPrivacyLabel() {
        if (!::contentPrivacyText.isInitialized) return
        contentPrivacyText.visibility = View.VISIBLE
        contentPrivacyText.text = if (
            prefs.getBoolean(IslandConstants.KEY_SHOW_NOTIFICATION_CONTENT, false)
        ) {
            "Message titles, text and caller names may appear in the island. Only enable this if you are comfortable showing them on screen."
        } else {
            "Off by default. App names appear, but message titles, bodies and caller names stay hidden. This is the recommended privacy setting."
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
            Toast.makeText(this, "Open Android Settings, then Accessibility.", Toast.LENGTH_LONG).show()
        }
    }

    private fun updateOffsetLabel(progress: Int) {
        if (::offsetText.isInitialized) offsetText.text = "Top offset  ·  $progress dp"
    }

    // ---------------------------------------------------------------------------------------
    // Building blocks
    // ---------------------------------------------------------------------------------------

    private fun addSectionTitle(parent: LinearLayout, text: String, top: Int) {
        // A red dot, then the title in mono capitals: the same signal the island uses.
        val spannable = SpannableString("\u25CF  " + text.uppercase())
        spannable.setSpan(ForegroundColorSpan(RED), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        parent.addView(TextView(this).apply {
            this.text = spannable
            textSize = 11f
            typeface = MONO_BOLD
            letterSpacing = 0.14f
            setTextColor(SECONDARY)
        }, marginParams(top = top))
    }

    private fun makeLabel(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 15f
        typeface = MEDIUM
        setTextColor(INK)
    }

    private fun makeHint(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 12f
        setTextColor(MUTED)
        setLineSpacing(dp(2).toFloat(), 1f)
    }

    private fun tintSeekBar(bar: SeekBar) {
        bar.progressTintList = ColorStateList.valueOf(Color.WHITE)
        bar.thumbTintList = ColorStateList.valueOf(Color.WHITE)
        bar.progressBackgroundTintList = ColorStateList.valueOf(Color.rgb(52, 52, 52))
    }

    /**
     * A labelled slider whose value is stored under [key]. The slider starts at 0, so the stored
     * value is [lowest] plus its position. [onChanged] runs after every change.
     */
    private fun addSlider(
        parent: LinearLayout,
        title: String,
        key: String,
        lowest: Int,
        highest: Int,
        default: Int,
        unit: String,
        top: Int,
        onChanged: () -> Unit = {}
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val name = makeLabel(title)
        name.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        row.addView(name)
        val valueView = TextView(this).apply {
            textSize = 14f
            typeface = MEDIUM
            setTextColor(SECONDARY)
        }
        row.addView(valueView)
        parent.addView(row, marginParams(top = top))

        val stored = prefs.getInt(key, default).coerceIn(lowest, highest)
        valueView.text = "$stored$unit"
        val bar = SeekBar(this).apply {
            max = highest - lowest
            progress = IslandAppearance.toSlider(stored, lowest, highest)
            tintSeekBar(this)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val value = IslandAppearance.fromSlider(progress, lowest, highest)
                    valueView.text = "$value$unit"
                    prefs.edit().putInt(key, value).apply()
                    onChanged()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        parent.addView(bar, marginParams(top = 2))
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
            textSize = 15f
            typeface = MEDIUM
            setTextColor(INK)
            isChecked = prefs.getBoolean(key, defaultValue)
            thumbTintList = SWITCH_THUMB
            trackTintList = SWITCH_TRACK
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(key, checked).apply()
                onChanged(checked)
            }
        }
        parent.addView(toggle, marginParams(top = top))
        val hintView = makeHint(hint)
        if (hint.isEmpty()) hintView.visibility = View.GONE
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
        val foregroundColor = if (primary) Color.BLACK else INK
        val button = TextView(this).apply {
            text = label.uppercase()
            textSize = 12f
            gravity = Gravity.CENTER
            typeface = MONO_BOLD
            letterSpacing = 0.1f
            setTextColor(foregroundColor)
            setPadding(dp(15), dp(14), dp(15), dp(14))
            background = if (primary) roundedBackground(Color.WHITE, dp(16).toFloat())
            else outlinedBackground(Color.TRANSPARENT, LINE, dp(16).toFloat())
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
        parent.addView(button, marginParams(top = top))
    }

    private fun panel(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(18), dp(18), dp(18))
        background = outlinedBackground(CARD, LINE, dp(22).toFloat())
    }

    private fun outlinedBackground(color: Int, stroke: Int, radius: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            setStroke(dp(1), stroke)
            cornerRadius = radius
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
        private const val REQUEST_CALLS = 4203
        private const val REQUEST_CALENDAR = 4204
        private const val REQUEST_ALL = 4205
        private const val STEP_RUNTIME = 1
        private const val STEP_OVERLAY = 2
        private const val STEP_ACCESS = 3
        private const val STEP_POLICY = 4
        private const val STEP_BATTERY = 5
        private const val STEP_COVER = 6
        private const val STATE_PENDING_START = "pending_start"
        private const val STATE_SCENE = "preview_scene"
        private const val PREVIEW_HEIGHT_DP = 236

        private const val SCENE_HOME = 0
        private const val SCENE_MUSIC = 1
        private const val SCENE_CALL = 2
        private const val SCENE_CHARGING = 3
        private const val SCENE_ALERT = 4

        private val BG = Color.rgb(0, 0, 0)
        private val CARD = Color.rgb(10, 10, 10)
        private val CARD_HI = Color.rgb(26, 26, 26)
        private val LINE = Color.rgb(46, 46, 46)
        private val INK = Color.rgb(255, 255, 255)
        private val SECONDARY = Color.rgb(160, 160, 160)
        private val MUTED = Color.rgb(116, 116, 116)
        private val RED = IslandAppearance.DEFAULT_ACCENT
        private val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        private val MONO: Typeface = Typeface.MONOSPACE
        private val MONO_BOLD: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        private val SWITCH_TRACK = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(Color.WHITE, Color.rgb(48, 48, 48))
        )
        private val SWITCH_THUMB = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(Color.BLACK, Color.rgb(150, 150, 150))
        )
    }
}
