package com.nothingisland.app

import android.app.PendingIntent
import android.graphics.Bitmap

internal object IslandConstants {
    const val PREFS_NAME = "nothing_island_preferences"
    const val KEY_TOP_OFFSET = "top_offset_dp"
    const val KEY_PREVIEWS_ENABLED = "notification_previews_enabled"
    const val KEY_SHOW_NOTIFICATION_CONTENT = "show_notification_content"
    const val KEY_MEDIA_ENABLED = "now_playing_enabled"
    const val KEY_CALLS_ENABLED = "calls_enabled"
    const val KEY_LIVE_WINGS = "live_wings_enabled"
    const val KEY_COVER_MODE = "cover_status_bar"
    const val KEY_REPLACE_SYSTEM = "replace_system_notifications"
    const val KEY_LIVE_ACTIVITIES = "live_activities_enabled"
    const val MAX_HISTORY = 5
    const val KEY_LOW_BATTERY_ALERT = "low_battery_alert_enabled"
    const val KEY_START_ON_BOOT = "start_on_boot"

    // Camera cut-out measured by the app screen (a full-screen window, so the numbers are reliable).
    // The overlay window is too small to measure it itself.
    const val KEY_CUTOUT_WIDTH_DP = "cutout_width_dp"
    const val KEY_CUTOUT_HEIGHT_DP = "cutout_height_dp"
    const val KEY_CUTOUT_CENTER_Y_DP = "cutout_center_y_dp"
    const val KEY_ALIGNED_V4 = "aligned_v4"

    // Used until the cut-out has been measured once.
    const val DEFAULT_CUTOUT_WIDTH_DP = 26f
    const val DEFAULT_CUTOUT_HEIGHT_DP = 26f

    // The pill is centred on the display. "Auto-align" in the app measures the camera
    // cut-out; this default is only the starting point before that has been run.
    const val DEFAULT_TOP_OFFSET_DP = 7
    const val MAX_TOP_OFFSET_DP = 72
}

/** What an island card is about. Replaces the old trick of comparing app names with "POWER". */
enum class IslandKind { NOTIFICATION, POWER, LOW_BATTERY, DEMO }

data class IslandEvent(
    val kind: IslandKind,
    val appName: String,
    val title: String,
    val body: String,
    val notificationKey: String? = null,
    /** What the notification opens when tapped. Held in memory only, like the text. */
    val open: PendingIntent? = null,
    /** The posting app's own small icon, drawn as a white silhouette. Memory only. */
    val icon: Bitmap? = null,
    val postedAtMs: Long = System.currentTimeMillis()
) {
    /**
     * True once the island removed the system copy of this notification, so the island's list is
     * now the only place it exists. Such entries are the last to be pushed out of the list.
     */
    @Volatile
    var takenOver: Boolean = false
}

enum class LiveKind { TIMER, PROGRESS, NAVIGATION }

/**
 * Something that is happening right now and is shown as a strip in the island: a running timer
 * or stopwatch, a download or other determinate progress, or turn-by-turn directions. Built from
 * another app's ongoing notification. Held in memory only; the title and text stay empty unless
 * the user allowed message text.
 */
data class LiveInfo(
    val key: String,
    val kind: LiveKind,
    val appName: String,
    val title: String,
    val text: String,
    /** Timer base in epoch ms: the start of a stopwatch, or the end of a countdown. */
    val chronoBaseMs: Long = 0L,
    val countDown: Boolean = false,
    /** 0..1, or -1 when there is no determinate progress. */
    val progress: Float = -1f,
    val open: PendingIntent? = null,
    val icon: Bitmap? = null
)

/** A snapshot of the active media session. Held in memory only, never persisted. */
data class MediaInfo(
    val title: String,
    val artist: String,
    val playing: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    /** SystemClock.elapsedRealtime() at the moment [positionMs] was sampled. */
    val updatedAtMs: Long,
    val speed: Float,
    val appName: String = "",
    /** Small square cover art, when the player supplies a bitmap. */
    val art: Bitmap? = null,
    /** A bright colour taken from the cover art, or 0 when there is none. */
    val accent: Int = 0,
    val canSeek: Boolean = false
)

enum class CallState { INCOMING, ONGOING }

/**
 * A phone or video call seen through its notification. The three call buttons are the
 * PendingIntents the calling app attached to its own notification, so the island can answer,
 * decline or hang up without any phone permission. Held in memory only.
 */
data class CallInfo(
    val key: String,
    val state: CallState,
    /** Empty unless the user allowed message text, because a caller name is personal. */
    val name: String,
    val appName: String,
    /** Wall-clock time (System.currentTimeMillis) when the call connected. */
    val startedAtMs: Long,
    val answer: PendingIntent?,
    val decline: PendingIntent?,
    val hangUp: PendingIntent?,
    val open: PendingIntent?
)

/** Transport controls for the tracked media session, supplied by the notification listener. */
interface MediaActions {
    fun togglePlayPause()
    fun skipNext()
    fun skipPrevious()
    fun seekTo(positionMs: Long)
    fun openPlayer()
}

/**
 * In-process handoff between Android's notification listener and the visible island service.
 * Notification text and track titles stay in memory only and are never persisted by this app.
 *
 * The bus is also the single source of truth for "is the overlay alive". Because it lives in
 * the process, it is automatically false after process death, unlike a saved preference.
 * While the overlay is not alive, nothing can be published into the bus at all, so content
 * can never sit in memory with nothing there to display or expire it.
 */
