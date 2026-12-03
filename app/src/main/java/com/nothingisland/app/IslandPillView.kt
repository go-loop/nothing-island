package com.nothingisland.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Things the island asks the service to do on the user's behalf. */
enum class PillAction { ANSWER, DECLINE, HANG_UP, OPEN_CALL, OPEN_EVENT, OPEN_PLAYER, CLEAR_HISTORY, OPEN_LIVE }

/**
 * Minimal Nothing-inspired island: monochrome surfaces, a dot matrix and one red signal.
 *
 * Idle, it is a tight pill that hugs the camera cut-out so it does not cover the status bar.
 * While something is live (music, a call, charging) it grows small "wings" on both sides.
 * Tapping it opens a card: a music player, a call card, a notification, or a status card.
 *
 * The overlay window is resized only twice per transition (before expanding, after collapsing).
 * The morph itself is drawn here, driven by [setExpandProgress], so it runs on the render thread
 * instead of asking the window manager for a new layout every frame. The card content keeps a
 * fixed layout and is revealed by the growing shape, which is what avoids squashed text.
 */
class IslandPillView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = BLACK
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF2E2E2E.toInt()
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }

    // Type: monospace caps for labels and numbers, medium sans for what you actually read.
    private val monoFace: Typeface = Typeface.MONOSPACE
    private val monoBoldFace: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    private val mediumFace: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val regularFace: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)

    private val labelPaint = textPaint(GREY, 8.5f, monoFace).apply { letterSpacing = 0.14f }
    private val detailPaint = textPaint(WHITE, 14.5f, mediumFace)
    private val nameTextPaint = textPaint(WHITE, 17f, mediumFace)
    private val detailRowPaint = textPaint(WHITE, 13.5f, mediumFace)
    private val clearPaint = textPaint(RED, 9f, monoBoldFace).apply {
        textAlign = Paint.Align.RIGHT
        letterSpacing = 0.14f
    }
    private val secondaryPaint = textPaint(GREY_LIGHT, 11.5f, regularFace)
    private val hintPaint = textPaint(RED, 8.5f, monoFace).apply { letterSpacing = 0.06f }
    private val monoSmallPaint = textPaint(GREY, 9.5f, monoFace).apply { letterSpacing = 0.06f }
    private val monoRightPaint = textPaint(GREY, 9.5f, monoFace).apply {
        textAlign = Paint.Align.RIGHT
        letterSpacing = 0.06f
    }
    private val dateRightPaint = textPaint(WHITE, 10f, monoFace).apply {
        textAlign = Paint.Align.RIGHT
        letterSpacing = 0.1f
    }
    private val wingTextPaint = textPaint(WHITE, 9.5f, monoBoldFace).apply {
        textAlign = Paint.Align.CENTER
    }
    private val buttonTextPaint = textPaint(WHITE, 10f, monoBoldFace).apply {
        textAlign = Paint.Align.CENTER
        letterSpacing = 0.14f
    }

    private val redPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = RED
        style = Paint.Style.FILL
    }
    private val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = WHITE
        style = Paint.Style.FILL
    }
    private val blackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = BLACK
        style = Paint.Style.FILL
    }
    private val dimDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF4A4A47.toInt()
        style = Paint.Style.FILL
    }
    private val offDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF2A2A29.toInt()
        style = Paint.Style.FILL
    }
    private val surfacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF141414.toInt()
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF3A3A38.toInt()
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val pulsePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = WHITE
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val glyphStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = WHITE
        style = Paint.Style.STROKE
        strokeWidth = dp(1.6f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val iconTintPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = PorterDuffColorFilter(WHITE, PorterDuff.Mode.SRC_IN)
    }

    // A faint dot grid behind the expanded card, like the back of the phone. One small tile that
    // is repeated by a shader, so it costs one draw call.
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        val cell = max(dp(8f).roundToInt(), 4)
        val tile = Bitmap.createBitmap(cell, cell, Bitmap.Config.ARGB_8888)
        val tileCanvas = Canvas(tile)
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1FFFFFFF }
        tileCanvas.drawCircle(cell / 2f, cell / 2f, dp(0.7f), dot)
        shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }
    private var cornerRadius = 0f

    // Reused every frame so drawing never allocates.
    private val pillRect = RectF()
    private val borderRect = RectF()
    private val barRect = RectF()
    private val artRect = RectF()
    private val artSrc = Rect()
    private val artPath = Path()
    private val iconPath = Path()

    // Touch targets of the card that is currently drawn. Cleared at the start of every draw.
    private val prevHit = RectF()
    private val playHit = RectF()
    private val nextHit = RectF()
    private val seekHit = RectF()
    private val bodyHit = RectF()
    private val btnAHit = RectF()
    private val btnBHit = RectF()
    private val rowHits = Array(MAX_ROWS) { RectF() }
    private var rowCount = 0
    private var hitRow = -1
    private var downRow = -1
    private var downRowEvent: IslandEvent? = null
    private var bodyAction: PillAction? = null
    private var btnAAction: PillAction? = null
    private var btnBAction: PillAction? = null
    private var seekBarLeft = 0f
    private var seekBarRight = 0f
    private var seekDurationMs = 0L
    private var seekEnabled = false

    private enum class Mode { EVENT, CALL, MEDIA, POWER, READY }

    private enum class Wing { CALL, LIVE, MEDIA, CHARGING, NONE }

    private enum class Hit { NONE, PREV, PLAY, NEXT, SEEK, BODY, BTN_A, BTN_B, ROW }

    private var eventState: IslandEvent? = null
    private var mediaState: MediaInfo? = null
    private var callState: CallInfo? = null
    private var batteryPercent = -1
    private var charging = false
    private var hint = ""
    private var progress = 0f

    private var mode = Mode.READY
    private var sectionText: CharSequence = ""
    private var primaryDisplay: CharSequence = ""
    private var secondaryDisplay: CharSequence = ""
    private var hintDisplay: CharSequence = ""

    // Recent notifications shown under the main card, with their text prepared once per update.
    private var historyState: List<IslandEvent> = emptyList()

    // A running timer, download or navigation, shown as a strip under the main card.
    private var liveState: LiveInfo? = null
    private var liveShown = false
    private var liveLabel: CharSequence = ""
    private var liveTitle: CharSequence = ""
    private var liveSub: CharSequence = ""
    private var rowEvents: List<IslandEvent> = emptyList()
    private val rowTitles = Array<CharSequence>(MAX_ROWS) { "" }
    private val rowBodies = Array<CharSequence>(MAX_ROWS) { "" }
    private val rowTimes = Array(MAX_ROWS) { "" }

    // Size of the idle pill in dp. The service passes these in from the measured camera cut-out.
    private var idleWidthDp = 52f
    private var idleHeightDp = 36f

    // Android draws the status bar above any overlay, so a touch inside it never reaches this
    // window. The collapsed island therefore reaches down past the status bar: only that lower
    // part ("the handle") can be tapped or dragged.
    private var statusBarDp = 0f

    /** Whether the small side "wings" may appear while something is live. */
    var wingsEnabled = true

    /**
     * Cover mode: the window is above the status bar (accessibility overlay), so the island can
     * hide the status icons, is touchable everywhere and needs no handle.
     */
    private var coverMode = false

    fun setCoverMode(value: Boolean) {
        coverMode = value
        rebuildContent()
        invalidate()
    }

    /** Tap anywhere that is not a control. Also what accessibility "click" triggers. */
    var onToggle: (() -> Unit)? = null
    var onExpand: (() -> Unit)? = null
    var onCollapse: (() -> Unit)? = null
    var onDismiss: (() -> Unit)? = null
    /** Fired after the user presses a control, so the service can extend the idle timer. */
    var onInteraction: (() -> Unit)? = null
    var onAction: ((PillAction) -> Unit)? = null
    /** Fired when a row of the recent-notifications list is tapped. */
    var onOpenNotification: ((IslandEvent) -> Unit)? = null

    val expandProgress: Float
        get() = progress

    init {
        isClickable = true
        isFocusable = true
    }

    fun setGeometry(widthDp: Float, heightDp: Float) {
        idleWidthDp = widthDp
        idleHeightDp = heightDp
        rebuildContent()
        invalidate()
    }

    fun setStatusBarHeight(heightDp: Float) {
        statusBarDp = heightDp
        rebuildContent()
        invalidate()
    }

    fun setIslandState(
        event: IslandEvent?,
        media: MediaInfo?,
        call: CallInfo?,
        batteryPercent: Int,
        charging: Boolean,
        hint: String,
        history: List<IslandEvent> = emptyList(),
        live: LiveInfo? = null
    ) {
        this.liveState = live
        this.historyState = history
        this.eventState = event
        this.mediaState = media
        this.callState = call
        this.batteryPercent = batteryPercent
        this.charging = charging
        this.hint = hint
        rebuildContent()
        updateTicker()
        invalidate()
    }

    /** 0 = collapsed pill, 1 = fully expanded card. Values slightly above 1 give a soft overshoot. */
    fun setExpandProgress(value: Float) {
        val crossed = (progress < 0.05f) != (value < 0.05f)
        progress = value
        // The ticker pauses while the pill is idle; restart it as soon as the card starts opening.
        if (crossed) updateTicker()
        invalidate()
    }

    // ---------------------------------------------------------------------------------------
    // Sizes. The service sizes the overlay window from these, so the window always fits the pill.
    // ---------------------------------------------------------------------------------------

    /** The camera / status-bar band: whichever is taller. Cards start below it. */
    private fun bandDp(): Float = if (coverMode) idleHeightDp else max(idleHeightDp, statusBarDp)

    private fun handleDp(): Float = if (coverMode) 0f else HANDLE_DP

    /** Height of the visible collapsed pill: the band plus the handle below the status bar. */
    fun collapsedHeightDp(): Int = (bandDp() + handleDp()).roundToInt()

    /** The window is a little taller than the pill so the handle is easy to hit with a thumb. */
    fun collapsedWindowHeightDp(): Int = (bandDp() + handleDp() + TOUCH_SLACK_DP).roundToInt()

    /** Wider than the pill itself outside cover mode, so the small handle is easy to hit. */
    fun collapsedWindowWidthDp(): Int =
        if (coverMode) collapsedWidthDp() else max(collapsedWidthDp(), MIN_TOUCH_WIDTH_DP)

    fun collapsedWidthDp(): Int =
        (idleWidthDp + (if (wingsActive()) 2f * wingDp() else 0f)).roundToInt()

    fun expandedWidthDp(): Int {
        val screenDp = resources.displayMetrics.widthPixels / density
        // Nine tenths of the screen, so the card reads like a system panel, but never absurdly
        // wide on a tablet.
        return min(screenDp * EXPANDED_WIDTH_FRACTION, MAX_EXPANDED_WIDTH_DP).roundToInt()
    }

    fun expandedHeightDp(): Int = (bandDp() + 2f + contentHeightDp()).roundToInt()

    private fun contentHeightDp(): Float = primaryHeightDp() + liveHeightDp() + inboxHeightDp()

    private fun liveHeightDp(): Float = when {
        !liveShown -> 0f
        liveState?.kind == LiveKind.PROGRESS -> 78f
        else -> 62f
    }

    private fun primaryHeightDp(): Float = when (mode) {
        Mode.MEDIA -> 128f
        Mode.CALL -> if (callHasButtons()) 104f else 62f
        Mode.READY -> if (showHint()) 82f else 64f
        Mode.POWER -> 64f
        else -> if (eventIsPower()) 76f else 62f
    }

    private fun showHint(): Boolean =
        mode == Mode.READY && hintDisplay.isNotEmpty() && rowEvents.isEmpty() && !liveShown

    /** The recent list sits under music, the clock and charging, never under a call or a preview. */
    private fun inboxHeightDp(): Float =
        if (rowEvents.isEmpty()) 0f else INBOX_HEADER_DP + rowEvents.size * ROW_DP + 8f

    private fun callHasButtons(): Boolean {
        val call = callState ?: return false
        return if (call.state == CallState.INCOMING) {
            call.answer != null && call.decline != null
        } else {
            call.hangUp != null
        }
    }

    /** Timers and progress get wings; turn-by-turn directions are too long for them. */
    private fun liveWingActive(): Boolean {
        val live = liveState
        return live != null && live.kind != LiveKind.NAVIGATION
    }

    private fun hasLiveActivity(): Boolean =
        callState != null || liveWingActive() || mediaState?.playing == true || charging

    // Wings sit beside the camera, in the status bar strip. Outside cover mode the status icons
    // are drawn on top of them, so they only exist in cover mode.
    private fun wingsActive(): Boolean = wingsEnabled && coverMode && hasLiveActivity()

    private fun activeWing(): Wing = when {
        callState != null -> Wing.CALL
        liveWingActive() -> Wing.LIVE
        mediaState?.playing == true -> Wing.MEDIA
        charging -> Wing.CHARGING
        else -> Wing.NONE
    }

    /** An ongoing call shows a timer, which needs a wider wing than the other activities. */
    private fun wingDp(): Float {
        val call = callState
        val live = liveState
        return when {
            call != null -> if (call.state == CallState.ONGOING) 46f else 30f
            live != null && live.kind == LiveKind.TIMER -> 46f
            else -> 30f
        }
    }

    // ---------------------------------------------------------------------------------------
    // Content
    // ---------------------------------------------------------------------------------------

    private fun eventIsPower(): Boolean {
        val kind = eventState?.kind
        return kind == IslandKind.POWER || kind == IslandKind.LOW_BATTERY
    }

    private fun rebuildContent() {
        val activeEvent = eventState
        val activeMedia = mediaState
        val activeCall = callState
        val cardWidth = dp(expandedWidthDp())
        // The camera sits in the middle of the top band, so labels may only use the sides.
        val bandMax = max((cardWidth - dp(idleWidthDp)) / 2f - dp(34), dp(40))
        hintDisplay = ellipsize(hint.uppercase(), hintPaint, cardWidth - dp(32))

        when {
            activeCall != null && activeCall.state == CallState.INCOMING -> buildCall(activeCall, cardWidth, bandMax)
            activeEvent != null -> {
                mode = Mode.EVENT
                sectionText = when {
                    eventIsPower() -> ellipsize("BATTERY", labelPaint, bandMax)
                    activeEvent.title.equals(activeEvent.appName, ignoreCase = true) ->
                        ellipsize("NOTIFICATION", labelPaint, bandMax)
                    else -> ellipsize(activeEvent.appName.uppercase(), labelPaint, bandMax)
                }
                val textWidth = cardWidth - dp(16 + 34 + 12 + 30)
                primaryDisplay = ellipsize(activeEvent.title.ifBlank { activeEvent.appName }, detailPaint, textWidth)
                secondaryDisplay = ellipsize(activeEvent.body.ifBlank { "Open your phone to view it" }, secondaryPaint, textWidth)
            }
            activeCall != null -> buildCall(activeCall, cardWidth, bandMax)
            activeMedia != null -> {
                mode = Mode.MEDIA
                val label = when {
                    !activeMedia.playing -> "PAUSED"
                    activeMedia.appName.isNotBlank() -> activeMedia.appName.uppercase()
                    else -> "NOW PLAYING"
                }
                sectionText = ellipsize(label, labelPaint, bandMax)
                val textWidth = cardWidth - dp(16 + 48 + 12 + 16)
                primaryDisplay = ellipsize(activeMedia.title, detailPaint, textWidth)
                secondaryDisplay = ellipsize(activeMedia.artist.ifBlank { "Unknown artist" }, secondaryPaint, textWidth)
            }
            charging -> {
                mode = Mode.POWER
                sectionText = ellipsize("CHARGING", labelPaint, bandMax)
                primaryDisplay = if (batteryPercent >= 0) "$batteryPercent%" else "--"
                secondaryDisplay = "POWER CONNECTED"
            }
            else -> {
                mode = Mode.READY
                sectionText = ellipsize("NOTHING ISLAND", labelPaint, bandMax)
                val now = Date()
                primaryDisplay = DateFormat.getTimeFormat(context).format(now).uppercase()
                secondaryDisplay = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(now).uppercase()
            }
        }
        buildInbox(cardWidth)
        buildLive(cardWidth)
    }

    private fun buildLive(cardWidth: Float) {
        val live = liveState
        liveShown = live != null && (mode == Mode.MEDIA || mode == Mode.READY || mode == Mode.POWER)
        if (!liveShown || live == null) return
        val word = when (live.kind) {
            LiveKind.TIMER -> "TIMER"
            LiveKind.PROGRESS -> "PROGRESS"
            LiveKind.NAVIGATION -> "NAVIGATION"
        }
        liveLabel = ellipsize("LIVE  /  $word  /  ${live.appName.uppercase()}", labelPaint, cardWidth - dp(32))
        val room = when (live.kind) {
            LiveKind.TIMER -> 100
            LiveKind.PROGRESS -> 52
            LiveKind.NAVIGATION -> 0
        }
        val textWidth = cardWidth - dp(16 + 30 + 12 + 16 + room)
        liveTitle = ellipsize(live.title.ifBlank { live.appName }, detailRowPaint, textWidth)
        val fallback = when (live.kind) {
            LiveKind.TIMER -> if (live.countDown) "Counting down" else "Running"
            LiveKind.PROGRESS -> "In progress"
            LiveKind.NAVIGATION -> "Navigating"
        }
        liveSub = ellipsize(live.text.ifBlank { fallback }, secondaryPaint, textWidth)
    }

    private fun buildInbox(cardWidth: Float) {
        // Hit rectangles are only valid for the list that was last drawn.
        rowCount = 0
        val allowed = mode == Mode.MEDIA || mode == Mode.READY || mode == Mode.POWER
        rowEvents = if (allowed) historyState.take(MAX_ROWS) else emptyList()
        val textWidth = cardWidth - dp(16 + 30 + 12 + 16 + 34)
        val now = System.currentTimeMillis()
        for (i in rowEvents.indices) {
            val ev = rowEvents[i]
            rowTitles[i] = ellipsize(ev.title.ifBlank { ev.appName }, detailRowPaint, textWidth)
            rowBodies[i] = ellipsize(ev.body, secondaryPaint, textWidth)
            rowTimes[i] = relativeTime(now - ev.postedAtMs)
        }
    }

    private fun relativeTime(ageMs: Long): String {
        val minutes = (ageMs / 60_000L).coerceAtLeast(0L)
        return when {
            minutes < 1L -> "NOW"
            minutes < 60L -> minutes.toString() + "M"
            minutes < 24L * 60L -> (minutes / 60L).toString() + "H"
            else -> (minutes / (24L * 60L)).toString() + "D"
        }
    }

    private fun buildCall(call: CallInfo, cardWidth: Float, bandMax: Float) {
        val incoming = call.state == CallState.INCOMING
        mode = Mode.CALL
        sectionText = ellipsize(if (incoming) "INCOMING CALL" else "ON CALL", labelPaint, bandMax)
        val fallback = if (incoming) "Incoming call" else "Call in progress"
        // An ongoing call also shows a dot-matrix timer on the right, which needs its own room.
        val timerRoom = if (incoming) 0 else 78
        val textWidth = cardWidth - dp(16 + 38 + 12 + 16 + timerRoom)
        primaryDisplay = ellipsize(call.name.ifBlank { fallback }, nameTextPaint, textWidth)
        secondaryDisplay = ellipsize(call.appName.uppercase(), monoSmallPaint, textWidth)
    }

    /**
     * Ellipsize on grapheme-safe boundaries. The previous implementation dropped one UTF-16 unit
     * at a time, which could cut an emoji in half and draw a broken glyph before the ellipsis.
     */
    private fun ellipsize(text: String, paint: TextPaint, maxWidth: Float): CharSequence =
        TextUtils.ellipsize(
            text.replace('\n', ' ').replace('\r', ' '),
            paint,
            maxWidth,
            TextUtils.TruncateAt.END
        )

    // ---------------------------------------------------------------------------------------
    // Drawing
    // ---------------------------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val viewWidth = width.toFloat()
        if (viewWidth <= 0f || height <= 0) return

        val p = max(progress, 0f)
        val cx = viewWidth / 2f
        val pillW = lerp(dp(collapsedWidthDp()), dp(expandedWidthDp()), p)
        val pillH = lerp(dp(collapsedHeightDp()), dp(expandedHeightDp()), p)
        pillRect.set(cx - pillW / 2f, 0f, cx + pillW / 2f, pillH)

        val radius = min(pillH / 2f, dp(28f))
        cornerRadius = radius
        canvas.drawRoundRect(pillRect, radius, radius, backgroundPaint)
        // Inset the hairline by half its width so the window edge does not clip it.
        val half = borderPaint.strokeWidth / 2f
        borderRect.set(pillRect.left + half, pillRect.top + half, pillRect.right - half, pillRect.bottom - half)
        val borderRadius = max(radius - half, 0f)
        canvas.drawRoundRect(borderRect, borderRadius, borderRadius, borderPaint)

        canvas.save()
        canvas.clipRect(pillRect)
        val collapsedAlpha = (1f - p * 3f).coerceIn(0f, 1f)
        val expandedAlpha = ((p - 0.4f) / 0.6f).coerceIn(0f, 1f)
        if (collapsedAlpha > 0f) {
            drawLayered(canvas, collapsedAlpha) { drawCollapsed(canvas, cx) }
        }
        if (expandedAlpha > 0f) {
            drawLayered(canvas, expandedAlpha) { drawExpanded(canvas, cx) }
        }
        canvas.restore()
    }

    private inline fun drawLayered(canvas: Canvas, alpha: Float, block: () -> Unit) {
        if (alpha >= 0.99f) {
            block()
            return
        }
        val saved = canvas.saveLayerAlpha(pillRect, (alpha * 255f).toInt())
        block()
        canvas.restoreToCount(saved)
    }

    /** Idle is a plain black pill around the camera. Wings only appear while something is live. */
    private fun drawCollapsed(canvas: Canvas, cx: Float) {
        if (!coverMode) drawHandle(canvas, cx)

        if (!wingsEnabled || !coverMode) return
        val wing = activeWing()
        if (wing == Wing.NONE) return
        val totalWidth = dp(collapsedWidthDp())
        val left = cx - totalWidth / 2f
        val right = left + totalWidth
        // Wing content is centred on the camera, which is the middle of the idle pill.
        val centerY = dp(idleHeightDp) / 2f
        val wingWidth = dp(wingDp())
        val leftCenter = left + wingWidth / 2f
        val rightCenter = right - wingWidth / 2f

        when (wing) {
            Wing.CALL -> {
                val call = callState
                val incoming = call != null && call.state == CallState.INCOMING
                val signal = if (incoming) redPaint else whitePaint
                val pulse = (SystemClock.uptimeMillis() % 1400L) / 1400f
                pulsePaint.color = if (incoming) RED else WHITE
                pulsePaint.alpha = ((1f - pulse) * 200f).toInt()
                canvas.drawCircle(leftCenter, centerY, dp(3f) + dp(5f) * pulse, pulsePaint)
                canvas.drawCircle(leftCenter, centerY, dp(2.6f), signal)
                if (call != null && call.state == CallState.ONGOING) {
                    wingTextPaint.color = WHITE
                    canvas.drawText(elapsedText(call.startedAtMs), rightCenter, baselineFor(wingTextPaint, centerY), wingTextPaint)
                } else {
                    wingTextPaint.color = RED
                    canvas.drawText("CALL", rightCenter, baselineFor(wingTextPaint, centerY), wingTextPaint)
                }
            }
            Wing.MEDIA -> {
                val media = mediaState
                val artSize = dp(18f)
                drawArt(canvas, media?.art, leftCenter - artSize / 2f, centerY - artSize / 2f, artSize, dp(5f))
                drawEqualizer(canvas, rightCenter, centerY)
            }
            Wing.LIVE -> {
                val live = liveState
                val pulse = (SystemClock.uptimeMillis() % 1400L) / 1400f
                pulsePaint.color = WHITE
                pulsePaint.alpha = ((1f - pulse) * 200f).toInt()
                canvas.drawCircle(leftCenter, centerY, dp(3f) + dp(5f) * pulse, pulsePaint)
                canvas.drawCircle(leftCenter, centerY, dp(2.6f), whitePaint)
                if (live != null) {
                    wingTextPaint.color = WHITE
                    canvas.drawText(liveWingText(live), rightCenter, baselineFor(wingTextPaint, centerY), wingTextPaint)
                }
            }
            Wing.CHARGING -> {
                if (batteryPercent >= 0) {
                    wingTextPaint.color = WHITE
                    canvas.drawText(batteryPercent.toString(), leftCenter, baselineFor(wingTextPaint, centerY), wingTextPaint)
                } else {
                    drawDotMatrix(canvas, leftCenter, centerY, compact = true)
                }
                drawBolt(canvas, rightCenter, centerY, dp(7f))
            }
            else -> Unit
        }
    }

    /**
     * The handle: three dots in the part below the status bar, where taps do work. They also
     * double as the live indicator: they ripple white for music, pulse for a call and turn red
     * while charging.
     */
    private fun drawHandle(canvas: Canvas, cx: Float) {
        val handleY = dp(bandDp()) + dp(HANDLE_DP) / 2f
        val wing = activeWing()
        val t = (SystemClock.uptimeMillis() % 100_000L) / 1000f
        for (i in -1..1) {
            var radius = dp(1.2f)
            var paint = dimDotPaint
            when (wing) {
                Wing.MEDIA -> {
                    paint = whitePaint
                    radius += dp(0.9f) * ((sin(t * 6f + i * 1.9f) + 1f) / 2f)
                }
                Wing.LIVE -> {
                    paint = whitePaint
                    radius += dp(0.9f) * ((sin(t * 4f) + 1f) / 2f)
                }
                Wing.CALL -> {
                    val incoming = callState?.state == CallState.INCOMING
                    paint = if (incoming) redPaint else whitePaint
                    radius += dp(0.9f) * ((sin(t * 4f) + 1f) / 2f)
                }
                Wing.CHARGING -> paint = redPaint
                else -> Unit
            }
            canvas.drawCircle(cx + i * dp(5f), handleY, radius, paint)
        }
        // A red dot beside the grip while there are notifications waiting in the island.
        if (historyState.isNotEmpty()) canvas.drawCircle(cx + dp(14f), handleY, dp(1.8f), redPaint)
    }

    private fun drawExpanded(canvas: Canvas, cx: Float) {
        val cardWidth = dp(expandedWidthDp())
        val left = cx - cardWidth / 2f
        val right = left + cardWidth
        // The label row is centred on the camera; the card content starts below the status bar.
        val bandCenter = dp(idleHeightDp) / 2f
        clearHits()

        canvas.drawRoundRect(pillRect, cornerRadius, cornerRadius, gridPaint)

        // Top band: signal dot and label on the left, dot matrix on the right. The middle stays
        // clear for the camera. Only in cover mode: otherwise Android draws the status icons on
        // top of this band and they would collide with the label.
        if (coverMode) {
            canvas.drawCircle(left + dp(20f), bandCenter, dp(2.2f), redPaint)
            canvas.drawText(sectionText, 0, sectionText.length, left + dp(30f), baselineFor(labelPaint, bandCenter), labelPaint)
            drawDotMatrix(canvas, right - dp(22f), bandCenter, compact = false)
        }

        val top = dp(bandDp()) + dp(2f)
        when (mode) {
            Mode.MEDIA -> drawMediaCard(canvas, left, right, top)
            Mode.CALL -> drawCallCard(canvas, left, right, top)
            Mode.EVENT -> drawEventCard(canvas, left, right, top)
            else -> drawInfoCard(canvas, left, right, top)
        }
        val liveTop = top + dp(primaryHeightDp())
        if (liveShown) drawLive(canvas, left, right, liveTop)
        if (rowEvents.isNotEmpty()) drawInbox(canvas, left, right, liveTop + dp(liveHeightDp()))
    }

    /** A running timer, download or navigation: dotted divider, label, badge, text and a big readout. */
    private fun drawLive(canvas: Canvas, left: Float, right: Float, top: Float) {
        val live = liveState ?: return
        var x = left + dp(16f)
        val dividerEnd = right - dp(16f)
        while (x <= dividerEnd) {
            canvas.drawCircle(x, top + dp(1f), dp(0.8f), offDotPaint)
            x += dp(6f)
        }
        canvas.drawText(liveLabel, 0, liveLabel.length, left + dp(16f), baselineFor(labelPaint, top + dp(16f)), labelPaint)

        val badge = dp(30f)
        val badgeLeft = left + dp(16f)
        drawBadge(canvas, badgeLeft, top + dp(28f), badge, live.icon, live.appName, bolt = false)
        val textX = badgeLeft + badge + dp(12f)
        canvas.drawText(liveTitle, 0, liveTitle.length, textX, top + dp(39f), detailRowPaint)
        canvas.drawText(liveSub, 0, liveSub.length, textX, top + dp(54f), secondaryPaint)

        val centerY = top + dp(43f)
        when (live.kind) {
            LiveKind.TIMER -> DotFont.draw(
                canvas, liveClockText(live), right - dp(16f), centerY,
                dp(2.4f), dp(0.9f), whitePaint, DotFont.ALIGN_RIGHT
            )
            LiveKind.PROGRESS -> {
                val percent = (live.progress.coerceAtLeast(0f) * 100f).roundToInt().toString() + "%"
                DotFont.draw(canvas, percent, right - dp(16f), centerY, dp(2.4f), dp(0.9f), whitePaint, DotFont.ALIGN_RIGHT)
                drawDotMeter(canvas, left + dp(16f), right - dp(16f), top + dp(70f), live.progress, whitePaint, false)
            }
            LiveKind.NAVIGATION -> Unit
        }
        if (live.open != null) {
            btnAHit.set(left, top + dp(20f), right, top + dp(liveHeightDp()))
            btnAAction = PillAction.OPEN_LIVE
        }
    }

    /** Recent notifications: a dotted divider, a small header with CLEAR, then up to three rows. */
    private fun drawInbox(canvas: Canvas, left: Float, right: Float, top: Float) {
        var x = left + dp(16f)
        val dividerEnd = right - dp(16f)
        while (x <= dividerEnd) {
            canvas.drawCircle(x, top + dp(1f), dp(0.8f), offDotPaint)
            x += dp(6f)
        }
        val headerY = top + dp(16f)
        val total = historyState.size
        canvas.drawText("RECENT  /  $total", left + dp(16f), baselineFor(labelPaint, headerY), labelPaint)
        canvas.drawText("CLEAR", right - dp(16f), baselineFor(clearPaint, headerY), clearPaint)
        btnBHit.set(right - dp(84f), top, right, top + dp(INBOX_HEADER_DP))
        btnBAction = PillAction.CLEAR_HISTORY

        var y = top + dp(INBOX_HEADER_DP)
        val badge = dp(30f)
        val textX = left + dp(16f) + badge + dp(12f)
        for (i in rowEvents.indices) {
            val ev = rowEvents[i]
            val rowHeight = dp(ROW_DP)
            rowHits[i].set(left, y, right, y + rowHeight)
            rowCount = i + 1
            drawBadge(canvas, left + dp(16f), y + (rowHeight - badge) / 2f, badge, ev.icon, ev.appName, bolt = false)
            val title = rowTitles[i]
            val body = rowBodies[i]
            canvas.drawText(title, 0, title.length, textX, y + dp(20f), detailRowPaint)
            canvas.drawText(body, 0, body.length, textX, y + dp(36f), secondaryPaint)
            canvas.drawText(rowTimes[i], right - dp(16f), y + dp(20f), monoRightPaint)
            y += rowHeight
        }
    }

    private fun clearHits() {
        prevHit.setEmpty()
        playHit.setEmpty()
        nextHit.setEmpty()
        seekHit.setEmpty()
        bodyHit.setEmpty()
        btnAHit.setEmpty()
        btnBHit.setEmpty()
        bodyAction = null
        btnAAction = null
        btnBAction = null
        for (r in rowHits) r.setEmpty()
        rowCount = 0
        seekEnabled = false
    }

    private fun drawEventCard(canvas: Canvas, left: Float, right: Float, top: Float) {
        val activeEvent = eventState
        val badge = dp(34f)
        val badgeLeft = left + dp(16f)
        val badgeTop = top + dp(10f)
        if (eventIsPower()) {
            drawBadge(canvas, badgeLeft, badgeTop, badge, null, "", bolt = true)
        } else {
            drawBadge(canvas, badgeLeft, badgeTop, badge, activeEvent?.icon, activeEvent?.appName.orEmpty(), bolt = false)
        }
        val textX = badgeLeft + badge + dp(12f)
        canvas.drawText(primaryDisplay, 0, primaryDisplay.length, textX, top + dp(26f), detailPaint)
        canvas.drawText(secondaryDisplay, 0, secondaryDisplay.length, textX, top + dp(44f), secondaryPaint)

        if (eventIsPower()) {
            if (batteryPercent >= 0) {
                drawDotMeter(canvas, left + dp(16f), right - dp(16f), top + dp(62f), batteryPercent / 100f, meterPaint(), false)
            }
        } else {
            // The unread signal.
            canvas.drawCircle(right - dp(20f), top + dp(27f), dp(2.6f), redPaint)
        }
        if (activeEvent != null && activeEvent.open != null) {
            bodyHit.set(left, top, right, top + dp(contentHeightDp()))
            bodyAction = PillAction.OPEN_EVENT
        }
    }

    private fun meterPaint(): Paint = if (batteryPercent in 0..20 && !charging) redPaint else whitePaint

    private fun drawInfoCard(canvas: Canvas, left: Float, right: Float, top: Float) {
        val spacing = dp(3.2f)
        val dot = dp(1.2f)
        val centerY = top + dp(24f)
        DotFont.draw(canvas, primaryDisplay, left + dp(16f), centerY, spacing, dot, whitePaint, DotFont.ALIGN_LEFT)
        if (mode == Mode.POWER) {
            val boltX = left + dp(16f) + DotFont.width(primaryDisplay, spacing) + dp(16f)
            drawBolt(canvas, boltX, centerY, dp(8f))
            canvas.drawText(secondaryDisplay, 0, secondaryDisplay.length, right - dp(16f), baselineFor(monoRightPaint, centerY), monoRightPaint)
        } else {
            canvas.drawText(secondaryDisplay, 0, secondaryDisplay.length, right - dp(16f), baselineFor(dateRightPaint, centerY - dp(7f)), dateRightPaint)
            if (batteryPercent >= 0) {
                val percent = "$batteryPercent%"
                canvas.drawText(percent, right - dp(16f), baselineFor(monoRightPaint, centerY + dp(8f)), monoRightPaint)
            }
        }
        if (batteryPercent >= 0) {
            drawDotMeter(canvas, left + dp(16f), right - dp(16f), top + dp(50f), batteryPercent / 100f, meterPaint(), false)
        }
        if (showHint()) {
            canvas.drawText(hintDisplay, 0, hintDisplay.length, left + dp(16f), top + dp(70f), hintPaint)
        }
    }

    private fun drawCallCard(canvas: Canvas, left: Float, right: Float, top: Float) {
        val call = callState ?: return
        val incoming = call.state == CallState.INCOMING
        val badge = dp(38f)
        val badgeLeft = left + dp(16f)
        val badgeTop = top + dp(4f)
        drawBadge(canvas, badgeLeft, badgeTop, badge, null, call.name, bolt = false)
        val textX = badgeLeft + badge + dp(12f)
        canvas.drawText(primaryDisplay, 0, primaryDisplay.length, textX, top + dp(21f), nameTextPaint)
        canvas.drawText(secondaryDisplay, 0, secondaryDisplay.length, textX, top + dp(38f), monoSmallPaint)
        if (!incoming) {
            DotFont.draw(
                canvas, elapsedText(call.startedAtMs), right - dp(16f), top + dp(23f),
                dp(2.6f), dp(0.95f), whitePaint, DotFont.ALIGN_RIGHT
            )
        }
        if (call.open != null) {
            bodyHit.set(left, top, right, top + dp(50f))
            bodyAction = PillAction.OPEN_CALL
        }

        if (!callHasButtons()) return
        val buttonTop = top + dp(54f)
        val buttonHeight = dp(38f)
        if (incoming) {
            val gap = dp(10f)
            val half = (right - left - dp(32f) - gap) / 2f
            btnAHit.set(left + dp(16f), buttonTop, left + dp(16f) + half, buttonTop + buttonHeight)
            btnBHit.set(btnAHit.right + gap, buttonTop, right - dp(16f), buttonTop + buttonHeight)
            btnAAction = PillAction.DECLINE
            btnBAction = PillAction.ANSWER
            drawPillButton(canvas, btnAHit, "DECLINE", redPaint, WHITE)
            drawPillButton(canvas, btnBHit, "ANSWER", whitePaint, BLACK)
        } else {
            btnBHit.set(left + dp(16f), buttonTop, right - dp(16f), buttonTop + buttonHeight)
            btnBAction = PillAction.HANG_UP
            drawPillButton(canvas, btnBHit, "HANG UP", redPaint, WHITE)
        }
    }

    private fun drawPillButton(canvas: Canvas, rect: RectF, label: String, background: Paint, textColor: Int) {
        val radius = rect.height() / 2f
        canvas.drawRoundRect(rect, radius, radius, background)
        buttonTextPaint.color = textColor
        canvas.drawText(label, rect.centerX(), baselineFor(buttonTextPaint, rect.centerY()), buttonTextPaint)
    }

    /**
     * A round badge: the app's own small icon in white when Android gave us one, otherwise the
     * first letter in dot matrix. [bolt] draws the power glyph instead.
     */
    private fun drawBadge(canvas: Canvas, left: Float, top: Float, size: Float, icon: Bitmap?, name: String, bolt: Boolean) {
        val cx = left + size / 2f
        val cy = top + size / 2f
        canvas.drawCircle(cx, cy, size / 2f, surfacePaint)
        canvas.drawCircle(cx, cy, size / 2f - ringPaint.strokeWidth / 2f, ringPaint)
        if (bolt) {
            drawBolt(canvas, cx, cy, size * 0.26f)
            return
        }
        if (icon != null) {
            val half = size * 0.3f
            artRect.set(cx - half, cy - half, cx + half, cy + half)
            artSrc.set(0, 0, icon.width, icon.height)
            canvas.drawBitmap(icon, artSrc, artRect, iconTintPaint)
            return
        }
        val initial = name.trim().firstOrNull { it.isLetterOrDigit() }
        if (initial != null) {
            DotFont.draw(canvas, initial.toString(), cx, cy, size * 0.065f, size * 0.026f, whitePaint, DotFont.ALIGN_CENTER)
        } else {
            drawDotMatrix(canvas, cx, cy, compact = true)
        }
    }

    private fun drawMediaCard(canvas: Canvas, left: Float, right: Float, top: Float) {
        val media = mediaState ?: return

        val artSize = dp(48f)
        val artLeft = left + dp(16f)
        val artTop = top + dp(4f)
        drawArt(canvas, media.art, artLeft, artTop, artSize, dp(12f))
        val textX = artLeft + artSize + dp(12f)
        canvas.drawText(primaryDisplay, 0, primaryDisplay.length, textX, artTop + dp(20f), detailPaint)
        canvas.drawText(secondaryDisplay, 0, secondaryDisplay.length, textX, artTop + dp(39f), secondaryPaint)
        // Tapping the cover or the title opens the player app.
        bodyHit.set(left, artTop - dp(2f), right, artTop + artSize + dp(4f))
        bodyAction = PillAction.OPEN_PLAYER

        val barY = artTop + artSize + dp(16f)
        val barLeft = left + dp(16f) + dp(34f)
        val barRight = right - dp(16f) - dp(34f)
        val duration = media.durationMs
        val fraction = displayedFraction(media)
        val shownMs = if (duration > 0L) (fraction * duration).toLong() else 0L
        val leftTime = formatMs(shownMs)
        canvas.drawText(leftTime, left + dp(16f), baselineFor(monoSmallPaint, barY), monoSmallPaint)
        if (duration > 0L) {
            canvas.drawText(formatMs(duration), right - dp(16f), baselineFor(monoRightPaint, barY), monoRightPaint)
        }
        drawDotMeter(canvas, barLeft, barRight, barY, fraction, whitePaint, duration > 0L && media.canSeek)
        if (duration > 0L) {
            seekBarLeft = barLeft
            seekBarRight = barRight
            seekDurationMs = duration
            seekEnabled = media.canSeek
            seekHit.set(barLeft - dp(12f), barY - dp(16f), barRight + dp(12f), barY + dp(16f))
        }

        drawMediaControls(canvas, (left + right) / 2f, barY + dp(32f), media)
    }

    /**
     * A row of dots instead of a bar: lit up to [fraction], dim after. With [thumb] a red dot
     * marks the exact position and grows while the finger is on it.
     */
    private fun drawDotMeter(canvas: Canvas, left: Float, right: Float, cy: Float, fraction: Float, lit: Paint, thumb: Boolean) {
        val span = right - left
        if (span <= 0f) return
        val count = (span / dp(6f)).toInt().coerceAtLeast(2)
        val step = span / (count - 1)
        val clamped = fraction.coerceIn(0f, 1f)
        val reached = clamped * (count - 1)
        val radius = dp(1.5f)
        for (i in 0 until count) {
            canvas.drawCircle(left + i * step, cy, radius, if (i <= reached) lit else offDotPaint)
        }
        if (thumb) {
            canvas.drawCircle(left + span * clamped, cy, if (scrubbing) dp(6f) else dp(4f), redPaint)
        }
    }

    private fun drawMediaControls(canvas: Canvas, centerX: Float, cy: Float, media: MediaInfo) {
        val prevX = centerX - dp(76f)
        val nextX = centerX + dp(76f)
        val hitHalfW = dp(30f)
        val hitHalfH = dp(20f)
        nextHit.set(nextX - hitHalfW, cy - hitHalfH, nextX + hitHalfW, cy + hitHalfH)
        playHit.set(centerX - hitHalfW, cy - hitHalfH, centerX + hitHalfW, cy + hitHalfH)
        prevHit.set(prevX - hitHalfW, cy - hitHalfH, prevX + hitHalfW, cy + hitHalfH)

        drawSkip(canvas, prevX, cy, forward = false)
        drawSkip(canvas, nextX, cy, forward = true)

        canvas.drawCircle(centerX, cy, dp(19f), whitePaint)
        if (media.playing) {
            canvas.drawRoundRect(centerX - dp(6f), cy - dp(7f), centerX - dp(2.2f), cy + dp(7f), dp(1f), dp(1f), blackPaint)
            canvas.drawRoundRect(centerX + dp(2.2f), cy - dp(7f), centerX + dp(6f), cy + dp(7f), dp(1f), dp(1f), blackPaint)
        } else {
            iconPath.rewind()
            iconPath.moveTo(centerX - dp(4f), cy - dp(7.5f))
            iconPath.lineTo(centerX + dp(7f), cy)
            iconPath.lineTo(centerX - dp(4f), cy + dp(7.5f))
            iconPath.close()
            canvas.drawPath(iconPath, blackPaint)
        }
    }

    /** Outline skip icon: a thin triangle and a bar, like the glyphs on the phone. */
    private fun drawSkip(canvas: Canvas, cx: Float, cy: Float, forward: Boolean) {
        val s = if (forward) 1f else -1f
        iconPath.rewind()
        iconPath.moveTo(cx - s * dp(6f), cy - dp(7f))
        iconPath.lineTo(cx + s * dp(4f), cy)
        iconPath.lineTo(cx - s * dp(6f), cy + dp(7f))
        iconPath.close()
        canvas.drawPath(iconPath, glyphStrokePaint)
        canvas.drawLine(cx + s * dp(8f), cy - dp(7f), cx + s * dp(8f), cy + dp(7f), glyphStrokePaint)
    }

    /** Rounded cover art with a hairline, or a dot-matrix tile when the player gave no picture. */
    private fun drawArt(canvas: Canvas, bitmap: Bitmap?, left: Float, top: Float, size: Float, radius: Float) {
        artRect.set(left, top, left + size, top + size)
        if (bitmap == null) {
            canvas.drawRoundRect(artRect, radius, radius, surfacePaint)
            canvas.drawRoundRect(artRect, radius, radius, ringPaint)
            drawDotMatrix(canvas, left + size / 2f, top + size / 2f, compact = size < dp(30f))
            return
        }
        artPath.rewind()
        artPath.addRoundRect(artRect, radius, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(artPath)
        artSrc.set(0, 0, bitmap.width, bitmap.height)
        canvas.drawBitmap(bitmap, artSrc, artRect, artPaint)
        canvas.restore()
        canvas.drawRoundRect(artRect, radius, radius, ringPaint)
    }

    // While the finger is on the bar, or just after it lifts, show where the user put it rather
    // than the player's old position, so the bar does not jump back before the player catches up.
    private fun displayedFraction(media: MediaInfo): Float {
        if (scrubbing) return scrubFraction
        if (SystemClock.uptimeMillis() < seekHoldUntil) return seekHoldFraction
        return mediaFraction(media)
    }

    private fun mediaFraction(media: MediaInfo): Float {
        if (media.durationMs <= 0L) return 0f
        var position = media.positionMs.coerceAtLeast(0L)
        if (media.playing) {
            position += ((SystemClock.elapsedRealtime() - media.updatedAtMs) * media.speed).toLong()
        }
        return (position.toFloat() / media.durationMs.toFloat()).coerceIn(0f, 1f)
    }

    /** Three columns of dots that rise and fall; the top lit dot of each column is red. */
    private fun drawEqualizer(canvas: Canvas, centerX: Float, centerY: Float) {
        val spacing = dp(3.2f)
        val radius = dp(1.05f)
        val rows = 5
        val t = (SystemClock.uptimeMillis() % 100_000L) / 1000f
        for (i in 0..2) {
            val wave = (sin(t * (5.5f + i * 1.7f) + i * 1.9f) + 1f) / 2f
            val lit = 1 + (wave * (rows - 1)).toInt()
            val x = centerX + (i - 1) * spacing
            for (row in 0 until rows) {
                val y = centerY + ((rows - 1) / 2f - row) * spacing
                val paint = when {
                    row == lit - 1 -> redPaint
                    row < lit -> whitePaint
                    else -> offDotPaint
                }
                canvas.drawCircle(x, y, radius, paint)
            }
        }
    }

    private fun drawDotMatrix(canvas: Canvas, centerX: Float, centerY: Float, compact: Boolean) {
        val spacing = if (compact) dp(4.6f) else dp(5.5f)
        val radius = if (compact) dp(1.05f) else dp(1.3f)
        val startX = centerX - spacing
        val startY = centerY - spacing
        for (row in 0..2) {
            for (column in 0..2) {
                val isAccent = (row == 0 && column == 2) || (row == 2 && column == 0)
                val paint = when {
                    isAccent && !compact -> redPaint
                    row == 1 && column == 1 -> whitePaint
                    else -> dimDotPaint
                }
                canvas.drawCircle(startX + column * spacing, startY + row * spacing, radius, paint)
            }
        }
    }

    private fun drawBolt(canvas: Canvas, centerX: Float, centerY: Float, size: Float) {
        iconPath.rewind()
        iconPath.moveTo(centerX + size * 0.08f, centerY - size)
        iconPath.lineTo(centerX - size * 0.55f, centerY + size * 0.05f)
        iconPath.lineTo(centerX - size * 0.04f, centerY + size * 0.05f)
        iconPath.lineTo(centerX - size * 0.18f, centerY + size)
        iconPath.lineTo(centerX + size * 0.58f, centerY - size * 0.18f)
        iconPath.lineTo(centerX + size * 0.08f, centerY - size * 0.18f)
        iconPath.close()
        canvas.drawPath(iconPath, redPaint)
    }

    private fun formatMs(ms: Long): String {
        val total = (ms / 1000L).coerceAtLeast(0L)
        val minutes = total / 60L
        val seconds = total % 60L
        return minutes.toString() + ":" + seconds.toString().padStart(2, '0')
    }

    private fun elapsedText(startedAtMs: Long): String =
        clockText(((System.currentTimeMillis() - startedAtMs) / 1000L).coerceAtLeast(0L))

    /** The clock a timer shows: counting up from its start, or down to its end. */
    private fun liveClockText(live: LiveInfo): String {
        val now = System.currentTimeMillis()
        val seconds = if (live.countDown) (live.chronoBaseMs - now) / 1000L else (now - live.chronoBaseMs) / 1000L
        return clockText(seconds.coerceAtLeast(0L))
    }

    private fun liveWingText(live: LiveInfo): String =
        if (live.kind == LiveKind.PROGRESS) {
            (live.progress.coerceAtLeast(0f) * 100f).roundToInt().toString() + "%"
        } else {
            liveClockText(live)
        }

    private fun clockText(total: Long): String {
        val hours = total / 3600L
        val minutes = (total % 3600L) / 60L
        val seconds = total % 60L
        val mm = minutes.toString().padStart(2, '0')
        val ss = seconds.toString().padStart(2, '0')
        return if (hours > 0L) hours.toString() + ":" + mm + ":" + ss else mm + ":" + ss
    }

    /** Baseline that vertically centres a line of text on [centerY]. */
    private fun baselineFor(paint: Paint, centerY: Float): Float =
        centerY - (paint.ascent() + paint.descent()) / 2f

    // ---------------------------------------------------------------------------------------
    // Ticker. Runs only while something animates: the equaliser, the progress bar or a call timer.
    // ---------------------------------------------------------------------------------------

    private var ticking = false

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!shouldTick()) {
                ticking = false
                return
            }
            invalidate()
            postDelayed(this, tickInterval())
        }
    }

    private fun shouldTick(): Boolean {
        if (!isAttachedToWindow || visibility != VISIBLE) return false
        if (progress < 0.05f && !wingsActive() && !(!coverMode && hasLiveActivity())) return false
        val media = mediaState
        val call = callState
        return (media != null && media.playing) ||
            (call != null && call.state == CallState.ONGOING) ||
            liveState?.kind == LiveKind.TIMER
    }

    private fun tickInterval(): Long = when {
        progress > 0.5f -> TICK_EXPANDED_MS
        mediaState?.playing == true -> TICK_INTERVAL_MS
        else -> TICK_CALL_MS
    }

    private fun updateTicker() {
        if (shouldTick()) {
            if (!ticking) {
                ticking = true
                post(tickRunnable)
            }
        } else if (ticking) {
            removeCallbacks(tickRunnable)
            ticking = false
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateTicker()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tickRunnable)
        removeCallbacks(longPressRunnable)
        ticking = false
        super.onDetachedFromWindow()
    }

    // ---------------------------------------------------------------------------------------
    // Touch: tap, long-press to dismiss, swipe down/up to expand/collapse, card controls,
    // and dragging the music progress bar.
    // ---------------------------------------------------------------------------------------

    private var downX = 0f
    private var downY = 0f
    private var downHit = Hit.NONE
    private var gestureHandled = false
    private var scrubbing = false
    private var scrubFraction = 0f
    private var seekHoldUntil = 0L
    private var seekHoldFraction = 0f

    private val longPressRunnable = Runnable {
        gestureHandled = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onDismiss?.invoke()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                gestureHandled = false
                scrubbing = false
                downHit = if (progress >= 0.8f) hitAt(event.x, event.y) else Hit.NONE
                downRow = if (downHit == Hit.ROW) hitRow else -1
                downRowEvent = if (downHit == Hit.ROW) rowEvents.getOrNull(hitRow) else null
                if (downHit == Hit.SEEK) {
                    // A bar that cannot seek still swallows the touch so it does not collapse the card.
                    gestureHandled = true
                    if (seekEnabled) {
                        scrubbing = true
                        scrubFraction = fractionAt(event.x)
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        invalidate()
                    }
                    return true
                }
                postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout().toLong())
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (scrubbing) {
                    scrubFraction = fractionAt(event.x)
                    invalidate()
                    return true
                }
                val dx = event.x - downX
                val dy = event.y - downY
                if (!gestureHandled && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                    removeCallbacks(longPressRunnable)
                }
                if (!gestureHandled && abs(dy) > dp(14f) && abs(dy) > abs(dx)) {
                    gestureHandled = true
                    removeCallbacks(longPressRunnable)
                    if (dy > 0f) onExpand?.invoke() else onCollapse?.invoke()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPressRunnable)
                if (scrubbing) {
                    scrubbing = false
                    if (seekDurationMs > 0L) {
                        seekHoldFraction = scrubFraction
                        seekHoldUntil = SystemClock.uptimeMillis() + SEEK_HOLD_MS
                        IslandBus.mediaActions?.seekTo((scrubFraction * seekDurationMs).toLong())
                    }
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onInteraction?.invoke()
                    invalidate()
                    return true
                }
                val stayedPut = abs(event.x - downX) <= touchSlop && abs(event.y - downY) <= touchSlop
                if (!gestureHandled && stayedPut) handleTap(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                scrubbing = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun rowAt(x: Float, y: Float): Int {
        for (i in 0 until rowCount) if (rowHits[i].contains(x, y)) return i
        return -1
    }

    private fun hitAt(x: Float, y: Float): Hit = when {
        rowAt(x, y).also { hitRow = it } >= 0 -> Hit.ROW
        seekHit.contains(x, y) -> Hit.SEEK
        playHit.contains(x, y) -> Hit.PLAY
        nextHit.contains(x, y) -> Hit.NEXT
        prevHit.contains(x, y) -> Hit.PREV
        btnAHit.contains(x, y) -> Hit.BTN_A
        btnBHit.contains(x, y) -> Hit.BTN_B
        bodyHit.contains(x, y) -> Hit.BODY
        else -> Hit.NONE
    }

    private fun fractionAt(x: Float): Float {
        val span = seekBarRight - seekBarLeft
        if (span <= 0f) return 0f
        return ((x - seekBarLeft) / span).coerceIn(0f, 1f)
    }

    private fun handleTap(x: Float, y: Float) {
        val hit = if (progress >= 0.8f) hitAt(x, y) else Hit.NONE
        // The finger must lift on the same control it went down on.
        if (hit != Hit.NONE && hit == downHit) {
            val handled = when (hit) {
                Hit.PLAY -> {
                    IslandBus.mediaActions?.togglePlayPause()
                    true
                }
                Hit.NEXT -> {
                    IslandBus.mediaActions?.skipNext()
                    true
                }
                Hit.PREV -> {
                    IslandBus.mediaActions?.skipPrevious()
                    true
                }
                Hit.BTN_A -> dispatch(btnAAction)
                Hit.BTN_B -> dispatch(btnBAction)
                Hit.BODY -> dispatch(bodyAction)
                Hit.ROW -> {
                    val ev = rowEvents.getOrNull(hitRow)
                    if (ev != null && ev === downRowEvent) {
                        onOpenNotification?.invoke(ev)
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
            if (handled) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onInteraction?.invoke()
                return
            }
        }
        performClick()
    }

    private fun dispatch(action: PillAction?): Boolean {
        if (action == null) return false
        onAction?.invoke(action)
        return true
    }

    override fun performClick(): Boolean {
        onToggle?.invoke()
        return super.performClick()
    }

    // ---------------------------------------------------------------------------------------

    private fun textPaint(color: Int, sizeDp: Float, typeface: Typeface): TextPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            // dp, not sp: the overlay uses a fixed layout, so it must not grow with font scale.
            textSize = dp(sizeDp)
            this.typeface = typeface
            style = Paint.Style.FILL
        }

    private fun lerp(from: Float, to: Float, t: Float): Float = from + (to - from) * t

    private fun dp(value: Float): Float = value * density

    private fun dp(value: Int): Float = value * density

    companion object {
        const val EXPANDED_WIDTH_FRACTION = 0.9f
        const val MAX_EXPANDED_WIDTH_DP = 520f
        private const val MAX_ROWS = 5
        private const val ROW_DP = 46f
        private const val INBOX_HEADER_DP = 30f

        /** Transparent slack around the card so the overshoot is not clipped by the window. */
        const val WINDOW_MARGIN_X_DP = 12
        const val WINDOW_MARGIN_Y_DP = 8

        /** How far the collapsed pill reaches below the status bar, and the extra touch margin. */
        private const val HANDLE_DP = 10f
        private const val TOUCH_SLACK_DP = 6f
        private const val MIN_TOUCH_WIDTH_DP = 64

        // Nothing's palette: black, white, one signal red and a few greys.
        private const val BLACK = 0xFF000000.toInt()
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val RED = 0xFFD71921.toInt()
        private const val GREY = 0xFF8A8A87.toInt()
        private const val GREY_LIGHT = 0xFFB4B4B0.toInt()
        private const val TICK_INTERVAL_MS = 66L
        private const val TICK_EXPANDED_MS = 200L
        private const val TICK_CALL_MS = 500L
        private const val SEEK_HOLD_MS = 900L
    }
}
