package com.nothingisland.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.drawable.Icon
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import kotlin.math.roundToInt

class IslandService : Service() {
    private val preferences by lazy {
        getSharedPreferences(IslandConstants.PREFS_NAME, Context.MODE_PRIVATE)
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    private var windowManager: WindowManager? = null
    private var islandView: IslandPillView? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var morphAnimator: ValueAnimator? = null

    private var expanded = false
    private var landscape = false
    private var batteryPercent = -1
    private var charging = false
    private var previousChargingState: Boolean? = null
    private var lowBatteryTier = Int.MAX_VALUE
    private var batteryReceiverRegistered = false

    private var latestEvent: IslandEvent? = null
    private var latestMedia: MediaInfo? = null
    private var latestCall: CallInfo? = null
    private var latestLive: LiveInfo? = null

    /** Ends the preview: clears the event (and its cached text) and folds the island back. */
    private val eventExpiryRunnable = Runnable { dropEvent(collapse = true) }

    /** Folds a manually expanded island away so it never sits over content forever. */
    private val idleCollapseRunnable = Runnable { setExpanded(false) }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_BATTERY_CHANGED) {
                updateBattery(intent)
            }
        }
    }

    // The framework holds listeners weakly, so this must stay referenced by a field.
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            IslandConstants.KEY_TOP_OFFSET -> updatePosition()
            IslandConstants.KEY_MEDIA_ENABLED, IslandConstants.KEY_CALLS_ENABLED,
            IslandConstants.KEY_LIVE_ACTIVITIES ->
                IslandNotificationListener.requestMediaSync()
            IslandConstants.KEY_COVER_MODE -> rebuildOverlay()
            IslandConstants.KEY_LIVE_WINGS,
            IslandConstants.KEY_CUTOUT_WIDTH_DP,
            IslandConstants.KEY_CUTOUT_HEIGHT_DP -> applyGeometry()
            else -> Unit
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        createNotificationChannel()

        // Start from a clean slate; anything cached by an earlier run is stale.
        IslandBus.clear()
        latestMedia = IslandBus.latestMedia
        latestCall = IslandBus.latestCall
        latestLive = IslandBus.latestLive

        IslandBus.observer = { event ->
            if (event != null) {
                showEvent(event)
            } else if (latestEvent?.kind == IslandKind.NOTIFICATION) {
                // The notification was dismissed, or a privacy setting changed.
                dropEvent(collapse = true)
            }
        }
        IslandBus.mediaObserver = { media ->
            latestMedia = media
            render()
        }
        IslandBus.callObserver = { call -> onCall(call) }
        IslandBus.liveObserver = { live ->
            latestLive = live
            render()
        }
        IslandBus.coverObserver = { rebuildOverlay() }
        IslandBus.historyObserver = { render() }
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener)

        val batteryFilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(batteryReceiver, batteryFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(batteryReceiver, batteryFilter)
        }
        batteryReceiverRegistered = true

        val initialBattery = registerReceiver(null, batteryFilter)
        if (initialBattery != null) updateBattery(initialBattery)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action

        if (action == ACTION_STOP) {
            shutDown(startId)
            return START_NOT_STICKY
        }

        // Only an explicit Start / Demo may create the overlay from a cold service. Anything
        // else (a null intent, a stale command) must never resurrect a stopped island.
        if (action != ACTION_START && action != ACTION_DEMO) {
            if (islandView == null) shutDown(startId)
            return START_NOT_STICKY
        }

        // The app starts this service with startForegroundService(), which obliges us to call
        // startForeground() within a few seconds NO MATTER WHAT happens next. Doing it first,
        // before any early exit, is what prevents a ForegroundServiceDidNotStartInTimeException
        // crash when the overlay permission has just been revoked.
        if (!enterForeground()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (!Settings.canDrawOverlays(this)) {
            shutDown(startId)
            return START_NOT_STICKY
        }
        if (islandView == null && !addIslandOverlay()) {
            shutDown(startId)
            return START_NOT_STICKY
        }

        if (action == ACTION_DEMO) showDemo()
        render()
        // An overlay is user-started and should be restarted deliberately after process death.
        return START_NOT_STICKY
    }

    private fun shutDown(startId: Int) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    private fun enterForeground(): Boolean = try {
        startAsForegroundService()
        true
    } catch (ignored: RuntimeException) {
        // Foreground-service restrictions should fail closed, not crash-loop.
        false
    }

    private fun startAsForegroundService() {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, IslandService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_island_notification),
            "Stop",
            stopIntent
        ).build()

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_island_notification)
            .setContentTitle("Nothing Island is active")
            .setContentText("Tap to adjust the island or stop it.")
            .setContentIntent(openAppIntent)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setShowWhen(false)
            .setOngoing(true)
            .addAction(stopAction)
        if (Build.VERSION.SDK_INT >= 31) {
            // Android 12 otherwise delays the status notification by ~10 seconds.
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        val notification = builder.build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    // ---------------------------------------------------------------------------------------
    // Overlay window
    // ---------------------------------------------------------------------------------------

    /**
     * Cover mode is on when the user asked for it and Android has the accessibility service
     * running. Otherwise the island is a normal overlay.
     */
    private fun coverService(): IslandAccessibilityService? =
        if (preferences.getBoolean(IslandConstants.KEY_COVER_MODE, true)) {
            IslandAccessibilityService.instance
        } else {
            null
        }

    private fun addIslandOverlay(): Boolean {
        val cover = coverService()
        if (cover != null && addOverlayWindow(cover)) return true
        // Cover mode is unavailable or failed: fall back to the normal overlay.
        return addOverlayWindow(null)
    }

    private fun addOverlayWindow(cover: IslandAccessibilityService?): Boolean {
        val manager: WindowManager = if (cover != null) {
            cover.getSystemService(WINDOW_SERVICE) as? WindowManager ?: return false
        } else {
            getSystemService(WINDOW_SERVICE) as? WindowManager ?: return false
        }
        val covering = cover != null
        val pill = IslandPillView(this)
        pill.setCoverMode(covering)
        pill.contentDescription =
            "Nothing Island. Tap to expand or collapse. Swipe down to expand, swipe up to collapse. " +
                "Long-press to dismiss the current preview."
        pill.onToggle = { toggleExpanded() }
        pill.onExpand = { expandFromGesture() }
        pill.onCollapse = { collapseFromGesture() }
        pill.onDismiss = { clearPreview() }
        pill.onInteraction = { scheduleIdleCollapse() }
        pill.onAction = { action -> handleAction(action) }
        pill.onOpenNotification = { event -> openRecent(event) }
        pill.setGeometry(
            IslandGeometry.pillWidthDp(
                preferences.getFloat(IslandConstants.KEY_CUTOUT_WIDTH_DP, IslandConstants.DEFAULT_CUTOUT_WIDTH_DP),
                covering
            ),
            IslandGeometry.pillHeightDp(
                preferences.getFloat(IslandConstants.KEY_CUTOUT_HEIGHT_DP, IslandConstants.DEFAULT_CUTOUT_HEIGHT_DP)
            )
        )
        pill.wingsEnabled = preferences.getBoolean(IslandConstants.KEY_LIVE_WINGS, true)
        pill.setStatusBarHeight(statusBarBottomInWindowDp())
        pill.visibility = if (landscape) View.INVISIBLE else View.VISIBLE

        val params = WindowManager.LayoutParams(
            dp(pill.collapsedWindowWidthDp()),
            dp(pill.collapsedWindowHeightDp()),
            if (covering) {
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(preferences.getInt(
                IslandConstants.KEY_TOP_OFFSET,
                IslandConstants.DEFAULT_TOP_OFFSET_DP
            ))
            // ALWAYS only exists from API 30; older releases get SHORT_EDGES. Passing the newer
            // constant to API 28/29 hands the window manager a value it does not know.
            if (Build.VERSION.SDK_INT >= 30) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        try {
            manager.addView(pill, params)
        } catch (ignored: RuntimeException) {
            // BadTokenException (permission revoked) or SecurityException.
            return false
        }
        windowManager = manager
        islandView = pill
        windowParams = params
        IslandBus.setOverlayActive(true)
        IslandBus.islandVisible = !landscape
        IslandNotificationListener.requestMediaSync()
        render()
        return true
    }

    /**
     * Swaps between the normal overlay and cover mode, for example when the user flips the
     * switch or Android connects or disconnects the accessibility service.
     */
    private fun rebuildOverlay() {
        if (islandView == null) return
        val coverWanted = coverService() != null
        val coverNow = windowParams?.type == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        if (coverWanted == coverNow) return

        mainHandler.removeCallbacks(idleCollapseRunnable)
        morphAnimator?.cancel()
        expanded = false
        removeOverlayView()
        if (!addIslandOverlay()) stopSelf()
    }

    private fun removeOverlayView() {
        val manager = windowManager
        val view = islandView
        if (manager != null && view != null) {
            try {
                manager.removeView(view)
            } catch (ignored: RuntimeException) {
                // Already removed, for example when the accessibility service was switched off.
            }
        }
        islandView = null
        windowParams = null
    }

    private fun updatePosition() {
        val manager = windowManager ?: return
        val view = islandView ?: return
        val params = windowParams ?: return
        params.y = dp(preferences.getInt(
            IslandConstants.KEY_TOP_OFFSET,
            IslandConstants.DEFAULT_TOP_OFFSET_DP
        ))
        view.setStatusBarHeight(statusBarBottomInWindowDp())
        fitWindow()
        try {
            manager.updateViewLayout(view, params)
        } catch (ignored: RuntimeException) {
            // The next service start will recreate the overlay if Android has removed it.
        }
    }

    /**
     * Where the status bar ends, measured from the top of our window. Android draws the status
     * bar above every overlay, so nothing inside that band can be touched. The pill reaches past
     * it and the part below is the tappable handle.
     */
    private fun statusBarBottomInWindowDp(): Float {
        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val barPx = if (resId > 0) resources.getDimensionPixelSize(resId) else 0
        val barDp = if (barPx > 0) barPx / resources.displayMetrics.density else DEFAULT_STATUS_BAR_DP
        val offsetDp = preferences.getInt(
            IslandConstants.KEY_TOP_OFFSET,
            IslandConstants.DEFAULT_TOP_OFFSET_DP
        )
        return (barDp - offsetDp).coerceAtLeast(0f)
    }

    /** Re-reads the measured camera size and the wings switch, then refits the window. */
    private fun applyGeometry() {
        val view = islandView ?: return
        view.setGeometry(
            IslandGeometry.pillWidthDp(
                preferences.getFloat(IslandConstants.KEY_CUTOUT_WIDTH_DP, IslandConstants.DEFAULT_CUTOUT_WIDTH_DP),
                windowParams?.type == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            ),
            IslandGeometry.pillHeightDp(
                preferences.getFloat(IslandConstants.KEY_CUTOUT_HEIGHT_DP, IslandConstants.DEFAULT_CUTOUT_HEIGHT_DP)
            )
        )
        view.wingsEnabled = preferences.getBoolean(IslandConstants.KEY_LIVE_WINGS, true)
        render()
    }

    /** The camera is on the side in landscape, so a top-centre pill would sit over content. */
    private fun applyOrientation(isLandscape: Boolean) {
        landscape = isLandscape
        IslandBus.islandVisible = !isLandscape && islandView != null
        val view = islandView ?: return
        view.visibility = if (isLandscape) View.INVISIBLE else View.VISIBLE
        render()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyOrientation(newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE)
    }

    private fun applyWindowSize(forExpanded: Boolean) {
        val manager = windowManager ?: return
        val view = islandView ?: return
        val params = windowParams ?: return
        val width: Int
        val height: Int
        if (forExpanded) {
            width = dp(view.expandedWidthDp() + 2 * IslandPillView.WINDOW_MARGIN_X_DP)
            height = dp(view.expandedHeightDp() + IslandPillView.WINDOW_MARGIN_Y_DP)
        } else {
            width = dp(view.collapsedWindowWidthDp())
            height = dp(view.collapsedWindowHeightDp())
        }
        if (params.width == width && params.height == height) return
        params.width = width
        params.height = height
        try {
            manager.updateViewLayout(view, params)
        } catch (ignored: RuntimeException) {
            // Overlay already removed by the window manager.
        }
    }

    /**
     * Keeps the window exactly as large as the pill needs. It never shrinks the window while a
     * fold-away is still playing; the end of that animation does it.
     */
    private fun fitWindow() {
        val view = islandView ?: return
        if (expanded) {
            applyWindowSize(forExpanded = true)
        } else if (view.expandProgress <= 0.001f) {
            applyWindowSize(forExpanded = false)
        }
    }

    // ---------------------------------------------------------------------------------------
    // Expand / collapse
    // ---------------------------------------------------------------------------------------

    private fun setExpanded(value: Boolean) {
        val view = islandView ?: return
        if (expanded == value) {
            render()
            return
        }
        expanded = value
        render()

        morphAnimator?.cancel()
        // Grow the window first so the card has room; shrink it only after the fold-away ends.
        if (value) applyWindowSize(forExpanded = true)

        val animator = ValueAnimator.ofFloat(view.expandProgress, if (value) 1f else 0f)
        animator.duration = if (value) EXPAND_DURATION_MS else COLLAPSE_DURATION_MS
        animator.interpolator = if (value) OvershootInterpolator(0.8f) else DecelerateInterpolator(1.5f)
        animator.addUpdateListener { a -> view.setExpandProgress(a.animatedValue as Float) }
        animator.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false

            override fun onAnimationCancel(animation: Animator) {
                cancelled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (!cancelled && !expanded) applyWindowSize(forExpanded = false)
            }
        })
        morphAnimator = animator
        animator.start()
    }

    private fun toggleExpanded() {
        islandView?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        if (expanded) {
            mainHandler.removeCallbacks(idleCollapseRunnable)
            setExpanded(false)
        } else {
            setExpanded(true)
            scheduleIdleCollapse()
        }
    }

    private fun expandFromGesture() {
        if (expanded) return
        islandView?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        setExpanded(true)
        scheduleIdleCollapse()
    }

    private fun collapseFromGesture() {
        if (!expanded) return
        islandView?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        mainHandler.removeCallbacks(idleCollapseRunnable)
        setExpanded(false)
    }

    /**
     * Manual expansion has no event to time it out, so it gets its own idle timer. It is not
     * used while a preview is showing (the preview's own privacy timeout is already running and
     * is deliberately independent of taps) or while a call is ringing.
     */
    private fun scheduleIdleCollapse() {
        mainHandler.removeCallbacks(idleCollapseRunnable)
        if (expanded && latestEvent == null && latestCall?.state != CallState.INCOMING) {
            mainHandler.postDelayed(idleCollapseRunnable, IDLE_COLLAPSE_DELAY_MS)
        }
    }

    private fun collapseAfterAction() {
        mainHandler.removeCallbacks(idleCollapseRunnable)
        setExpanded(false)
    }

    // ---------------------------------------------------------------------------------------
    // Events
    // ---------------------------------------------------------------------------------------

    private fun showEvent(event: IslandEvent) {
        latestEvent = event
        mainHandler.removeCallbacks(idleCollapseRunnable)
        mainHandler.removeCallbacks(eventExpiryRunnable)
        mainHandler.postDelayed(eventExpiryRunnable, EVENT_DURATION_MS)
        render()
        setExpanded(true)
    }

    /** Remove the current event from the island and from the in-memory bus. */
    private fun dropEvent(collapse: Boolean) {
        val event = latestEvent
        latestEvent = null
        mainHandler.removeCallbacks(eventExpiryRunnable)
        // Identity-based, so a newer notification that just arrived is never erased.
        if (event != null) IslandBus.clearIf(event)
        render()
        // A ringing call keeps the card open until it is answered or declined.
        val ringing = latestCall?.state == CallState.INCOMING
        if (collapse && !ringing) setExpanded(false)
    }

    private fun clearPreview() {
        mainHandler.removeCallbacks(idleCollapseRunnable)
        dropEvent(collapse = true)
        // Only the preview goes; the recent-notifications list is cleared with its own button.
        IslandBus.clear(includeHistory = false)
    }

    private fun showDemo() {
        showEvent(
            IslandEvent(
                kind = IslandKind.DEMO,
                appName = "MESSAGES",
                title = "Messages",
                body = "New notification"
            )
        )
    }

    // ---------------------------------------------------------------------------------------
    // Calls and card actions
    // ---------------------------------------------------------------------------------------

    private fun onCall(call: CallInfo?) {
        val previous = latestCall
        latestCall = call
        render()
        if (call == null) {
            if (previous != null && latestEvent == null) collapseAfterAction()
        } else if (call.state == CallState.INCOMING) {
            // Ringing: open the card with the Answer / Decline buttons and keep it open.
            mainHandler.removeCallbacks(idleCollapseRunnable)
            setExpanded(true)
        } else if (previous != null && previous.state == CallState.INCOMING) {
            // Answered: fold back into the wings, where the call timer keeps running.
            collapseAfterAction()
        }
    }

    private fun handleAction(action: PillAction) {
        val call = latestCall
        when (action) {
            PillAction.ANSWER -> IslandLaunch.fire(this, call?.answer)
            PillAction.DECLINE -> IslandLaunch.fire(this, call?.decline)
            PillAction.HANG_UP -> IslandLaunch.fire(this, call?.hangUp)
            PillAction.OPEN_CALL -> {
                IslandLaunch.fire(this, call?.open)
                collapseAfterAction()
            }
            PillAction.OPEN_EVENT -> {
                IslandLaunch.fire(this, latestEvent?.open)
                dropEvent(collapse = true)
            }
            PillAction.OPEN_PLAYER -> {
                IslandBus.mediaActions?.openPlayer()
                collapseAfterAction()
            }
            PillAction.CLEAR_HISTORY -> IslandBus.clearHistory()
            PillAction.OPEN_LIVE -> {
                IslandLaunch.fire(this, latestLive?.open)
                collapseAfterAction()
            }
        }
    }

    /** A row of the recent list was tapped: open that notification's app and drop the row. */
    private fun openRecent(event: IslandEvent) {
        IslandLaunch.fire(this, event.open)
        IslandBus.forgetHistory(event.notificationKey)
        collapseAfterAction()
    }

    /** Tells the user on the island itself why music or calls are not showing up. */
    private fun computeHint(): String {
        val wantsMedia = preferences.getBoolean(IslandConstants.KEY_MEDIA_ENABLED, true)
        val wantsCalls = preferences.getBoolean(IslandConstants.KEY_CALLS_ENABLED, true)
        if ((wantsMedia || wantsCalls) && !IslandLaunch.hasNotificationAccess(this)) {
            return "Notification access is off. Enable it in the app."
        }
        if (wantsMedia && latestMedia == null) return "Play music to control it here"
        return ""
    }

    private fun render() {
        val view = islandView ?: return
        view.setIslandState(
            event = latestEvent,
            media = latestMedia,
            call = latestCall,
            live = latestLive,
            batteryPercent = batteryPercent,
            charging = charging,
            hint = computeHint(),
            history = IslandBus.recent()
        )
        fitWindow()
    }

    // ---------------------------------------------------------------------------------------
    // Battery
    // ---------------------------------------------------------------------------------------

    private fun updateBattery(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        if (level >= 0) batteryPercent = ((level * 100f) / scale).roundToInt().coerceIn(0, 100)

        val status = intent.getIntExtra(
            BatteryManager.EXTRA_STATUS,
            BatteryManager.BATTERY_STATUS_UNKNOWN
        )
        val pluggedIn = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        charging = pluggedIn && (
            status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            )

        val wasCharging = previousChargingState
        previousChargingState = charging
        val current = latestEvent

        if (charging) {
            lowBatteryTier = Int.MAX_VALUE
            val powerBody = if (batteryPercent >= 0) "$batteryPercent%  ·  Power connected" else "Power connected"
            if (wasCharging == false && (current == null || current.kind == IslandKind.LOW_BATTERY)) {
                showEvent(IslandEvent(IslandKind.POWER, "POWER", "Charging", powerBody))
            }
        } else {
            if (current != null && current.kind == IslandKind.POWER) dropEvent(collapse = true)
            // The very first reading only primes the tier; it never announces.
            checkLowBattery(announce = wasCharging != null)
        }

        render()
    }

    /** Announce once each time the level falls into a new tier (20 %, 10 %, 5 %). */
    private fun checkLowBattery(announce: Boolean) {
        if (batteryPercent < 0) return
        val tier = when {
            batteryPercent <= 5 -> 5
            batteryPercent <= 10 -> 10
            batteryPercent <= 20 -> 20
            else -> Int.MAX_VALUE
        }
        if (tier == Int.MAX_VALUE) {
            lowBatteryTier = Int.MAX_VALUE
            return
        }
        if (tier >= lowBatteryTier) return
        lowBatteryTier = tier
        if (!announce) return
        if (!preferences.getBoolean(IslandConstants.KEY_LOW_BATTERY_ALERT, true)) return
        if (latestEvent != null) return
        showEvent(IslandEvent(IslandKind.LOW_BATTERY, "BATTERY", "Battery low", "$batteryPercent% remaining"))
    }

    // ---------------------------------------------------------------------------------------

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Nothing Island status",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows that the user-started island overlay is active."
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        morphAnimator?.cancel()
        preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        IslandBus.observer = null
        IslandBus.mediaObserver = null
        IslandBus.callObserver = null
        IslandBus.liveObserver = null
        IslandBus.coverObserver = null
        IslandBus.historyObserver = null
        // Also wipes any cached notification text, track info and call details.
        IslandBus.setOverlayActive(false)
        IslandNotificationListener.requestMediaSync()

        if (batteryReceiverRegistered) {
            try {
                unregisterReceiver(batteryReceiver)
            } catch (ignored: IllegalArgumentException) {
                // Already unregistered by the system.
            }
            batteryReceiverRegistered = false
        }

        removeOverlayView()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    companion object {
        const val ACTION_START = "com.nothingisland.app.action.START"
        const val ACTION_STOP = "com.nothingisland.app.action.STOP"
        const val ACTION_DEMO = "com.nothingisland.app.action.DEMO"

        private const val CHANNEL_ID = "nothing_island_service"
        private const val NOTIFICATION_ID = 7412
        private const val EVENT_DURATION_MS = 4_500L
        private const val IDLE_COLLAPSE_DELAY_MS = 8_000L
        private const val DEFAULT_STATUS_BAR_DP = 24f
        private const val EXPAND_DURATION_MS = 380L
        private const val COLLAPSE_DURATION_MS = 260L
    }
}
