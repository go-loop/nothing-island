package com.nothingisland.app

import android.Manifest
import android.animation.LayoutTransition
import android.app.Activity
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
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * The first-run guide. The real island sits at the top and reacts to every choice, so each page
 * shows what it is about to change. Everything chosen here is an ordinary setting that stays
 * editable in [MainActivity], and nothing is sent anywhere: the app has no internet permission.
 */
class OnboardingActivity : Activity() {
    private val prefs by lazy {
        getSharedPreferences(IslandConstants.PREFS_NAME, Context.MODE_PRIVATE)
    }

    private lateinit var band: FrameLayout
    private lateinit var preview: IslandPillView
    private lateinit var pageHost: FrameLayout
    private lateinit var nextButton: TextView
    private lateinit var backButton: TextView
    private lateinit var pips: LinearLayout

    private var page = PAGE_WELCOME
    private var busy = false
    private var scene = SCENE_HOME
    private var sampleArt: Bitmap? = null
    private var replay = false
    private var pendingStart = false
    private var chain = false
    private val tried = HashSet<String>()
    private val permissionRows = ArrayList<PermissionRow>()
    private val styleButtons = ArrayList<Pair<IslandStyle, TextView>>()
    private val swatches = ArrayList<TextView>()
    private val privacyCards = ArrayList<Pair<Boolean, LinearLayout>>()
    private var moveSwitch: Switch? = null
    private val tiles = ArrayList<Pair<Feature, TileViews>>()
    private val reduceMotion by lazy { IslandMotionPrefs.reduceMotion(this) }

    private class Feature(
        val title: String,
        val line: String,
        val keys: List<String>,
        val default: Boolean,
        val scene: Int
    )

    private class TileViews(val root: LinearLayout, val title: TextView, val line: TextView)

    private class PermissionRow(
        val id: String,
        val title: String,
        val why: String,
        val needed: Boolean,
        val granted: () -> Boolean,
        val request: () -> Unit
    ) {
        var pill: TextView? = null
    }

    private val features: List<Feature> = listOf(
        Feature("Music", "Cover art, seek bar and controls.", listOf(IslandConstants.KEY_MEDIA_ENABLED, IslandConstants.KEY_MEDIA_EXTRAS), true, SCENE_MUSIC),
        Feature("Calls", "Answer, decline and hang up.", listOf(IslandConstants.KEY_CALLS_ENABLED, IslandConstants.KEY_DIRECT_CALLS), true, SCENE_CALL),
        Feature("Notifications", "Cards that slide in from the camera.", listOf(IslandConstants.KEY_PREVIEWS_ENABLED), true, SCENE_ALERT),
        Feature("Timers", "Timers, stopwatch and live updates.", listOf(IslandConstants.KEY_LIVE_ACTIVITIES), true, SCENE_HOME),
        Feature("Calendar", "Your next event on the home card.", listOf(IslandConstants.KEY_AGENDA), true, SCENE_HOME),
        Feature("Quick actions", "Light, Ring and Focus buttons.", listOf(IslandConstants.KEY_QUICK_ACTIONS), true, SCENE_HOME),
        Feature("Charging", "A card when you plug in, and low battery.", listOf(IslandConstants.KEY_LOW_BATTERY_ALERT), true, SCENE_CHARGING),
        Feature("Headphones", "Battery level when a headset connects.", listOf(IslandConstants.KEY_HEADPHONES_ENABLED), true, SCENE_HOME),
        Feature("Ringer", "A flash when ringer or Focus changes.", listOf(IslandConstants.KEY_STATUS_EVENTS), true, SCENE_HOME),
        Feature("Haptics", "A light tick on taps and drags.", listOf(IslandConstants.KEY_HAPTICS), true, SCENE_HOME)
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        replay = intent?.getBooleanExtra(EXTRA_REPLAY, false) ?: false
        page = savedInstanceState?.getInt(STATE_PAGE, PAGE_WELCOME) ?: PAGE_WELCOME
        pendingStart = savedInstanceState?.getBoolean(STATE_PENDING_START, false) ?: false
        seedDefaults()
        useDarkSystemBars()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            layoutTransition = LayoutTransition().apply {
                enableTransitionType(LayoutTransition.CHANGING)
                setDuration(260)
            }
        }
        band = buildPreviewBand()
        root.addView(band, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        pageHost = FrameLayout(this)
        root.addView(pageHost, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val bottom = buildBottomBar()
        root.addView(bottom, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        root.setOnApplyWindowInsetsListener { _, insets ->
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
                val bottomValue = insets.systemWindowInsetBottom
                topInset = top
                bottomInset = bottomValue
            }
            band.setPadding(0, topInset, 0, 0)
            bottom.setPadding(dp(20), dp(10), dp(20), bottomInset + dp(16))
            insets
        }
        setContentView(root)

        applyPreviewGeometry()
        applyPreviewAppearance()
        showPageNow(page)
        preview.post { preview.animateTo(true) }
    }

    /**
     * A first run starts with the recommended choices already written, so leaving a page alone
     * means "yes". Anything the person set before (a replay) is left exactly as it is.
     */
    private fun seedDefaults() {
        val editor = prefs.edit()
        if (!prefs.contains(IslandConstants.KEY_PREVIEWS_ENABLED)) editor.putBoolean(IslandConstants.KEY_PREVIEWS_ENABLED, true)
        if (!prefs.contains(IslandConstants.KEY_START_ON_BOOT)) editor.putBoolean(IslandConstants.KEY_START_ON_BOOT, true)
        editor.apply()
    }

    @Suppress("DEPRECATION")
    private fun useDarkSystemBars() {
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        window.decorView.systemUiVisibility = 0
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_PAGE, page)
        outState.putBoolean(STATE_PENDING_START, pendingStart)
    }

