package com.nothingisland.app

import android.Manifest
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
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.drawable.Icon
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.BatteryManager
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Build
import android.view.Display
import android.view.RoundedCorner
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.roundToInt

class IslandService : Service() {
    private val preferences by lazy {
        getSharedPreferences(IslandConstants.PREFS_NAME, Context.MODE_PRIVATE)
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    private var windowManager: WindowManager? = null

    // Two windows. REST is the collapsed pill: small, always visible, the touch target. STAGE is
    // wide and temporary: every motion is drawn there. See StageChoreographer for why.
    private var restView: IslandPillView? = null
    private var stageView: IslandPillView? = null
    private var restParams: WindowManager.LayoutParams? = null
    private var stageParams: WindowManager.LayoutParams? = null
    private var choreographer: StageChoreographer? = null
    private var restShouldShow = true
    private var stageShouldShow = false
    private var stageAwaitingFrame = false
    private var restAwaitingFrame = false
    private var restWingShown = 0f
    private var headphoneMonitor: HeadphoneMonitor? = null
    private var latestHeadphones: HeadphoneInfo? = null
    private var monitorInfo: HeadphoneInfo? = null
    private var chargeRemainingMs = -1L
    private var cornerDp = IslandLayout.CARD_RADIUS
    private var statusReceiverRegistered = false
    private var lastRingerMode = -1
    private var latestAgenda: AgendaInfo? = null
    @Volatile private var agendaAlive = true
    private var torchId: String? = null
    private var torchOn = false
    private var torchStartedHere = false
    private var torchRegistered = false
    private var lastFilter = -1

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

    /** Ringer-mode and Do Not Disturb changes, the way iOS announces its silent switch and Focus. */
    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                AudioManager.RINGER_MODE_CHANGED_ACTION -> onRingerChanged()
                NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> onFocusChanged()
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
            IslandConstants.KEY_HEADPHONES_ENABLED -> syncHeadphones()
            IslandConstants.KEY_MATCH_CORNERS, IslandConstants.KEY_CORNER_DP -> applyCornerRadius()
            IslandConstants.KEY_STYLE, IslandConstants.KEY_ACCENT, IslandConstants.KEY_ART_TINT,
            IslandConstants.KEY_CARD_WIDTH -> {
                applyAppearance()
                render()
            }
            IslandConstants.KEY_HEADPHONES_PERMISSION_TICK -> headphoneMonitor?.onPermissionChanged()
            IslandConstants.KEY_AGENDA, IslandConstants.KEY_PERMISSION_TICK -> {
                refreshAgenda()
                render()
            }
            IslandConstants.KEY_QUICK_ACTIONS -> render()
            IslandConstants.KEY_MEDIA_EXTRAS -> IslandNotificationListener.requestMediaSync()
            IslandConstants.KEY_HAPTICS -> render()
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

        val statusFilter = IntentFilter().apply {
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
        }
        lastRingerMode = (getSystemService(AUDIO_SERVICE) as? AudioManager)?.ringerMode ?: -1
        lastFilter = (getSystemService(NOTIFICATION_SERVICE) as? NotificationManager)?.currentInterruptionFilter ?: -1
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(statusReceiver, statusFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(statusReceiver, statusFilter)
        }
        statusReceiverRegistered = true
        IslandBus.sonyObserver = { applyHeadphones(monitorInfo, justConnected = false) }
        setupTorch()
        mainHandler.post(agendaRunnable)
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
            if (restView == null) shutDown(startId)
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
        if (restView == null && !addIslandOverlay()) {
            shutDown(startId)
            return START_NOT_STICKY
        }

        syncHeadphones()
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

    private val baseFlags: Int =
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

    /** Same look and behaviour for both windows; only the role and the callbacks differ. */
    private fun configurePill(pill: IslandPillView, covering: Boolean) {
        cornerDp = displayCornerDp()
        pill.setCoverMode(covering)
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
        pill.hapticsEnabled = preferences.getBoolean(IslandConstants.KEY_HAPTICS, true)
        pill.reduceMotion = IslandMotionPrefs.reduceMotion(this)
        pill.setStatusBarHeight(statusBarBottomInWindowDp())
        applyAppearanceTo(pill)
        pill.onToggle = { toggleExpanded() }
        pill.onDismiss = { clearPreview() }
        pill.onInteraction = { scheduleIdleCollapse() }
        pill.onAction = { action -> handleAction(action) }
        pill.onOpenNotification = { event -> openRecent(event) }
        pill.onDragEnd = { expand, velocity -> finishDrag(expand, velocity) }
        pill.onTapRest = { tapRest() }
        pill.onLongPressRest = {
            setExpanded(true)
            scheduleIdleCollapse()
        }
        pill.cardCornerDp = cornerDp
    }

    private fun overlayParams(covering: Boolean, widthPx: Int, heightPx: Int, touchable: Boolean): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            widthPx,
            heightPx,
            if (covering) {
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            },
            if (touchable) baseFlags else baseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(preferences.getInt(
                IslandConstants.KEY_TOP_OFFSET,
                IslandConstants.DEFAULT_TOP_OFFSET_DP
            ))
            // The window title TalkBack announces when focus moves into the island.
            title = "Nothing Island"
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

    /**
     * Both windows are centred on the screen. If their widths differ in parity from the screen's
     * the centres would differ by half a pixel and the stage pill would sit visibly off the rest
     * pill. Rounding up to the same parity makes them agree exactly.
     */
    private fun centredPx(dpValue: Int): Int {
        val px = dp(dpValue)
        val screen = resources.displayMetrics.widthPixels
        return if ((screen - px) % 2 != 0) px + 1 else px
    }

    private fun addOverlayWindow(cover: IslandAccessibilityService?): Boolean {
        val manager: WindowManager = if (cover != null) {
            cover.getSystemService(WINDOW_SERVICE) as? WindowManager ?: return false
        } else {
            getSystemService(WINDOW_SERVICE) as? WindowManager ?: return false
        }
        val covering = cover != null

        val rest = IslandPillView(this, PillRole.REST)
        val stage = IslandPillView(this, PillRole.STAGE)
        configurePill(rest, covering)
        configurePill(stage, covering)
        rest.contentDescription =
            "Nothing Island. Double tap to expand or collapse. Pull down to open it with your finger. " +
                "Long-press to dismiss the current preview."
        stage.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        rest.visibility = if (landscape) View.INVISIBLE else View.VISIBLE
        stage.visibility = View.INVISIBLE

        // REST: touch-down warms the stage; pulling drags it; letting go springs it.
        rest.onTouchDownRest = {
            updateStageSize()
            stage.snapWings(restWingShown)
            choreographer?.prewarm()
        }
        rest.onTouchCancelRest = { choreographer?.cancelPrewarm() }
        rest.onDragProgress = { p -> stage.dragTo(p) }
        // STAGE: pulling the open card up also takes over the shape.
        stage.onDragBegin = { choreographer?.prewarm() }
        stage.onMotionSettled = { atExpanded -> choreographer?.onMotionSettled(atExpanded) }
        stage.onWingTweenSettled = { choreographer?.onWingTweenSettled() }
        stage.onFirstFrame = { onStageFrame() }
        rest.onFirstFrame = { onRestFrame() }

        val restW = rest.collapsedWindowWidthDp()
        val restH = rest.collapsedWindowHeightDp()
        val stageW = stage.stageWidthDp()
        val stageH = stage.stageHeightDp()
        val restLayout = overlayParams(covering, centredPx(restW), dp(restH), touchable = true)
        val stageLayout = overlayParams(covering, centredPx(stageW), dp(stageH), touchable = false)

        try {
            manager.addView(rest, restLayout)
        } catch (ignored: RuntimeException) {
            // BadTokenException (permission revoked) or SecurityException.
            return false
        }
        try {
            manager.addView(stage, stageLayout)
        } catch (ignored: RuntimeException) {
            try {
                manager.removeView(rest)
            } catch (alsoIgnored: RuntimeException) {
            }
            return false
        }
        windowManager = manager
        restView = rest
        stageView = stage
        restParams = restLayout
        stageParams = stageLayout
        restShouldShow = true
        stageShouldShow = false
        restWingShown = 0f

        val choreo = StageChoreographer(windowPort)
        choreo.initialise(restW, restH, stageW, stageH)
        choreographer = choreo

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
        if (restView == null) return
        val coverWanted = coverService() != null
        val coverNow = restParams?.type == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        if (coverWanted == coverNow) return

        mainHandler.removeCallbacks(idleCollapseRunnable)
        expanded = false
        removeOverlayView()
        if (!addIslandOverlay()) stopSelf()
    }

    private fun removeOverlayView() {
        val manager = windowManager
        choreographer?.release()
        choreographer = null
        mainHandler.removeCallbacks(stageFrameTimeout)
        mainHandler.removeCallbacks(restFrameTimeout)
        stageAwaitingFrame = false
        restAwaitingFrame = false
        for (view in listOfNotNull(stageView, restView)) {
            if (manager != null) {
                try {
                    manager.removeView(view)
                } catch (ignored: RuntimeException) {
                    // Already removed, for example when the accessibility service was switched off.
                }
            }
        }
        restView = null
        stageView = null
        restParams = null
        stageParams = null
    }

    private fun updatePosition() {
        val manager = windowManager ?: return
        val y = dp(preferences.getInt(
            IslandConstants.KEY_TOP_OFFSET,
            IslandConstants.DEFAULT_TOP_OFFSET_DP
        ))
        for ((view, params) in listOf(restView to restParams, stageView to stageParams)) {
            if (view == null || params == null) continue
            view.setStatusBarHeight(statusBarBottomInWindowDp())
            params.y = y
            try {
                manager.updateViewLayout(view, params)
            } catch (ignored: RuntimeException) {
                // The next service start will recreate the overlay if Android has removed it.
            }
        }
        render()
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

    /** Re-reads the measured camera size and the wings switch, then refits the windows. */
    private fun applyGeometry() {
        val covering = restParams?.type == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        for (view in listOfNotNull(restView, stageView)) {
            view.setGeometry(
                IslandGeometry.pillWidthDp(
                    preferences.getFloat(IslandConstants.KEY_CUTOUT_WIDTH_DP, IslandConstants.DEFAULT_CUTOUT_WIDTH_DP),
                    covering
                ),
                IslandGeometry.pillHeightDp(
                    preferences.getFloat(IslandConstants.KEY_CUTOUT_HEIGHT_DP, IslandConstants.DEFAULT_CUTOUT_HEIGHT_DP)
                )
            )
            view.wingsEnabled = preferences.getBoolean(IslandConstants.KEY_LIVE_WINGS, true)
        }
        render()
    }

    /** The camera is on the side in landscape, so a top-centre pill would sit over content. */
    private fun applyOrientation(isLandscape: Boolean) {
        landscape = isLandscape
        IslandBus.islandVisible = !isLandscape && restView != null
        if (isLandscape && expanded) setExpanded(false)
        applyVisibility()
        render()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyOrientation(newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE)
    }

    // ---------------------------------------------------------------------------------------
    // Window choreography
    // ---------------------------------------------------------------------------------------

    private fun applyVisibility() {
        restView?.visibility = if (restShouldShow && !landscape) View.VISIBLE else View.INVISIBLE
        stageView?.visibility = if (stageShouldShow && !landscape) View.VISIBLE else View.INVISIBLE
    }

    private val stageFrameTimeout = Runnable { onStageFrame() }
    private val restFrameTimeout = Runnable { onRestFrame() }

    /** A window reported (or timed out waiting to report) that it has drawn since being shown. */
    private fun onStageFrame() {
        mainHandler.removeCallbacks(stageFrameTimeout)
        if (!stageAwaitingFrame) return
        stageAwaitingFrame = false
        choreographer?.onStageDrawn()
    }

    private fun onRestFrame() {
        mainHandler.removeCallbacks(restFrameTimeout)
        if (!restAwaitingFrame) return
        restAwaitingFrame = false
        choreographer?.onRestDrawn()
    }

    private fun updateLayoutSafely(view: View?, params: WindowManager.LayoutParams?) {
        val manager = windowManager ?: return
        if (view == null || params == null) return
        try {
            manager.updateViewLayout(view, params)
        } catch (ignored: RuntimeException) {
            // Overlay already removed by the window manager.
        }
    }

    /**
     * The window system as the choreographer sees it. Every method here is something the tests
     * check the choreographer calls only in safe order.
     */
    private val windowPort = object : StagePort {
        override fun setStageVisible(visible: Boolean) {
            val stage = stageView ?: return
            stageShouldShow = visible
            if (visible) {
                // The stage must look exactly like the rest pill the moment it appears.
                stage.snapWings(restWingShown)
                stage.setSuspended(false)
                restView?.setSuspended(true)
                restView?.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                stageAwaitingFrame = true
                applyVisibility()
                stage.armFirstFrame()
                // A window that never draws (landscape, screen off) must not stall the sequence.
                mainHandler.removeCallbacks(stageFrameTimeout)
                mainHandler.postDelayed(stageFrameTimeout, FRAME_TIMEOUT_MS)
            } else {
                stageAwaitingFrame = false
                mainHandler.removeCallbacks(stageFrameTimeout)
                applyVisibility()
                stage.resetMotion()
                stage.setSuspended(true)
                restView?.setSuspended(false)
                restView?.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            }
        }

        override fun setStageTouchable(touchable: Boolean) {
            val params = stageParams ?: return
            params.flags = if (touchable) baseFlags else baseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            updateLayoutSafely(stageView, params)
        }

        override fun resizeStage(widthDp: Int, heightDp: Int) {
            val params = stageParams ?: return
            params.width = centredPx(widthDp)
            params.height = dp(heightDp)
            updateLayoutSafely(stageView, params)
        }

        override fun setRestVisible(visible: Boolean) {
            val rest = restView ?: return
            restShouldShow = visible
            if (visible) {
                restAwaitingFrame = true
                applyVisibility()
                rest.armFirstFrame()
                mainHandler.removeCallbacks(restFrameTimeout)
                mainHandler.postDelayed(restFrameTimeout, FRAME_TIMEOUT_MS)
            } else {
                restAwaitingFrame = false
                mainHandler.removeCallbacks(restFrameTimeout)
                applyVisibility()
            }
        }

        override fun resizeRest(widthDp: Int, heightDp: Int) {
            val params = restParams ?: return
            val rest = restView ?: return
            params.width = centredPx(widthDp)
            params.height = dp(heightDp)
            updateLayoutSafely(rest, params)
            // The rest pill now draws the wings it has been sized for.
            restWingShown = rest.wingTargetDp()
            rest.setShownWings(restWingShown)
        }

        override fun startMotion(expanded: Boolean, velocity: Float) {
            stageView?.animateTo(expanded, velocity)
        }

        override fun startWingTween() {
            stageView?.animateWingsTo(restWingShown)
        }

        override fun snapStageWings() {
            stageView?.snapWings(restWingShown)
        }
    }

    /** Tells the choreographer what size the collapsed pill and the card need right now. */
    private fun syncWindowSizes() {
        val rest = restView ?: return
        val stage = stageView ?: return
        val choreo = choreographer ?: return
        choreo.requestStageSize(stage.stageWidthDp(), stage.stageHeightDp())
        val wingChanged = abs(rest.wingTargetDp() - restWingShown) > 0.5f
        choreo.requestRestSize(
            rest.collapsedWindowWidthDp(),
            rest.collapsedWindowHeightDp(),
            animate = wingChanged && !expanded && !IslandMotionPrefs.reduceMotion(this)
        )
    }

    private fun updateStageSize() {
        val stage = stageView ?: return
        choreographer?.requestStageSize(stage.stageWidthDp(), stage.stageHeightDp())
    }

    // ---------------------------------------------------------------------------------------
    // Expand / collapse
    // ---------------------------------------------------------------------------------------

    private fun setExpanded(value: Boolean) {
        if (restView == null) return
        if (expanded == value) {
            render()
            return
        }
        expanded = value
        // Opening the home card is the moment the calendar line should be fresh.
        if (value) refreshAgenda()
        render()
        choreographer?.setExpanded(value)
    }

    /** A drag was let go (on the rest pill or on the open card): spring to wherever it should end up. */
    private fun finishDrag(expand: Boolean, velocity: Float) {
        val choreo = choreographer ?: return
        expanded = expand
        if (expand) scheduleIdleCollapse() else mainHandler.removeCallbacks(idleCollapseRunnable)
        render()
        choreo.endDrag(expand, velocity)
    }

    private fun toggleExpanded() {
        if (expanded) {
            mainHandler.removeCallbacks(idleCollapseRunnable)
            setExpanded(false)
        } else {
            setExpanded(true)
            scheduleIdleCollapse()
        }
    }

    /**
     * Manual expansion has no event to time it out, so it gets its own idle timer. It is not
     * used while a preview is showing (the preview's own privacy timeout is already running and
     * is deliberately independent of taps) or while a call is ringing.
     */
    private fun scheduleIdleCollapse() {
        mainHandler.removeCallbacks(idleCollapseRunnable)
        if (expanded && latestEvent == null && latestCall?.state != CallState.INCOMING) {
            mainHandler.postDelayed(idleCollapseRunnable, collapseDelayMs())
        }
    }

    private fun collapseAfterAction() {
        mainHandler.removeCallbacks(idleCollapseRunnable)
        setExpanded(false)
    }

    // ---------------------------------------------------------------------------------------
    // Corners, taps, and iOS-style status
    // ---------------------------------------------------------------------------------------

    /**
     * The phone's own screen-corner radius, so the open card's corners run parallel to the
     * display's. Android 12+ reports it (Display.getRoundedCorner); older versions, or a phone
     * with square corners, get the default.
     */
    private fun displayCornerDp(): Float {
        if (!preferences.getBoolean(IslandConstants.KEY_MATCH_CORNERS, true)) return customCornerDp()
        if (Build.VERSION.SDK_INT >= 31) {
            val manager = getSystemService(DISPLAY_SERVICE) as? DisplayManager
            val radiusPx = manager?.getDisplay(Display.DEFAULT_DISPLAY)
                ?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0
            if (radiusPx > 0) return radiusPx / resources.displayMetrics.density
        }
        return customCornerDp()
    }

    /** The radius the user chose; also what a phone that does not report its own corners gets. */
    private fun customCornerDp(): Float = IslandAppearance.clampCornerDp(
        preferences.getInt(IslandConstants.KEY_CORNER_DP, IslandLayout.CARD_RADIUS.toInt())
    ).toFloat()

    /** Look, accent colour, cover-art tint and card width, from settings. */
    private fun applyAppearanceTo(view: IslandPillView) {
        val accent = preferences.getInt(IslandConstants.KEY_ACCENT, IslandAppearance.DEFAULT_ACCENT)
        view.style = IslandStyle.fromId(preferences.getString(IslandConstants.KEY_STYLE, null))
        // A stored colour that would vanish on black falls back to the default rather than hiding signals.
        view.accentColor = if (IslandAppearance.readableOnBlack(accent)) accent else IslandAppearance.DEFAULT_ACCENT
        view.tintFromArtwork = preferences.getBoolean(IslandConstants.KEY_ART_TINT, true)
        view.widthFraction = IslandAppearance.clampWidthPercent(
            preferences.getInt(IslandConstants.KEY_CARD_WIDTH, IslandAppearance.WIDTH_DEFAULT_PERCENT)
        ) / 100f
    }

    private fun applyAppearance() {
        for (view in listOfNotNull(restView, stageView)) applyAppearanceTo(view)
    }

    /** How long a manually opened card waits, untouched, before it closes. */
    private fun collapseDelayMs(): Long = IslandAppearance.clampCollapseSeconds(
        preferences.getInt(IslandConstants.KEY_COLLAPSE_SECONDS, IslandAppearance.COLLAPSE_DEFAULT_S)
    ) * 1000L

    /** How long a notification card stays up. */
    private fun alertDurationMs(): Long = IslandAppearance.clampAlertSeconds(
        preferences.getInt(IslandConstants.KEY_ALERT_SECONDS, IslandAppearance.ALERT_DEFAULT_S)
    ) * 1000L

    private fun applyCornerRadius() {
        cornerDp = displayCornerDp()
        for (view in listOfNotNull(restView, stageView)) view.cardCornerDp = cornerDp
    }

    /**
     * A tap on the collapsed island does what iOS does: it opens whatever is live (the call, the
     * timer's app, the player). With nothing live it expands, so the island stays useful. The
     * switch in settings turns this back into always-expand. Long-press and pulling down expand.
     */
    private fun tapRest() {
        if (preferences.getBoolean(IslandConstants.KEY_TAP_OPENS_APP, true) && openLiveApp()) return
        toggleExpanded()
    }

    private fun openLiveApp(): Boolean {
        val call = latestCall
        val live = latestLive
        val media = latestMedia
        return when {
            call?.open != null -> { IslandLaunch.fire(this, call.open); true }
            live?.open != null -> { IslandLaunch.fire(this, live.open); true }
            media != null && media.playing && IslandBus.mediaActions != null -> { IslandBus.mediaActions?.openPlayer(); true }
            else -> false
        }
    }

    private fun onRingerChanged() {
        val audio = getSystemService(AUDIO_SERVICE) as? AudioManager ?: return
        val mode = audio.ringerMode
        if (mode == lastRingerMode) return
        lastRingerMode = mode
        render()
        val event = when (mode) {
            AudioManager.RINGER_MODE_SILENT -> IslandEvent(IslandKind.RINGER, "RINGER", "Silent", "Ringer and alerts are off", glyph = EventGlyph.BELL_OFF)
            AudioManager.RINGER_MODE_VIBRATE -> IslandEvent(IslandKind.RINGER, "RINGER", "Vibrate", "Ringer off, vibration on", glyph = EventGlyph.VIBRATE)
            else -> IslandEvent(IslandKind.RINGER, "RINGER", "Ringer on", "Calls and alerts will ring", glyph = EventGlyph.BELL)
        }
        showStatusEvent(event)
    }

    private fun onFocusChanged() {
        val manager = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val filter = manager.currentInterruptionFilter
        if (filter == lastFilter || filter == NotificationManager.INTERRUPTION_FILTER_UNKNOWN) return
        lastFilter = filter
        render()
        val (title, body) = when (filter) {
            NotificationManager.INTERRUPTION_FILTER_ALL -> "Do Not Disturb off" to "Notifications are back"
            NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "Do Not Disturb" to "Priority interruptions only"
            NotificationManager.INTERRUPTION_FILTER_ALARMS -> "Do Not Disturb" to "Alarms only"
            NotificationManager.INTERRUPTION_FILTER_NONE -> "Do Not Disturb" to "Total silence"
            else -> return
        }
        showStatusEvent(IslandEvent(IslandKind.FOCUS, "FOCUS", title, body, glyph = EventGlyph.MOON))
    }

    /** Ringer and Focus changes are brief, and never cover an incoming call or a notification. */
    private fun showStatusEvent(event: IslandEvent) {
        if (!preferences.getBoolean(IslandConstants.KEY_STATUS_EVENTS, true)) return
        if (latestCall?.state == CallState.INCOMING) return
        // The open home card already shows the new state on its own button.
        if (expanded && latestEvent == null && latestMedia == null && latestCall == null) return
        val current = latestEvent
        if (current != null && current.kind == IslandKind.NOTIFICATION) return
        showEvent(event, STATUS_DURATION_MS)
    }

    // ---------------------------------------------------------------------------------------
    // Headphones
    // ---------------------------------------------------------------------------------------

    private fun syncHeadphones() {
        val wanted = preferences.getBoolean(IslandConstants.KEY_HEADPHONES_ENABLED, true)
        if (wanted && headphoneMonitor == null && restView != null) {
            headphoneMonitor = HeadphoneMonitor(this) { info, justConnected -> onHeadphones(info, justConnected) }
                .also { it.start() }
        } else if (!wanted && headphoneMonitor != null) {
            headphoneMonitor?.stop()
            headphoneMonitor = null
            onHeadphones(null, false)
        }
    }

    private fun onHeadphones(info: HeadphoneInfo?, justConnected: Boolean) {
        monitorInfo = info
        applyHeadphones(info, justConnected)
    }

    /**
     * The headset's own report over the Hands-Free Profile wins; if it sends none, the figure
     * Sony's Sound Connect app shows in its notification is used and labelled as such.
     */
    private fun mergedHeadphones(info: HeadphoneInfo?): HeadphoneInfo? {
        if (info == null) return null
        if (info.batteryPercent >= 0) return info.copy(batterySource = "HFP")
        val sony = IslandBus.sonyBattery
        return if (sony >= 0) info.copy(batteryPercent = sony, batterySource = "SOUND CONNECT") else info
    }

    private fun applyHeadphones(raw: HeadphoneInfo?, justConnected: Boolean) {
        val info = mergedHeadphones(raw)
        val previous = latestHeadphones
        latestHeadphones = info
        IslandBus.publishHeadphones(info)
        if (justConnected && info != null) {
            val battery = if (info.batteryPercent >= 0) "  ·  ${info.batteryPercent}% battery" else ""
            // A short greeting, like AirPods connecting; never on top of a ringing call.
            if (latestCall?.state != CallState.INCOMING) {
                showEvent(IslandEvent(IslandKind.HEADPHONES, "HEADPHONES", info.name, "Connected$battery", open = info.companionApp))
            }
        } else if (info == null && previous != null && latestEvent?.kind == IslandKind.HEADPHONES) {
            dropEvent(collapse = true)
        }
        render()
    }

    // ---------------------------------------------------------------------------------------
    // Events
    // ---------------------------------------------------------------------------------------

    private fun showEvent(event: IslandEvent, durationMs: Long = alertDurationMs()) {
        latestEvent = event
        mainHandler.removeCallbacks(idleCollapseRunnable)
        mainHandler.removeCallbacks(eventExpiryRunnable)
        mainHandler.postDelayed(eventExpiryRunnable, durationMs)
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
        if (collapse && !ringing) {
            // A low-battery warning that arrived while this card was up is shown now, not skipped.
            if (!charging) checkLowBattery(announce = previousChargingState != null)
            if (latestEvent == null) setExpanded(false)
        }
    }

    private fun clearPreview() {
        mainHandler.removeCallbacks(idleCollapseRunnable)
        dropEvent(collapse = true)
        // Only the preview goes; the recent-notifications list is cleared with its own button.
        IslandBus.clear(includeHistory = false)
    }

    /**
     * "Preview" in the app: open the island on its home card, in the current style and accent, so
     * the settings can be judged on the real island. It shows no made-up notification.
     */
    private fun showDemo() {
        render()
        setExpanded(true)
        scheduleIdleCollapse()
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
            // With the phone-calls permission the call is answered or ended directly; without it, or
            // if Android refuses, the call notification's own button is used as before.
            PillAction.ANSWER -> if (!answerCallDirect()) IslandLaunch.fire(this, call?.answer)
            PillAction.DECLINE -> if (!endCallDirect()) IslandLaunch.fire(this, call?.decline)
            PillAction.HANG_UP -> if (!endCallDirect()) IslandLaunch.fire(this, call?.hangUp)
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
            PillAction.OPEN_HEADPHONES -> {
                IslandLaunch.fire(this, latestHeadphones?.companionApp)
                collapseAfterAction()
            }
            PillAction.TOGGLE_TORCH -> toggleTorch()
            PillAction.TOGGLE_RINGER -> toggleRinger()
            PillAction.TOGGLE_FOCUS -> toggleFocus()
        }
    }

    /** A row of the recent list was tapped: open that notification's app and drop the row. */
    private fun openRecent(event: IslandEvent) {
        IslandLaunch.fire(this, event.open)
        IslandBus.forgetHistory(event.notificationKey)
        collapseAfterAction()
    }

    private fun render() {
        val reduce = IslandMotionPrefs.reduceMotion(this)
        val haptics = preferences.getBoolean(IslandConstants.KEY_HAPTICS, true)
        val history = IslandBus.recent()
        val quickActions = buildQuickActions()
        // Both windows always hold the same state, so the stage can take over from the rest pill
        // (and back) without the content changing under it.
        for (view in listOfNotNull(restView, stageView)) {
            view.reduceMotion = reduce
            view.hapticsEnabled = haptics
            view.quickActions = quickActions
            view.agenda = latestAgenda
            view.setIslandState(
                event = latestEvent,
                media = latestMedia,
                call = latestCall,
                live = latestLive,
                batteryPercent = batteryPercent,
                charging = charging,
                history = history,
                headphones = latestHeadphones,
                chargeRemainingMs = chargeRemainingMs
            )
        }
        syncWindowSizes()
    }

    // ---------------------------------------------------------------------------------------
    // Calls, quick actions and the calendar line (each uses an optional permission)
    // ---------------------------------------------------------------------------------------

    private fun canControlCalls(): Boolean =
        preferences.getBoolean(IslandConstants.KEY_DIRECT_CALLS, true) &&
            checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED

    /** True if the call was answered through Telecom. False means: use the notification's button. */
    private fun answerCallDirect(): Boolean {
        if (!canControlCalls()) return false
        val telecom = getSystemService(TELECOM_SERVICE) as? TelecomManager ?: return false
        return try {
            telecom.acceptRingingCall()
            true
        } catch (ignored: SecurityException) {
            false
        }
    }

    /** Ends or rejects the current call through Telecom. False means: use the notification's button. */
    private fun endCallDirect(): Boolean {
        if (Build.VERSION.SDK_INT < 28 || !canControlCalls()) return false
        val telecom = getSystemService(TELECOM_SERVICE) as? TelecomManager ?: return false
        return try {
            telecom.endCall()
        } catch (ignored: SecurityException) {
            false
        }
    }

    /**
     * The buttons on the home card. The flashlight needs a back flash, the ringer button always
     * works (ring and vibrate need no permission), and Focus appears once Do Not Disturb access is
     * granted. The row is empty when the user turned quick actions off.
     */
    private fun buildQuickActions(): List<QuickAction> {
        if (!preferences.getBoolean(IslandConstants.KEY_QUICK_ACTIONS, true)) return emptyList()
        val actions = ArrayList<QuickAction>()
        if (torchId != null) actions.add(QuickAction(QuickKind.TORCH, torchOn))
        val audio = getSystemService(AUDIO_SERVICE) as? AudioManager
        if (audio != null) {
            actions.add(QuickAction(QuickKind.RINGER, audio.ringerMode != AudioManager.RINGER_MODE_NORMAL))
        }
        val manager = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager
        if (manager != null && manager.isNotificationPolicyAccessGranted) {
            val filter = manager.currentInterruptionFilter
            val on = filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
                filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
            actions.add(QuickAction(QuickKind.FOCUS, on))
        }
        return actions
    }

    /** Switches between ringing and vibrate. Silent is left to the volume keys. */
    private fun toggleRinger() {
        val audio = getSystemService(AUDIO_SERVICE) as? AudioManager ?: return
        try {
            audio.ringerMode = if (audio.ringerMode == AudioManager.RINGER_MODE_NORMAL) {
                AudioManager.RINGER_MODE_VIBRATE
            } else {
                AudioManager.RINGER_MODE_NORMAL
            }
        } catch (ignored: SecurityException) {
            // Do Not Disturb is holding the ringer; the button simply stays as it was.
        }
        render()
    }

    private fun toggleFocus() {
        val manager = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (!manager.isNotificationPolicyAccessGranted) return
        val on = manager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        try {
            manager.setInterruptionFilter(
                if (on) NotificationManager.INTERRUPTION_FILTER_ALL else NotificationManager.INTERRUPTION_FILTER_PRIORITY
            )
        } catch (ignored: SecurityException) {
            // Access was withdrawn while the card was open.
        }
        render()
    }

    private val agendaRunnable = object : Runnable {
        override fun run() {
            refreshAgenda()
            mainHandler.postDelayed(this, IslandAgenda.REFRESH_MS)
        }
    }

    /**
     * Looks up the next calendar event off the main thread. Needs the calendar permission and the
     * setting; without either the line is simply not shown. The event is held in memory only.
     */
    private fun refreshAgenda() {
        val wanted = preferences.getBoolean(IslandConstants.KEY_AGENDA, true) && AgendaReader.hasPermission(this)
        if (!wanted) {
            if (latestAgenda != null) {
                latestAgenda = null
                render()
            }
            return
        }
        val context = applicationContext
        Thread {
            val next = AgendaReader.next(context, System.currentTimeMillis())
            mainHandler.post {
                if (agendaAlive && next != latestAgenda) {
                    latestAgenda = next
                    render()
                }
            }
        }.start()
    }

    // ---------------------------------------------------------------------------------------
    // Flashlight
    // ---------------------------------------------------------------------------------------

    /** Keeps the island's flashlight button in step with the real torch, however it was switched. */
    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId != torchId) return
            torchOn = enabled
            render()
        }
    }

    /**
     * Finds the back camera's flash. Switching a torch on or off needs no permission and does not
     * open the camera, so nothing is captured. A phone with no flash simply gets no button.
     */
    private fun setupTorch() {
        val manager = getSystemService(CAMERA_SERVICE) as? CameraManager ?: return
        torchId = try {
            manager.cameraIdList.firstOrNull { id ->
                val characteristics = manager.getCameraCharacteristics(id)
                characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    characteristics.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            }
        } catch (ignored: Exception) {
            null
        }
        if (torchId == null) return
        manager.registerTorchCallback(torchCallback, mainHandler)
        torchRegistered = true
    }

    private fun toggleTorch() {
        val id = torchId ?: return
        val manager = getSystemService(CAMERA_SERVICE) as? CameraManager ?: return
        val target = !torchOn
        try {
            manager.setTorchMode(id, target)
            torchStartedHere = target
        } catch (ignored: Exception) {
            // The camera is in use by another app, or the flash is gone: leave the button as it was.
        }
    }

    private fun releaseTorch() {
        val manager = getSystemService(CAMERA_SERVICE) as? CameraManager
        val id = torchId
        // A torch the island switched on is not left burning when the island stops.
        if (manager != null && id != null && torchStartedHere && torchOn) {
            try {
                manager.setTorchMode(id, false)
            } catch (ignored: Exception) {
            }
        }
        if (manager != null && torchRegistered) {
            manager.unregisterTorchCallback(torchCallback)
            torchRegistered = false
        }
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

        chargeRemainingMs = if (charging && Build.VERSION.SDK_INT >= 28) {
            (getSystemService(BATTERY_SERVICE) as? BatteryManager)?.computeChargeTimeRemaining() ?: -1L
        } else {
            -1L
        }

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
        if (!announce || !preferences.getBoolean(IslandConstants.KEY_LOW_BATTERY_ALERT, true)) {
            lowBatteryTier = tier
            return
        }
        // Another card is up right now. Leave the tier unconsumed, so the warning is shown as soon
        // as that card goes away (see dropEvent) instead of being lost for good.
        if (latestEvent != null) return
        lowBatteryTier = tier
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
        headphoneMonitor?.stop()
        headphoneMonitor = null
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

        IslandBus.sonyObserver = null
        releaseTorch()
        agendaAlive = false
        mainHandler.removeCallbacks(agendaRunnable)
        if (statusReceiverRegistered) {
            try {
                unregisterReceiver(statusReceiver)
            } catch (ignored: IllegalArgumentException) {
            }
            statusReceiverRegistered = false
        }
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
        private const val STATUS_DURATION_MS = 2_600L
        private const val DEFAULT_STATUS_BAR_DP = 24f

        /** How long to wait for a freshly shown window to report a drawn frame before carrying on. */
        private const val FRAME_TIMEOUT_MS = 160L
    }
}
