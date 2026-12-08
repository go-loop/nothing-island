package com.nothingisland.app

import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.NotificationListenerService.RankingMap
import android.service.notification.StatusBarNotification

/**
 * Optional bridge to Android's notification and media-session APIs. Android binds this service
 * only after the user grants Notification Access. Everything it does stays disabled until the
 * matching switch is turned on inside the app.
 */
class IslandNotificationListener : NotificationListenerService() {

    private val preferences: SharedPreferences by lazy {
        getSharedPreferences(IslandConstants.PREFS_NAME, Context.MODE_PRIVATE)
    }

    private var connected = false
    private var trackingMedia = false
    private var trackedController: MediaController? = null

    // Cover art is scaled once per picture, not once per progress update.
    private var artSource: Bitmap? = null
    private var artScaled: Bitmap? = null
    private var artAccent = 0
    private val labelCache = HashMap<String, String>()

    // ---------------------------------------------------------------------------------------
    // Notifications
    // ---------------------------------------------------------------------------------------

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // Nothing may be read, let alone cached, unless the overlay is alive to show/expire it.
        if (!IslandBus.isOverlayActive) return
        if (sbn.packageName == packageName) return

        val notification = sbn.notification ?: return
        if (sbn.packageName == SONY_COMPANION_PACKAGE) readSonyNotification(sbn, notification)
        // Calls get their own live card. They are usually "ongoing", so they are handled before
        // the ongoing filter below, which would otherwise throw them away.
        if (notification.category == Notification.CATEGORY_CALL) {
            handleCall(sbn, notification)
            return
        }

        // Timers, downloads and navigation are "ongoing", so they too are caught before the
        // ongoing filter below. When a notification stops being live (a finished download is
        // replaced by "Download complete") it falls through and may show as a normal preview.
        val liveKind = liveKindOf(notification)
        if (liveKind != null) {
            handleLive(sbn, notification, liveKind)
            return
        }
        if (liveCandidates.remove(sbn.key) != null) publishBestLive()

        val prefs = preferences
        if (!prefs.getBoolean(IslandConstants.KEY_PREVIEWS_ENABLED, false)) return

        val flags = notification.flags
        if (flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (flags and Notification.FLAG_ONGOING_EVENT != 0) return
        if (notification.visibility == Notification.VISIBILITY_SECRET) return
        val category = notification.category
        if (category == Notification.CATEGORY_TRANSPORT || category == Notification.CATEGORY_PROGRESS) return

        // Apps the user silenced never get a card. Calls, timers and music are not affected.
        if (prefs.getStringSet(IslandConstants.KEY_QUIET_APPS, null)?.contains(sbn.packageName) == true) return

        val appLabel = resolveAppLabel(sbn)

        // Privacy-first default: app name only. Titles and message bodies require a separate opt-in.
        val revealContent = prefs.getBoolean(IslandConstants.KEY_SHOW_NOTIFICATION_CONTENT, false)
        // Do not even read title/body extras unless the user explicitly opts in.
        val title: String
        val body: String
        if (revealContent) {
            val extras = notification.extras
            val rawTitle = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            val rawBody = (
                extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)
                    ?: extras?.getCharSequence(Notification.EXTRA_TEXT)
                )?.toString()?.trim().orEmpty()
            title = rawTitle.take(72).ifBlank { appLabel }
            body = rawBody.take(120)
        } else {
            // Content stays private: the card shows the app and nothing else.
            title = appLabel
            body = ""
        }

        // Re-check the switches immediately before publishing. If the user disabled previews
        // or tightened the content policy while this callback was being processed, discard it.
        if (!IslandBus.isOverlayActive ||
            !prefs.getBoolean(IslandConstants.KEY_PREVIEWS_ENABLED, false) ||
            prefs.getBoolean(IslandConstants.KEY_SHOW_NOTIFICATION_CONTENT, false) != revealContent
        ) return