    override fun onResume() {
        super.onResume()
        busy = false
        refreshPermissionRows()
        if (pendingStart && Settings.canDrawOverlays(this)) {
            pendingStart = false
            finishSetup()
            return
        }
        if (chain && page == PAGE_ACCESS) chainNext()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        // This is a full-screen window, so it can measure the camera reliably.
        storeCutout()
        applyPreviewGeometry()
        if (::preview.isInitialized) preview.cardCornerDp = previewCornerDp()
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onBackPressed() {
        if (page > PAGE_WELCOME) {
            go(page - 1, forward = false)
        } else {
            super.onBackPressed()
        }
    }

    @Deprecated("Deprecated in Android 13, retained for compatibility with the simple Activity flow.")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshPermissionRows()
        prefs.edit().putLong(IslandConstants.KEY_PERMISSION_TICK, System.currentTimeMillis()).apply()
    }

    // ---------------------------------------------------------------------------------------
    // The island at the top
    // ---------------------------------------------------------------------------------------

    private fun buildPreviewBand(): FrameLayout {
        val frame = FrameLayout(this)
        val r = dp(28).toFloat()
        frame.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.rgb(78, 78, 80), Color.rgb(26, 26, 28))
        ).apply { cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r) }

        // The preview is for looking at: touches never reach the card.
        val stage = object : FrameLayout(this@OnboardingActivity) {
            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = true
        }
        preview = IslandPillView(this, PillRole.STAGE)
        preview.setCoverMode(true)
        preview.setStatusBarHeight(0f)
        preview.hapticsEnabled = false
        preview.reduceMotion = reduceMotion
        preview.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val previewParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(PREVIEW_HEIGHT_DP))
        previewParams.topMargin = dp(8)
        stage.addView(preview, previewParams)
        frame.addView(stage, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(PREVIEW_HEIGHT_DP + 8 + 14)))
        return frame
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
            SCENE_ALERT -> {
                val reveal = prefs.getBoolean(IslandConstants.KEY_SHOW_NOTIFICATION_CONTENT, false)
                val event = if (reveal) {
                    IslandEvent(IslandKind.NOTIFICATION, "Messages", "Alex", "Lunch at one?")
                } else {
                    IslandEvent(IslandKind.NOTIFICATION, "Messages", "Messages", "")
                }
                preview.setIslandState(event = event, media = null, call = null, batteryPercent = 82, charging = false)
            }
            else -> preview.setIslandState(event = null, media = null, call = null, batteryPercent = 82, charging = false)
        }
    }

    // ---------------------------------------------------------------------------------------
    // Navigation
    // ---------------------------------------------------------------------------------------

    private fun buildBottomBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
        }
        pips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        for (i in 0 until PAGE_COUNT) {
            val pip = View(this)
            val params = LinearLayout.LayoutParams(dp(6), dp(6))
            if (i > 0) params.leftMargin = dp(6)
            pips.addView(pip, params)
        }
        bar.addView(pips, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        backButton = TextView(this).apply {
            textSize = 12f
            typeface = MONO_BOLD
            letterSpacing = 0.1f
            gravity = Gravity.CENTER
            setTextColor(SECONDARY)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = outlinedBackground(Color.TRANSPARENT, LINE, dp(16).toFloat())
            isClickable = true
            isFocusable = true
            setOnClickListener { onBackTapped() }
        }
        row.addView(backButton)
        nextButton = TextView(this).apply {
            textSize = 13f
            typeface = MONO_BOLD
            letterSpacing = 0.14f
            gravity = Gravity.CENTER
            setTextColor(Color.BLACK)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = roundedBackground(Color.WHITE, dp(16).toFloat())
            isClickable = true
            isFocusable = true
            setOnClickListener { onNextTapped() }
        }
        val nextParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        nextParams.leftMargin = dp(12)
        row.addView(nextButton, nextParams)
        bar.addView(row, marginParams(top = 14))
        return bar
    }

    private fun onBackTapped() {
        if (busy) return
        if (page == PAGE_WELCOME) {
            // Skipping keeps every default and goes straight to the settings screen.
            prefs.edit().putBoolean(IslandConstants.KEY_ONBOARDED, true).apply()
            leave()
        } else {
            go(page - 1, forward = false)
        }
    }

    private fun onNextTapped() {
        if (busy) return
        if (page == PAGE_FINISH) finishSetup() else go(page + 1, forward = true)
    }

    private fun updateChrome() {
        backButton.text = if (page == PAGE_WELCOME) "SKIP" else "BACK"
        nextButton.text = when (page) {
            PAGE_WELCOME -> "BEGIN"
            PAGE_FINISH -> "START ISLAND"
            else -> "CONTINUE"
        }
        for (i in 0 until PAGE_COUNT) {
            val pip = pips.getChildAt(i)
            val params = pip.layoutParams
            params.width = dp(if (i == page) 22 else 6)
            pip.layoutParams = params
            pip.background = roundedBackground(
                when {
                    i == page -> Color.WHITE
                    i < page -> Color.rgb(120, 120, 120)
                    else -> Color.rgb(52, 52, 52)
                },
                dp(3).toFloat()
            )
        }
        // The permission list needs the room, so the island steps aside for that one page.
        band.visibility = if (page == PAGE_ACCESS) View.GONE else View.VISIBLE
        val wantedScene = when (page) {
            PAGE_LOOK -> SCENE_MUSIC
            PAGE_PRIVACY -> SCENE_ALERT
            PAGE_FEATURES -> if (scene == SCENE_MUSIC || scene == SCENE_ALERT) SCENE_HOME else scene
            else -> SCENE_HOME
        }
        showScene(wantedScene)
    }

    private fun showPageNow(target: Int) {
        page = target
        pageHost.removeAllViews()
        pageHost.addView(buildPage(target), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        updateChrome()
        (pageHost.getChildAt(0) as? ScrollView)?.let { reveal(it.getChildAt(0) as ViewGroup, forward = true) }
    }

    private fun go(target: Int, forward: Boolean) {
        if (busy || target < 0 || target >= PAGE_COUNT) return
        val old = if (pageHost.childCount > 0) pageHost.getChildAt(0) else null
        if (old == null || reduceMotion) {
            showPageNow(target)
            return
        }
        busy = true
        page = target
        val view = buildPage(target)
        pageHost.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        updateChrome()
        val shift = dp(28).toFloat() * (if (forward) -1f else 1f)
        old.animate().alpha(0f).translationX(shift).setDuration(160).start()
        // A timer rather than an animation callback: a cancelled animation never calls back, and
        // the buttons must not stay locked if the screen is interrupted mid-slide.
        pageHost.postDelayed({
            if (old.parent === pageHost) pageHost.removeView(old)
            busy = false
        }, 200L)
        reveal((view as ScrollView).getChildAt(0) as ViewGroup, forward)
    }

    /** The children of a page arrive one after another, from the side you are heading towards. */
    private fun reveal(column: ViewGroup, forward: Boolean) {
        if (reduceMotion) return
        val fromX = dp(24).toFloat() * (if (forward) 1f else -1f)
        for (i in 0 until column.childCount) {
            val child = column.getChildAt(i)
            child.alpha = 0f
            child.translationX = fromX
            child.animate()
                .alpha(1f)
                .translationX(0f)
                .setStartDelay(90L + i * 45L)
                .setDuration(320)
                .setInterpolator(DecelerateInterpolator(1.5f))
                .start()
        }
    }

    // ---------------------------------------------------------------------------------------
    // Pages
    // ---------------------------------------------------------------------------------------

    private fun buildPage(index: Int): ScrollView = when (index) {
        PAGE_WELCOME -> buildWelcome()
        PAGE_LOOK -> buildLook()
        PAGE_FEATURES -> buildFeatures()
        PAGE_PRIVACY -> buildPrivacy()
        PAGE_ACCESS -> buildAccess()
        else -> buildFinish()
    }

    private fun scaffold(): Pair<ScrollView, LinearLayout> {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(24), dp(22), dp(20))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        scroll.addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return scroll to column
    }

    private fun header(column: LinearLayout, number: Int, name: String, title: String, subtitle: String) {
        val kicker = SpannableString("\u25CF  0$number / 05   ${name.uppercase()}")
        kicker.setSpan(ForegroundColorSpan(accent()), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        column.addView(TextView(this).apply {
            text = kicker
            textSize = 11f
            typeface = MONO_BOLD
            letterSpacing = 0.14f
            setTextColor(SECONDARY)
        })
        column.addView(TextView(this).apply {
            text = title
            textSize = 30f
            typeface = LIGHT
            setTextColor(INK)
            setLineSpacing(0f, 0.95f)
        }, marginParams(top = 12))
        column.addView(makeBody(subtitle), marginParams(top = 8))
    }

    private fun accent(): Int {
        val color = prefs.getInt(IslandConstants.KEY_ACCENT, IslandAppearance.DEFAULT_ACCENT)
        return if (IslandAppearance.readableOnBlack(color)) color else IslandAppearance.DEFAULT_ACCENT
    }

    // --- 0. Welcome ---

    private fun buildWelcome(): ScrollView {
        val (scroll, column) = scaffold()
        val hero = DotTextView(this).apply {
            text = "HELLO"
            dotColor = INK
        }
        column.addView(hero, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        column.addView(TextView(this).apply {
            text = "A dynamic island for your Nothing phone."
            textSize = 30f
            typeface = LIGHT
            setTextColor(INK)
            setLineSpacing(0f, 0.95f)
        }, marginParams(top = 22))
        column.addView(makeBody("Music, calls, timers and charging, live around the camera. Let's set it up the way you like it."), marginParams(top = 10))
        val facts = listOf(
            "Everything stays on this phone. The app has no internet permission.",
            "About a minute. You only turn on what you want.",
            "Every choice can be changed later in the app."
        )
        for ((i, fact) in facts.withIndex()) {
            column.addView(factRow(fact), marginParams(top = if (i == 0) 26 else 12))
        }
        return scroll
    }

    private fun factRow(text: String): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        row.addView(TextView(this).apply {
            this.text = "\u25CF"
            textSize = 10f
            setTextColor(accent())
            setPadding(0, dp(4), dp(12), 0)
        })
        row.addView(TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(Color.rgb(200, 200, 200))
            setLineSpacing(dp(2).toFloat(), 1f)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    // --- 1. Look ---

    private fun buildLook(): ScrollView {
        val (scroll, column) = scaffold()
        header(column, 1, "Look", "Choose your look.", "Watch the island above change as you pick.")
        styleButtons.clear()
        swatches.clear()

        column.addView(sectionLabel("Style"), marginParams(top = 22))
        val segment = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = outlinedBackground(Color.TRANSPARENT, LINE, dp(14).toFloat())
        }
        for ((style, name) in listOf(IslandStyle.DOT to "Dot matrix", IslandStyle.CLEAN to "Clean")) {
            val button = TextView(this).apply {
                text = name.uppercase()
                textSize = 11f
                typeface = MONO_BOLD
                letterSpacing = 0.08f
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(12), dp(8), dp(12))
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
        column.addView(segment, marginParams(top = 8))
        refreshStyleButtons()

        column.addView(sectionLabel("Accent"), marginParams(top = 22))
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
            swatchRow.addView(cell, LinearLayout.LayoutParams(0, dp(42), 1f))
        }
        column.addView(swatchRow, marginParams(top = 8))
        refreshSwatches()

        column.addView(
            switchRow("Tint music with the cover", IslandConstants.KEY_ART_TINT, true,
                "The music card takes its colour from the cover art.") { refreshPreview() },
            marginParams(top = 24)
        )
        column.addView(
            switchRow("Match phone corners", IslandConstants.KEY_MATCH_CORNERS, true,
                "Uses your screen's own corner radius.") { refreshPreview() },
            marginParams(top = 18)
        )
        return scroll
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
            val disc = GradientDrawable()
            disc.shape = GradientDrawable.OVAL
            disc.setColor(swatchColor)
            disc.setStroke(dp(2), if (selected) Color.WHITE else BG)
            swatch.background = disc
            val bright = Color.red(swatchColor) * 0.299f + Color.green(swatchColor) * 0.587f + Color.blue(swatchColor) * 0.114f > 150f
            swatch.setTextColor(if (bright) Color.BLACK else Color.WHITE)
            swatch.text = if (selected) "\u2713" else ""
        }
    }

    // --- 2. Features ---

    private fun buildFeatures(): ScrollView {
        val (scroll, column) = scaffold()
        header(column, 2, "Features", "What should it do?", "Tap to turn things on or off. The island above shows each one.")
        tiles.clear()
        var row: LinearLayout? = null
        for ((i, feature) in features.withIndex()) {
            if (i % 2 == 0) {
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                column.addView(row, marginParams(top = if (i == 0) 22 else 10))
            }
            val tile = buildTile(feature)
            tiles.add(feature to tile)
            val params = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            if (i % 2 == 1) params.leftMargin = dp(10)
            row?.addView(tile.root, params)
            refreshTile(feature, tile)
        }
        column.addView(makeHint("You can change all of this later in the app."), marginParams(top = 18))
        return scroll
    }

    private fun buildTile(feature: Feature): TileViews {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            isClickable = true
            isFocusable = true
        }
        val title = TextView(this).apply {
            textSize = 11f
            typeface = MONO_BOLD
            letterSpacing = 0.1f
        }
        val line = TextView(this).apply {
            textSize = 12f
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        root.addView(title)
        root.addView(line, marginParams(top = 6))
        val views = TileViews(root, title, line)
        root.setOnClickListener {
            val next = !featureOn(feature)
            val editor = prefs.edit()
            for (key in feature.keys) editor.putBoolean(key, next)
            editor.apply()
            refreshTile(feature, views)
            if (next) showScene(feature.scene)
        }
        return views
    }

    private fun featureOn(feature: Feature): Boolean = prefs.getBoolean(feature.keys[0], feature.default)

    private fun refreshTile(feature: Feature, views: TileViews) {
        val on = featureOn(feature)
        views.title.text = (if (on) "\u25CF  " else "\u25CB  ") + feature.title.uppercase()
        views.line.text = feature.line
        views.title.setTextColor(if (on) Color.BLACK else INK)
        views.line.setTextColor(if (on) Color.rgb(70, 70, 70) else MUTED)
        views.root.background = if (on) roundedBackground(Color.WHITE, dp(18).toFloat())
        else outlinedBackground(CARD, LINE, dp(18).toFloat())
    }

    // --- 3. Privacy ---

    private fun buildPrivacy(): ScrollView {
        val (scroll, column) = scaffold()
        header(column, 3, "Privacy", "What may it show?", "Notification cards can show just the app, or the sender and the text too.")
        privacyCards.clear()
        val options = listOf(
            false to ("PRIVATE  \u00B7  RECOMMENDED" to "Only the app name appears. Titles, message text and caller names are never even read."),
            true to ("SHOW DETAILS" to "The sender and the text appear in the island. They are held in memory only, never saved or sent anywhere.")
        )
        for ((index, option) in options.withIndex()) {
            val (reveal, texts) = option
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(16), dp(16), dp(16))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    prefs.edit().putBoolean(IslandConstants.KEY_SHOW_NOTIFICATION_CONTENT, reveal).apply()
                    // Moving a notification away would hide the message itself, so it only goes with details.
                    if (!reveal) moveSwitch?.isChecked = false
                    refreshPrivacyCards()
                    refreshPreview()
                }
            }
            card.addView(TextView(this).apply {
                text = texts.first
                textSize = 11f
                typeface = MONO_BOLD
                letterSpacing = 0.1f
                tag = "title"
            })
            card.addView(TextView(this).apply {
                text = texts.second
                textSize = 13f
                setLineSpacing(dp(2).toFloat(), 1f)
                tag = "body"
            }, marginParams(top = 6))
            privacyCards.add(reveal to card)
            column.addView(card, marginParams(top = if (index == 0) 22 else 10))
        }
        refreshPrivacyCards()

        val move = switchRow(
            "Move notifications into the island", IslandConstants.KEY_REPLACE_SYSTEM, false,
            "Removes the normal notification once the island shows it, so you never get it twice. " +
                "Needs Show details, so you can still read it. Alarms, calls, music, navigation and ongoing notifications are never touched."
        ) { checked ->
            if (checked && !prefs.getBoolean(IslandConstants.KEY_SHOW_NOTIFICATION_CONTENT, false)) {
                prefs.edit().putBoolean(IslandConstants.KEY_SHOW_NOTIFICATION_CONTENT, true).apply()
                refreshPrivacyCards()
                refreshPreview()
                Toast.makeText(this, "Show details is on too, so you can still read the message.", Toast.LENGTH_LONG).show()
            }
        }
        moveSwitch = move.getChildAt(0) as? Switch
        column.addView(move, marginParams(top = 22))

        column.addView(sectionLabel("Always true"), marginParams(top = 26))
        val facts = listOf(
            "No internet permission, so nothing can leave the phone.",
            "No account, no analytics, no ads.",
            "The calendar is read-only, and only the next event is used."
        )
        for ((i, fact) in facts.withIndex()) column.addView(factRow(fact), marginParams(top = if (i == 0) 12 else 8))
        return scroll
    }

    private fun refreshPrivacyCards() {
        val revealing = prefs.getBoolean(IslandConstants.KEY_SHOW_NOTIFICATION_CONTENT, false)
        for ((reveal, card) in privacyCards) {
            val selected = reveal == revealing
            card.background = if (selected) roundedBackground(Color.WHITE, dp(18).toFloat())
            else outlinedBackground(CARD, LINE, dp(18).toFloat())
            (card.findViewWithTag<TextView>("title"))?.setTextColor(if (selected) Color.BLACK else INK)
            (card.findViewWithTag<TextView>("body"))?.setTextColor(if (selected) Color.rgb(70, 70, 70) else MUTED)
        }
    }

    // --- 4. Permissions ---

    private fun on(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)

    private fun buildRows(): List<PermissionRow> {
        val needsAccess = on(IslandConstants.KEY_MEDIA_ENABLED, true) || on(IslandConstants.KEY_CALLS_ENABLED, true) ||
            on(IslandConstants.KEY_PREVIEWS_ENABLED, false) || on(IslandConstants.KEY_LIVE_ACTIVITIES, true)
        val rows = ArrayList<PermissionRow>()
        rows.add(PermissionRow(
            "post", "Show the status notice", "Android asks for this so the island can keep running.",
            Build.VERSION.SDK_INT >= 33,
            { hasPermission(Manifest.permission.POST_NOTIFICATIONS) },
            { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_RUNTIME) }
        ))
        rows.add(PermissionRow(
            "calls", "Answer and end calls", "Answer, Decline and Hang up act on the call itself.",
            on(IslandConstants.KEY_CALLS_ENABLED, true) && on(IslandConstants.KEY_DIRECT_CALLS, true),
            { hasPermission(Manifest.permission.ANSWER_PHONE_CALLS) },
            { requestPermissions(arrayOf(Manifest.permission.ANSWER_PHONE_CALLS), REQUEST_RUNTIME) }
        ))
        rows.add(PermissionRow(
            "calendar", "Next calendar event", "Read-only. One line on the home card, never stored.",
            on(IslandConstants.KEY_AGENDA, true),
            { hasPermission(Manifest.permission.READ_CALENDAR) },
            { requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), REQUEST_RUNTIME) }
        ))
        rows.add(PermissionRow(
            "bluetooth", "Headphone battery", "Shows the battery level your headset reports.",
            Build.VERSION.SDK_INT >= 31 && on(IslandConstants.KEY_HEADPHONES_ENABLED, true),
            { HeadphoneMonitor.hasBluetoothPermission(this) },
            { if (Build.VERSION.SDK_INT >= 31) requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQUEST_RUNTIME) }
        ))
        rows.add(PermissionRow(
            "overlay", "Display over other apps", "Lets the island draw above your apps. This one is required.",
            true,
            { Settings.canDrawOverlays(this) },
            { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
        ))
        rows.add(PermissionRow(
            "access", "Notification access", "How the island sees music, calls, timers and notifications.",
            needsAccess,
            { IslandLaunch.hasNotificationAccess(this) },
            { openSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, "Open Android Settings and find Notification access.") }
        ))
        rows.add(PermissionRow(
            "dnd", "Do Not Disturb control", "Adds a Focus button to the home card.",
            on(IslandConstants.KEY_QUICK_ACTIONS, true),
            { hasPolicyAccess() },
            { openSettings(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS, "Open Android Settings and search for Do Not Disturb access.", "Find Nothing Island in the list and switch it on.") }
        ))
        rows.add(PermissionRow(
            "battery", "Stay alive in the background", "Stops Android from putting the island to sleep.",
            true,
            { ignoringBatteryOptimizations() },
            { requestIgnoreBatteryOptimizations() }
        ))
        rows.add(PermissionRow(
            "cover", "Cover the status bar", "Recommended. Turn on Accessibility so the island sits over the status icons and works on the lock screen. It cannot read your screen.",
            true,
            { IslandAccessibilityService.instance != null },
            { openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS, "Open Android Settings, then Accessibility.", "Find Nothing Island in the list and switch it on.") }
        ))
        return rows
    }

    private fun buildAccess(): ScrollView {
        val (scroll, column) = scaffold()
        header(column, 4, "Allow", "Only what you picked.", "Each permission is explained, and every one stays on this phone.")
        permissionRows.clear()
        permissionRows.addAll(buildRows())
        var shown = 0
        for (row in permissionRows) {
            if (!row.needed) continue
            column.addView(permissionRowView(row), marginParams(top = if (shown == 0) 20 else 10))
            shown++
        }
        val all = TextView(this).apply {
            text = "ALLOW EVERYTHING ABOVE"
            textSize = 12f
            typeface = MONO_BOLD
            letterSpacing = 0.1f
            gravity = Gravity.CENTER
            setTextColor(INK)
            setPadding(dp(15), dp(15), dp(15), dp(15))
            background = outlinedBackground(Color.TRANSPARENT, LINE, dp(16).toFloat())
            isClickable = true
            isFocusable = true
            setOnClickListener { startChain() }
        }
        column.addView(all, marginParams(top = 18))
        column.addView(
            makeHint("If a switch is greyed out on a sideloaded app: open App info, tap the three dots, choose Allow restricted settings, then try again."),
            marginParams(top = 14)
        )
        column.addView(TextView(this).apply {
            text = "OPEN APP INFO"
            textSize = 11f
            typeface = MONO_BOLD
            letterSpacing = 0.1f
            setTextColor(SECONDARY)
            setPadding(0, dp(8), 0, dp(8))
            isClickable = true
            setOnClickListener {
                openSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "Open Android Settings, then Apps.", uri = Uri.parse("package:$packageName"))
            }
        }, marginParams(top = 6))
        refreshPermissionRows()
        return scroll
    }

    private fun permissionRowView(row: PermissionRow): View {
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(14), dp(14))
            background = outlinedBackground(CARD, LINE, dp(18).toFloat())
            isClickable = true
            isFocusable = true
            setOnClickListener { if (!row.granted()) row.request() }
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(makeLabel(row.title))
        texts.addView(makeHint(row.why), marginParams(top = 3))
        line.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val pill = TextView(this).apply {
            textSize = 11f
            typeface = MONO_BOLD
            letterSpacing = 0.08f
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(9), dp(14), dp(9))
        }
        row.pill = pill
        val pillParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        pillParams.leftMargin = dp(12)
        line.addView(pill, pillParams)
        return line
    }

    private fun refreshPermissionRows() {
        for (row in permissionRows) {
            val pill = row.pill ?: continue
            val granted = row.granted()
            pill.text = if (granted) "ON" else "ALLOW"
            pill.setTextColor(if (granted) INK else Color.BLACK)
            pill.background = if (granted) outlinedBackground(Color.TRANSPARENT, LINE, dp(14).toFloat())
            else roundedBackground(Color.WHITE, dp(14).toFloat())
        }
    }

    private fun startChain() {
        chain = true
        tried.clear()
        chainNext()
    }

    /**
     * Walks through the permissions that were picked and are not yet allowed, one system screen at
     * a time. Each is tried once, so refusing something never loops. It carries on from onResume
     * when you come back.
     */
    private fun chainNext() {
        for (row in permissionRows) {
            if (!row.needed || row.granted()) continue
            if (!tried.add(row.id)) continue
            row.request()
            return
        }
        chain = false
        refreshPermissionRows()
        Toast.makeText(this, "Done. Anything still marked ALLOW was skipped.", Toast.LENGTH_LONG).show()
    }

    // --- 5. Finish ---

    private fun buildFinish(): ScrollView {
        val (scroll, column) = scaffold()
        header(column, 5, "Ready", "That's your island.", "Pull down from the camera, or touch and hold it, to open the card.")
        val hero = DotTextView(this).apply {
            text = "READY"
            dotColor = accent()
        }
        column.addView(hero, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(22) })

        val chosen = features.filter { featureOn(it) }.joinToString("  \u00B7  ") { it.title.uppercase() }
        column.addView(sectionLabel("You chose"), marginParams(top = 24))
        column.addView(TextView(this).apply {
            text = if (chosen.isEmpty()) "Nothing yet. You can switch things on in the app." else chosen
            textSize = 12f
            typeface = MONO
            letterSpacing = 0.06f
            setTextColor(Color.rgb(200, 200, 200))
            setLineSpacing(dp(3).toFloat(), 1f)
        }, marginParams(top = 8))

        val measured = prefs.contains(IslandConstants.KEY_CUTOUT_CENTER_Y_DP)
        column.addView(sectionLabel("Camera"), marginParams(top = 22))
        column.addView(makeBody(
            if (measured) "Found it. The island is centred on your camera automatically."
            else "Android did not report the camera position, so a safe default is used. You can fine-tune it in the app."
        ), marginParams(top = 8))

        if (!Settings.canDrawOverlays(this)) {
            column.addView(makeBody("Display over other apps is still off. Start will ask for it."), marginParams(top = 12))
        }

        column.addView(
            switchRow("Start after the phone restarts", IslandConstants.KEY_START_ON_BOOT, true,
                "So the island is always there. Needs the overlay permission."),
            marginParams(top = 24)
        )
        return scroll
    }

    private fun finishSetup() {
        // Centre the pill on the camera that was just measured.
        storeCutout()
        if (prefs.contains(IslandConstants.KEY_CUTOUT_CENTER_Y_DP)) {
            val centerY = prefs.getFloat(IslandConstants.KEY_CUTOUT_CENTER_Y_DP, 0f)
            val height = prefs.getFloat(IslandConstants.KEY_CUTOUT_HEIGHT_DP, IslandConstants.DEFAULT_CUTOUT_HEIGHT_DP)
            val offset = IslandGeometry.topOffsetDp(centerY, IslandGeometry.pillHeightDp(height))
            prefs.edit()
                .putInt(IslandConstants.KEY_TOP_OFFSET, offset)
                .putBoolean(IslandConstants.KEY_ALIGNED_V4, true)
                .apply()
        }
        prefs.edit()
            .putBoolean(IslandConstants.KEY_ONBOARDED, true)
            .putLong(IslandConstants.KEY_PERMISSION_TICK, System.currentTimeMillis())
            .apply()

        if (!Settings.canDrawOverlays(this)) {
            pendingStart = true
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            Toast.makeText(this, "Allow Display over other apps, then return here.", Toast.LENGTH_LONG).show()
            return
        }
        try {
            // The demo run starts the island and plays a short card, so the first thing you see is it working.
            startForegroundService(Intent(this, IslandService::class.java).setAction(IslandService.ACTION_DEMO))
        } catch (ignored: Exception) {
            Toast.makeText(this, "Android could not start the island. Press Start island in the app.", Toast.LENGTH_LONG).show()
        }
        leave()
    }

    private fun leave() {
        if (!replay) startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    // ---------------------------------------------------------------------------------------
    // Cut-out and system helpers
    // ---------------------------------------------------------------------------------------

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

    private fun hasPermission(permission: String): Boolean =
        checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun hasPolicyAccess(): Boolean =
        (getSystemService(NOTIFICATION_SERVICE) as? NotificationManager)?.isNotificationPolicyAccessGranted == true

    private fun ignoringBatteryOptimizations(): Boolean =
        (getSystemService(POWER_SERVICE) as? PowerManager)?.isIgnoringBatteryOptimizations(packageName) == true

    private fun requestIgnoreBatteryOptimizations() {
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

    private fun openSettings(action: String, failure: String, hint: String? = null, uri: Uri? = null) {
        if (hint != null) Toast.makeText(this, hint, Toast.LENGTH_LONG).show()
        try {
            val intent = Intent(action)
            if (uri != null) intent.data = uri
            startActivity(intent)
        } catch (ignored: Exception) {
            Toast.makeText(this, failure, Toast.LENGTH_LONG).show()
        }
    }

    // ---------------------------------------------------------------------------------------
    // Building blocks
    // ---------------------------------------------------------------------------------------

    private fun sectionLabel(text: String): TextView {
        val spannable = SpannableString("\u25CF  " + text.uppercase())
        spannable.setSpan(ForegroundColorSpan(accent()), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return TextView(this).apply {
            this.text = spannable
            textSize = 11f
            typeface = MONO_BOLD
            letterSpacing = 0.14f
            setTextColor(SECONDARY)
        }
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

    private fun makeBody(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 15f
        setTextColor(SECONDARY)
        setLineSpacing(dp(3).toFloat(), 1f)
    }

    /** A labelled switch with a muted hint under it, stored under [key]. */
    private fun switchRow(
        label: String,
        key: String,
        default: Boolean,
        hint: String,
        onChanged: (Boolean) -> Unit = {}
    ): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(Switch(this).apply {
            text = label
            textSize = 15f
            typeface = MEDIUM
            setTextColor(INK)
            isChecked = prefs.getBoolean(key, default)
            thumbTintList = SWITCH_THUMB
            trackTintList = SWITCH_TRACK
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(key, checked).apply()
                onChanged(checked)
            }
        })
        box.addView(makeHint(hint), marginParams(top = 4))
        return box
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
        /** Pass true to run the guide again from the settings screen. It then returns there. */
        const val EXTRA_REPLAY = "replay"

        private const val STATE_PAGE = "onboarding_page"
        private const val STATE_PENDING_START = "onboarding_pending_start"
        private const val REQUEST_RUNTIME = 4301

        private const val PAGE_WELCOME = 0
        private const val PAGE_LOOK = 1
        private const val PAGE_FEATURES = 2
        private const val PAGE_PRIVACY = 3
        private const val PAGE_ACCESS = 4
        private const val PAGE_FINISH = 5
        private const val PAGE_COUNT = 6

        private const val SCENE_HOME = 0
        private const val SCENE_MUSIC = 1
        private const val SCENE_CALL = 2
        private const val SCENE_CHARGING = 3
        private const val SCENE_ALERT = 4

        private const val PREVIEW_HEIGHT_DP = 236

        private val BG = Color.rgb(0, 0, 0)
        private val CARD = Color.rgb(10, 10, 10)
        private val LINE = Color.rgb(46, 46, 46)
        private val INK = Color.rgb(255, 255, 255)
        private val SECONDARY = Color.rgb(160, 160, 160)
        private val MUTED = Color.rgb(116, 116, 116)
        private val LIGHT: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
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