internal object IslandBus {
    private val lock = Any()
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    // Recent notifications, newest first. Memory only; wiped with everything else when the
    // island stops or a privacy setting changes. Guarded by [lock].
    private val history = ArrayList<IslandEvent>()

    /** Called (on the main thread) when the recent-notifications list changes. */
    @Volatile
    var historyObserver: (() -> Unit)? = null

    fun recent(): List<IslandEvent> = synchronized(lock) { ArrayList(history) }

    /** Whether the island can currently be seen. False in landscape, where it hides itself. */
    @Volatile
    var islandVisible: Boolean = false

    fun markTakenOver(notificationKey: String) {
        synchronized(lock) {
            history.firstOrNull { it.notificationKey == notificationKey }?.takenOver = true
        }
    }

    fun forgetHistory(notificationKey: String?) {
        val changed = synchronized(lock) {
            history.removeAll { it.notificationKey != null && it.notificationKey == notificationKey }
        }
        if (changed) mainHandler.post { historyObserver?.invoke() }
    }

    fun clearHistory() {
        val changed = synchronized(lock) {
            val had = history.isNotEmpty()
            history.clear()
            had
        }
        if (changed) mainHandler.post { historyObserver?.invoke() }
    }

    @Volatile
    var latestEvent: IslandEvent? = null
        private set

    @Volatile
    var observer: ((IslandEvent?) -> Unit)? = null

    @Volatile
    var latestMedia: MediaInfo? = null
        private set

    @Volatile
    var mediaObserver: ((MediaInfo?) -> Unit)? = null

    @Volatile
    var mediaActions: MediaActions? = null

    @Volatile
    var latestCall: CallInfo? = null
        private set

    @Volatile
    var callObserver: ((CallInfo?) -> Unit)? = null

    @Volatile
    var latestLive: LiveInfo? = null

    @Volatile
    var liveObserver: ((LiveInfo?) -> Unit)? = null

    /** Called when the optional accessibility service connects or disconnects. */
    @Volatile
    var coverObserver: (() -> Unit)? = null

    fun notifyCoverChanged() {
        mainHandler.post { coverObserver?.invoke() }
    }

    @Volatile
    var isOverlayActive: Boolean = false
        private set

    /** Notified on the main thread whenever [isOverlayActive] changes. */
    @Volatile
    var statusObserver: (() -> Unit)? = null

    // Each update gets a revision so delayed callbacks cannot deliver stale events.
    private var revision: Long = 0L

    fun setOverlayActive(active: Boolean) {
        isOverlayActive = active
        if (!active) {
            islandVisible = false
            synchronized(lock) {
                latestEvent = null
                history.clear()
                ++revision
            }
            latestMedia = null
            latestCall = null
            latestLive = null
        }
        mainHandler.post { statusObserver?.invoke() }
    }

    fun publish(event: IslandEvent) {
        val eventRevision = synchronized(lock) {
            if (!isOverlayActive) return
            latestEvent = event
            if (event.kind == IslandKind.NOTIFICATION) {
                history.removeAll { it.notificationKey != null && it.notificationKey == event.notificationKey }
                history.add(0, event)
                // Over the limit: push out the oldest entry whose system copy still exists. If
                // every entry was already taken over, that is the new one, which then simply
                // stays in the system shade untouched.
                while (history.size > IslandConstants.MAX_HISTORY) {
                    val victim = history.indexOfLast { !it.takenOver }
                    history.removeAt(if (victim >= 0) victim else history.size - 1)
                }
            }
            ++revision
        }
        mainHandler.post { historyObserver?.invoke() }
        mainHandler.post {
            val isCurrent = synchronized(lock) {
                revision == eventRevision && latestEvent === event
            }
            if (isCurrent) observer?.invoke(event)
        }
    }

    fun remove(notificationKey: String) {
        val removalRevision = synchronized(lock) {
            if (latestEvent?.notificationKey != notificationKey) {
                null
            } else {
                latestEvent = null
                ++revision
            }
        } ?: return

        mainHandler.post {
            val isCurrent = synchronized(lock) {
                revision == removalRevision && latestEvent == null
            }
            if (isCurrent) observer?.invoke(null)
        }
    }

    /** Clear only the event that is expiring; never erase a newer notification. */
    fun clearIf(event: IslandEvent) {
        synchronized(lock) {
            if (latestEvent === event) {
                latestEvent = null
                ++revision
            }
        }
    }

    /**
     * Drop whatever is cached and tell the service to drop it too. Used when the user changes a
     * privacy setting. Callbacks already queued for delivery are invalidated by the revision bump.
     */
    fun clear(includeHistory: Boolean = true) {
        val clearRevision = synchronized(lock) {
            latestEvent = null
            if (includeHistory) history.clear()
            ++revision
        }
        if (includeHistory) mainHandler.post { historyObserver?.invoke() }
        mainHandler.post {
            val isCurrent = synchronized(lock) {
                revision == clearRevision && latestEvent == null
            }
            if (isCurrent) observer?.invoke(null)
        }
    }

    fun publishMedia(info: MediaInfo?) {
        if (info != null && !isOverlayActive) return
        latestMedia = info
        // Deliver whatever is newest when the callback actually runs, so bursts coalesce.
        mainHandler.post { mediaObserver?.invoke(latestMedia) }
    }

    fun publishLive(info: LiveInfo?) {
        if (info != null && !isOverlayActive) return
        latestLive = info
        mainHandler.post { liveObserver?.invoke(latestLive) }
    }

    fun publishCall(info: CallInfo?) {
        if (info != null && !isOverlayActive) return
        latestCall = info
        mainHandler.post { callObserver?.invoke(latestCall) }
    }
}