        IslandBus.publish(
            IslandEvent(
                kind = IslandKind.NOTIFICATION,
                appName = appLabel,
                title = title,
                body = body,
                notificationKey = sbn.key,
                open = notification.contentIntent,
                icon = smallIconFor(notification)
            )
        )
        replaceSystemNotification(sbn, notification, revealContent)
    }

    /**
     * Optional: once the island holds a notification, remove the system copy so it is not shown
     * twice. Only ordinary, dismissible notifications that the island can open again qualify, and
     * only while message text is shown (otherwise the island would not hold anything useful).
     * Alarms, calls, navigation, music, downloads and ongoing notifications are never touched.
     */
    private fun replaceSystemNotification(
        sbn: StatusBarNotification,
        notification: Notification,
        revealContent: Boolean,
        recheck: Boolean = false
    ) {
        if (!revealContent || !preferences.getBoolean(IslandConstants.KEY_REPLACE_SYSTEM, false)) return
        // In landscape the island hides itself; removing the system copy then would hide it twice.
        if (!IslandBus.isOverlayActive || !IslandBus.islandVisible) return
        if (!sbn.isClearable || notification.contentIntent == null) return
        val blocked = Notification.FLAG_FOREGROUND_SERVICE or
            Notification.FLAG_NO_CLEAR or
            Notification.FLAG_ONGOING_EVENT
        if (notification.flags and blocked != 0) return
        val category = notification.category
        if (category != null && category in KEEP_IN_SHADE) return
        // Make sure the island really has it before the system copy goes away.
        if (IslandBus.recent().none { it.notificationKey == sbn.key }) return
        if (cancelSystemCopy(sbn.key)) {
            IslandBus.markTakenOver(sbn.key)
            if (!recheck) {
                // Some apps post again a moment later, or Android keeps a "1 new message" summary
                // behind: look once more shortly after, so the normal copy does not come back.
                scheduleTakeoverRecheck(sbn.key)
                clearEmptyGroupSummary(sbn)
            }
        }
        // else: the system copy simply stays.
    }

    /** The one place a system notification is cancelled. Returns false if Android refused. */
    private fun cancelSystemCopy(key: String): Boolean = try {
        cancelNotification(key)
        true
    } catch (ignored: RuntimeException) {
        false
    }

    /**
     * Looks once, shortly afterwards, at whether the system copy of something the island took over
     * is still (or again) in the shade, and removes it through the same careful checks.
     */
    private fun scheduleTakeoverRecheck(key: String) {
        Handler(Looper.getMainLooper()).postDelayed({
            try {
                if (!IslandBus.isOverlayActive) return@postDelayed
                val still = activeNotifications?.firstOrNull { it.key == key } ?: return@postDelayed
                val posted = still.notification ?: return@postDelayed
                val reveal = preferences.getBoolean(IslandConstants.KEY_SHOW_NOTIFICATION_CONTENT, false)
                replaceSystemNotification(still, posted, reveal, recheck = true)
            } catch (ignored: RuntimeException) {
                // Nothing to do: the system copy stays.
            }
        }, TAKEOVER_RECHECK_MS)
    }

    /**
     * Apps that group their notifications keep a summary row ("2 new messages") in the shade. Once
     * every real notification of that group has moved into the island, only the summary would be
     * left, which looks like the same message twice. It is removed when nothing else is in the group.
     */
    private fun clearEmptyGroupSummary(taken: StatusBarNotification) {
        try {
            val group = taken.groupKey ?: return
            val others = (activeNotifications ?: return).filter { it.groupKey == group && it.key != taken.key }
            if (others.isEmpty()) return
            val onlySummaries = others.all { ((it.notification?.flags ?: 0) and Notification.FLAG_GROUP_SUMMARY) != 0 }
            if (!onlySummaries) return
            for (summary in others) {
                if (summary.isClearable) cancelSystemCopy(summary.key)
            }
        } catch (ignored: RuntimeException) {
            // The summary simply stays.
        }
    }

    /**
     * The posting app's small status-bar icon as a bitmap. Android keeps these as plain alpha
     * masks, which the island tints white. Returns null when it cannot be loaded (some apps hide
     * their resources from us); the card then falls back to a dot-matrix initial.
     */
    private fun smallIconFor(notification: Notification): Bitmap? {
        return try {
            val icon = notification.smallIcon ?: return null
            val drawable = icon.loadDrawable(this) ?: return null
            val size = 64
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bitmap)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
            bitmap
        } catch (ignored: Exception) {
            null
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap, reason: Int) {
        if (sbn.packageName == SONY_COMPANION_PACKAGE) IslandBus.publishSonyBattery(-1, "")
        if (liveCandidates.remove(sbn.key) != null) publishBestLive()
        // A removal we caused ourselves (the island took the notification over) must neither
        // close the card that is showing it nor empty the island's own list. Any other removal
        // means the user or the app dismissed it.
        if (reason != REASON_LISTENER_CANCEL && reason != REASON_LISTENER_CANCEL_ALL) {
            IslandBus.remove(sbn.key)
            IslandBus.forgetHistory(sbn.key)
        }
        val call = IslandBus.latestCall
        if (call != null && call.key == sbn.key) IslandBus.publishCall(null)
    }

    /**
     * Android 11+ limits which other apps we can look up. The label is therefore resolved in
     * three steps: the package manager, the application info the posting app attached to its
     * own notification, and finally a tidied-up package name.
     */
    @Suppress("DEPRECATION")
    private fun resolveAppLabel(sbn: StatusBarNotification): String {
        val pm = packageManager
        val fromPackageManager = try {
            pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, 0)).toString()
        } catch (ignored: Exception) {
            null
        }
        if (!fromPackageManager.isNullOrBlank()) return fromPackageManager.trim().take(28)

        val fromExtras = try {
            val info = sbn.notification?.extras?.getParcelable<ApplicationInfo>("android.appInfo")
            info?.loadLabel(pm)?.toString()
        } catch (ignored: Exception) {
            null
        }
        if (!fromExtras.isNullOrBlank()) return fromExtras.trim().take(28)

        return sbn.packageName.substringAfterLast('.')
            .replace('_', ' ')
            .replace('-', ' ')
            .replaceFirstChar { it.uppercase() }
            .take(28)
    }

    // ---------------------------------------------------------------------------------------
    // Calls
    // ---------------------------------------------------------------------------------------

    /**
     * Turns a call notification into a live call card. The answer, decline and hang-up buttons
     * are the PendingIntents the calling app put on its own notification, so no phone permission
     * is needed. The caller's name is a personal detail and is read only if the user has allowed
     * message text; otherwise the card just says "Incoming call".
     */
    private fun handleCall(sbn: StatusBarNotification, notification: Notification) {
        if (!preferences.getBoolean(IslandConstants.KEY_CALLS_ENABLED, true)) return
        val extras = notification.extras
        val answer = pendingExtra(extras, "android.answerIntent")
        val decline = pendingExtra(extras, "android.declineIntent")
        val hangUp = pendingExtra(extras, "android.hangUpIntent")
        val ringing = notification.fullScreenIntent != null || (answer != null && decline != null)

        val revealContent = preferences.getBoolean(IslandConstants.KEY_SHOW_NOTIFICATION_CONTENT, false)
        val name = if (revealContent) {
            extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty().take(48)
        } else {
            ""
        }

        val now = System.currentTimeMillis()
        val posted = notification.`when`
        val previous = IslandBus.latestCall
        val started = when {
            posted in 1L..now -> posted
            previous != null && previous.key == sbn.key && previous.state == CallState.ONGOING -> previous.startedAtMs
            else -> now
        }

        if (!IslandBus.isOverlayActive) return
        IslandBus.publishCall(
            CallInfo(
                key = sbn.key,
                state = if (ringing) CallState.INCOMING else CallState.ONGOING,
                name = name,
                appName = resolveAppLabel(sbn),
                startedAtMs = started,
                answer = answer,
                decline = decline,
                hangUp = hangUp,
                open = notification.contentIntent
            )
        )
    }

    // ---------------------------------------------------------------------------------------
    // Live activities: timers, downloads, navigation
    // ---------------------------------------------------------------------------------------

    // ---------------------------------------------------------------------------------------
    // Sony Sound Connect
    // ---------------------------------------------------------------------------------------

    /**
     * Sony's app shows the headset's battery in its own ongoing notification. Android has no
     * public headset-battery call, so reading that notification is the one supported way to get
     * the figure the user already sees. Only a percentage found in the text is used, nothing is
     * stored beyond a short snippet kept in memory for the diagnostics panel, and what the
     * notification says is never guessed at: if no percentage is in it, no battery is shown.
     */
    private fun readSonyNotification(sbn: StatusBarNotification, notification: Notification) {
        val extras = notification.extras ?: return
        val parts = listOf(
            extras.getCharSequence(Notification.EXTRA_TITLE),
            extras.getCharSequence(Notification.EXTRA_TEXT),
            extras.getCharSequence(Notification.EXTRA_SUB_TEXT),
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
        ).mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() } }.distinct()
        val joined = parts.joinToString("  |  ").take(160)
        IslandBus.publishSonyBattery(SonyBatteryParser.percentIn(parts), joined)
    }

    private val liveCandidates = LinkedHashMap<String, LiveInfo>()

    /** What kind of live activity a notification is, or null if it is not one. */
    private fun liveKindOf(notification: Notification): LiveKind? {
        val extras = notification.extras ?: return null
        val flags = notification.flags
        if (flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        val category = notification.category
        if (category == Notification.CATEGORY_TRANSPORT || category == Notification.CATEGORY_CALL) return null
        val ongoing = flags and Notification.FLAG_ONGOING_EVENT != 0
        val max = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val indeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        return when {
            ongoing && extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false) -> LiveKind.TIMER
            max > 0 && !indeterminate && (ongoing || category == Notification.CATEGORY_PROGRESS) -> LiveKind.PROGRESS
            ongoing && category == Notification.CATEGORY_NAVIGATION -> LiveKind.NAVIGATION
            // Android 16 "Live Updates": an app marks an ongoing notification as promoted and Android
            // shows it as a status chip. This is the platform's own version of an iOS Live Activity,
            // so the island shows it too, even when it has no timer or progress bar.
            isPromoted(notification) -> LiveKind.STATUS
            else -> null
        }
    }

    private fun isPromoted(notification: Notification): Boolean =
        Build.VERSION.SDK_INT >= 36 && notification.flags and Notification.FLAG_PROMOTED_ONGOING != 0

    private fun handleLive(sbn: StatusBarNotification, notification: Notification, kind: LiveKind) {
        if (!IslandBus.isOverlayActive) return
        if (!preferences.getBoolean(IslandConstants.KEY_LIVE_ACTIVITIES, true)) return
        val extras = notification.extras ?: return
        val reveal = preferences.getBoolean(IslandConstants.KEY_SHOW_NOTIFICATION_CONTENT, false)
        val title = if (reveal) {
            extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty().take(56)
        } else {
            ""
        }
        val text = if (reveal) {
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty().take(72)
        } else {
            ""
        }
        val progress = if (kind == LiveKind.PROGRESS) {
            val max = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0).coerceAtLeast(1)
            (extras.getInt(Notification.EXTRA_PROGRESS, 0).toFloat() / max).coerceIn(0f, 1f)
        } else {
            -1f
        }
        val previous = liveCandidates.remove(sbn.key)
        liveCandidates[sbn.key] = LiveInfo(
            key = sbn.key,
            kind = kind,
            appName = resolveAppLabel(sbn),
            title = title,
            text = text,
            chronoBaseMs = notification.`when`,
            countDown = extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false),
            progress = progress,
            open = notification.contentIntent,
            // Progress notifications update constantly; the icon never changes, so keep it.
            icon = previous?.icon ?: smallIconFor(notification),
            // The chip text is content like the title, so it follows the same privacy switch.
            shortText = if (reveal && Build.VERSION.SDK_INT >= 36) {
                notification.shortCriticalText?.toString()?.trim().orEmpty().take(12)
            } else {
                ""
            },
            promoted = isPromoted(notification)
        )
        publishBestLive()
    }

    /** Timers come first, then progress, then navigation; among equals the newest wins. */
    private fun publishBestLive() {
        val all = liveCandidates.values
        val best = all.lastOrNull { it.kind == LiveKind.TIMER }
            ?: all.lastOrNull { it.kind == LiveKind.PROGRESS }
            ?: all.lastOrNull { it.kind == LiveKind.NAVIGATION }
            ?: all.lastOrNull { it.kind == LiveKind.STATUS }
        IslandBus.publishLive(best)
    }

    /** Picks up live activities that were already running when the island started. */
    /** Reads Sound Connect's notification if it is already showing when the island starts. */
    private fun scanSony() {
        val active = try {
            activeNotifications
        } catch (ignored: RuntimeException) {
            null
        } ?: return
        for (sbn in active) {
            if (sbn.packageName != SONY_COMPANION_PACKAGE) continue
            val notification = sbn.notification ?: continue
            readSonyNotification(sbn, notification)
        }
    }

    private fun scanLive() {
        if (connected && IslandBus.isOverlayActive) scanSony()
        val wanted = connected &&
            IslandBus.isOverlayActive &&
            preferences.getBoolean(IslandConstants.KEY_LIVE_ACTIVITIES, true)
        if (!wanted) {
            liveCandidates.clear()
            IslandBus.publishLive(null)
            return
        }
        val active = try {
            activeNotifications
        } catch (ignored: RuntimeException) {
            null
        }
        liveCandidates.clear()
        if (active != null) {
            for (sbn in active) {
                if (sbn.packageName == packageName) continue
                val notification = sbn.notification ?: continue
                val kind = liveKindOf(notification) ?: continue
                handleLive(sbn, notification, kind)
            }
        }
        publishBestLive()
    }

    @Suppress("DEPRECATION")
    private fun pendingExtra(extras: Bundle?, key: String): PendingIntent? =
        try {
            extras?.getParcelable<PendingIntent>(key)
        } catch (ignored: RuntimeException) {
            null
        }

    /** Picks up a call that was already ringing or connected when the island started. */
    private fun scanCalls() {
        val wanted = connected &&
            IslandBus.isOverlayActive &&
            preferences.getBoolean(IslandConstants.KEY_CALLS_ENABLED, true)
        if (!wanted) {
            IslandBus.publishCall(null)
            return
        }
        val active = try {
            activeNotifications
        } catch (ignored: RuntimeException) {
            null
        }
        var found = false
        if (active != null) {
            for (sbn in active) {
                val notification = sbn.notification ?: continue
                if (sbn.packageName != packageName && notification.category == Notification.CATEGORY_CALL) {
                    handleCall(sbn, notification)
                    found = true
                    break
                }
            }
        }
        if (!found) IslandBus.publishCall(null)
    }

    // ---------------------------------------------------------------------------------------
    // Now playing (media sessions)
    // ---------------------------------------------------------------------------------------

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        selectController(controllers.orEmpty())
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            publishFromController()
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            publishFromController()
        }

        override fun onSessionDestroyed() {
            refreshActiveSessions()
        }
    }

    private val mediaActions = object : MediaActions {
        override fun togglePlayPause() {
            val controller = trackedController ?: return
            try {
                val playing = controller.playbackState?.state == PlaybackState.STATE_PLAYING
                if (playing) controller.transportControls.pause() else controller.transportControls.play()
            } catch (ignored: RuntimeException) {
                // The player may have just gone away; the next session callback fixes the UI.
            }
        }

        override fun skipNext() {
            try {
                trackedController?.transportControls?.skipToNext()
            } catch (ignored: RuntimeException) {
            }
        }

        override fun skipPrevious() {
            try {
                trackedController?.transportControls?.skipToPrevious()
            } catch (ignored: RuntimeException) {
            }
        }

        override fun seekTo(positionMs: Long) {
            try {
                trackedController?.transportControls?.seekTo(positionMs.coerceAtLeast(0L))
            } catch (ignored: RuntimeException) {
            }
        }

        override fun pressSlot(slot: MediaSlot): Boolean {
            val controller = trackedController ?: return false
            val wanted = IslandBus.latestMedia?.slots?.firstOrNull { it.slot == slot } ?: return false
            // Look the action up in the player's *current* state, so a button whose id the
            // player has since changed is never sent from a stale copy.
            val action = controller.playbackState?.customActions
                ?.firstOrNull { it.action == wanted.actionId } ?: return false
            return try {
                controller.transportControls.sendCustomAction(action, null)
                true
            } catch (ignored: RuntimeException) {
                false
            }
        }

        override fun openPlayer() {
            val controller = trackedController ?: return
            try {
                val session = controller.sessionActivity
                if (session != null) {
                    IslandLaunch.fire(this@IslandNotificationListener, session)
                    return
                }
                val launch = packageManager.getLaunchIntentForPackage(controller.packageName)
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    // Go through a PendingIntent so the background-start opt-in in IslandLaunch applies.
                    val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    IslandLaunch.fire(
                        this@IslandNotificationListener,
                        PendingIntent.getActivity(this@IslandNotificationListener, 0, launch, flags)
                    )
                }
            } catch (ignored: RuntimeException) {
            }
        }
    }

    /** Start or stop media tracking so it matches the current switches and overlay state. */
    private fun syncMedia() {
        val wanted = connected &&
            IslandBus.isOverlayActive &&
            preferences.getBoolean(IslandConstants.KEY_MEDIA_ENABLED, true)
        if (wanted) startMediaTracking() else stopMediaTracking()
    }

    private fun startMediaTracking() {
        val manager = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        val component = ComponentName(this, IslandNotificationListener::class.java)
        try {
            if (!trackingMedia) {
                manager.addOnActiveSessionsChangedListener(sessionsListener, component)
                trackingMedia = true
            }
            selectController(manager.getActiveSessions(component))
            IslandBus.mediaActions = mediaActions
        } catch (ignored: SecurityException) {
            // Notification Access was revoked between the check and the call.
            trackingMedia = false
        }
    }

    private fun stopMediaTracking() {
        if (trackingMedia) {
            val manager = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            try {
                manager?.removeOnActiveSessionsChangedListener(sessionsListener)
            } catch (ignored: RuntimeException) {
            }
            trackingMedia = false
        }
        try {
            trackedController?.unregisterCallback(controllerCallback)
        } catch (ignored: RuntimeException) {
        }
        trackedController = null
        artSource = null
        artScaled = null
        artAccent = 0
        slotIconCache.clear()
        IslandBus.mediaActions = null
        IslandBus.publishMedia(null)
    }

    private fun refreshActiveSessions() {
        if (!trackingMedia) return
        val manager = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        try {
            selectController(manager.getActiveSessions(ComponentName(this, IslandNotificationListener::class.java)))
        } catch (ignored: SecurityException) {
            stopMediaTracking()
        }
    }

    private fun selectController(controllers: List<MediaController>) {
        val chosen = controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: controllers.firstOrNull { isPausedWithMetadata(it) }
        if (chosen?.sessionToken != trackedController?.sessionToken) {
            try {
                trackedController?.unregisterCallback(controllerCallback)
            } catch (ignored: RuntimeException) {
            }
            trackedController = chosen
            chosen?.registerCallback(controllerCallback)
        }
        publishFromController()
    }

    private fun isPausedWithMetadata(controller: MediaController): Boolean {
        val state = controller.playbackState?.state
        return (state == PlaybackState.STATE_PAUSED || state == PlaybackState.STATE_BUFFERING) &&
            controller.metadata != null
    }

    private fun publishFromController() {
        val controller = trackedController
        if (controller == null) {
            IslandBus.publishMedia(null)
            return
        }
        val state = controller.playbackState
        val metadata = controller.metadata
        val stateCode = state?.state ?: PlaybackState.STATE_NONE
        val live = stateCode == PlaybackState.STATE_PLAYING ||
            stateCode == PlaybackState.STATE_PAUSED ||
            stateCode == PlaybackState.STATE_BUFFERING
        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty().trim()
        if (!live || title.isBlank()) {
            IslandBus.publishMedia(null)
            return
        }
        val artist = (
            metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ).orEmpty().trim()
        val art = artworkFor(metadata)
        val actions = state?.actions ?: 0L
        val custom = state?.customActions.orEmpty()
        val candidates = custom.mapIndexed { i, a ->
            ActionCandidate(i, a.action.orEmpty(), a.name?.toString().orEmpty())
        }
        val slots = if (preferences.getBoolean(IslandConstants.KEY_MEDIA_EXTRAS, true)) {
            MediaActionMatcher.match(candidates).values.map { match ->
                val action = custom[match.candidate.index]
                val icon = slotIconFor(controller.packageName, action.icon)
                MediaSlotInfo(
                    slot = match.slot,
                    actionId = match.candidate.id,
                    label = match.candidate.label.ifBlank { match.slot.name.lowercase().replaceFirstChar { it.uppercase() } },
                    hint = match.hint,
                    icon = icon?.bitmap,
                    tintWhite = icon?.tintWhite ?: true
                )
            }.sortedBy { it.slot.ordinal }
        } else {
            emptyList()
        }
        IslandBus.publishMedia(
            MediaInfo(
                title = title.take(72),
                artist = artist.take(72),
                playing = stateCode == PlaybackState.STATE_PLAYING,
                positionMs = state?.position ?: 0L,
                durationMs = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
                updatedAtMs = state?.lastPositionUpdateTime ?: SystemClock.elapsedRealtime(),
                speed = state?.playbackSpeed ?: 1f,
                appName = labelForPackage(controller.packageName),
                art = art,
                accent = if (art != null) artAccent else 0,
                canSeek = (actions and PlaybackState.ACTION_SEEK_TO) != 0L,
                packageName = controller.packageName,
                slots = slots,
                advertisedActions = candidates.map { it.id + "  |  " + it.label },
                actionsMask = actions
            )
        )
    }

    // ---------------------------------------------------------------------------------------
    // Icons for the player's own loop / shuffle / like buttons
    // ---------------------------------------------------------------------------------------

    private class SlotIcon(val bitmap: Bitmap, val tintWhite: Boolean)

    private val slotIconCache = HashMap<String, SlotIcon?>()

    /**
     * Loads the icon a player attached to one of its custom actions. The resource id belongs to
     * the player's package, so it is read through that package's own context. If Android will
     * not let us (package visibility), the island simply draws its own glyph instead.
     */
    private fun slotIconFor(pkg: String, resId: Int): SlotIcon? {
        if (resId == 0) return null
        val key = "$pkg/$resId"
        if (slotIconCache.containsKey(key)) return slotIconCache[key]
        val icon = try {
            val drawable = createPackageContext(pkg, 0).getDrawable(resId)
            if (drawable == null) {
                null
            } else {
                val size = 64
                val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                drawable.setBounds(0, 0, size, size)
                drawable.draw(android.graphics.Canvas(bitmap))
                SlotIcon(bitmap, isOneColour(bitmap))
            }
        } catch (ignored: Exception) {
            null
        }
        slotIconCache[key] = icon
        return icon
    }

    /**
     * A one-colour glyph (white, grey or black on transparent) is drawn white so it reads on the
     * black island. An icon that carries real colour, such as a green "on" state, is drawn as
     * the player made it, so its state is not lost.
     */
    private fun isOneColour(bitmap: Bitmap): Boolean {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        for (p in pixels) {
            if (Color.alpha(p) < 128) continue
            val max = maxOf(Color.red(p), Color.green(p), Color.blue(p))
            val min = minOf(Color.red(p), Color.green(p), Color.blue(p))
            if (max - min > 40) return false
        }
        return true
    }

    // ---------------------------------------------------------------------------------------
    // Cover art. Only a bitmap the player hands over is used; the app has no network access.
    // ---------------------------------------------------------------------------------------

    private fun artworkFor(metadata: MediaMetadata?): Bitmap? {
        val source = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        if (source == null) {
            artSource = null
            artScaled = null
            artAccent = 0
            return null
        }
        if (source === artSource) return artScaled
        artSource = source
        val scaled = squareThumbnail(source, ART_SIZE_PX)
        artScaled = scaled
        artAccent = accentFrom(scaled)
        return scaled
    }

    private fun squareThumbnail(source: Bitmap, size: Int): Bitmap? = try {
        val side = minOf(source.width, source.height)
        if (side <= 0) {
            null
        } else {
            val x = (source.width - side) / 2
            val y = (source.height - side) / 2
            val square = Bitmap.createBitmap(source, x, y, side, side)
            Bitmap.createScaledBitmap(square, size, size, true)
        }
    } catch (ignored: RuntimeException) {
        null
    }

    /** A bright colour for the progress bar and equaliser. 0 means "use the default red". */
    private fun accentFrom(bitmap: Bitmap?): Int {
        if (bitmap == null) return 0
        return try {
            val average = Bitmap.createScaledBitmap(bitmap, 1, 1, true).getPixel(0, 0)
            val hsv = FloatArray(3)
            Color.colorToHSV(average, hsv)
            // Grey or washed-out covers have no usable hue.
            if (hsv[1] < 0.12f) {
                0
            } else {
                hsv[1] = hsv[1].coerceIn(0.45f, 1f)
                hsv[2] = hsv[2].coerceIn(0.8f, 1f)
                Color.HSVToColor(hsv)
            }
        } catch (ignored: RuntimeException) {
            0
        }
    }

    @Suppress("DEPRECATION")
    private fun labelForPackage(pkg: String): String {
        val cached = labelCache[pkg]
        if (cached != null) return cached
        val label = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (ignored: Exception) {
            ""
        }
        val result = label.trim().take(24)
        labelCache[pkg] = result
        return result
    }

    // ---------------------------------------------------------------------------------------
    // Lifecycle
    // ---------------------------------------------------------------------------------------

    override fun onListenerConnected() {
        super.onListenerConnected()
        connected = true
        instance = this
        syncMedia()
        scanCalls()
        scanLive()
    }

    override fun onListenerDisconnected() {
        connected = false
        stopMediaTracking()
        IslandBus.publishCall(null)
        liveCandidates.clear()
        IslandBus.publishLive(null)
        if (instance === this) instance = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        connected = false
        stopMediaTracking()
        IslandBus.publishCall(null)
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        private const val SONY_COMPANION_PACKAGE = HeadphoneMonitor.SONY_COMPANION_PACKAGE
        @Volatile
        private var instance: IslandNotificationListener? = null

        private const val ART_SIZE_PX = 192

        /** How long after taking a notification over the island checks that its system copy is gone. */
        private const val TAKEOVER_RECHECK_MS = 450L

        // Categories that stay in the system shade even when the island takes over the rest.
        // The last four are written as text because their constants need API 31.
        private val KEEP_IN_SHADE = setOf(
            Notification.CATEGORY_ALARM,
            Notification.CATEGORY_REMINDER,
            Notification.CATEGORY_CALL,
            Notification.CATEGORY_NAVIGATION,
            Notification.CATEGORY_SYSTEM,
            Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_ERROR,
            Notification.CATEGORY_STATUS,
            Notification.CATEGORY_TRANSPORT,
            Notification.CATEGORY_PROGRESS,
            "stopwatch",
            "workout",
            "location_sharing",
            "missed_call"
        )

        /** Called by the island service and the settings screen after relevant state changes. */
        fun requestMediaSync() {
            val listener = instance ?: return
            Handler(Looper.getMainLooper()).post {
                listener.syncMedia()
                listener.scanCalls()
                listener.scanLive()
            }
        }
    }
}
