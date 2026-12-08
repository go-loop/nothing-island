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
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Things the island asks the service to do on the user's behalf. */
enum class PillAction { ANSWER, DECLINE, HANG_UP, OPEN_CALL, OPEN_EVENT, OPEN_PLAYER, CLEAR_HISTORY, OPEN_LIVE, OPEN_HEADPHONES, TOGGLE_TORCH, TOGGLE_RINGER, TOGGLE_FOCUS }

/** Which of the island's two windows a view is drawing. See [StageChoreographer]. */
enum class PillRole { REST, STAGE }

/**
 * A Dynamic-Island-style overlay with two looks (see [IslandStyle]): clean pure black with the
 * system font, or the earlier dot-matrix look. One accent colour carries every signal.
 *
 * Two instances exist at runtime. The REST view is the collapsed pill: small, always on screen,
 * and the thing you touch. The STAGE view is a wider, temporary window in which every motion is
 * drawn: opening, closing, dragging, the wings growing. Splitting it this way means no visible
 * window is ever resized horizontally (the cause of the old "jump to the left" on collapse).
 *
 * Motion is physics, not easing. The shape, the card height, the wings and the content fade are
 * independent springs, so the card can be grabbed mid-flight, flung, or reversed without a jump,
 * and a fast gesture arrives sooner than a slow one.
 */
class IslandPillView(context: Context, val role: PillRole = PillRole.STAGE) : View(context) {
    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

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
    private val detailPaint = textPaint(WHITE, 15f, mediumFace)
    private val nameTextPaint = textPaint(WHITE, 17f, mediumFace)
    private val detailRowPaint = textPaint(WHITE, 13.5f, mediumFace)
    private val clearPaint = textPaint(IslandAppearance.DEFAULT_ACCENT, 9f, monoBoldFace).apply {
        textAlign = Paint.Align.RIGHT
        letterSpacing = 0.14f
    }
    private val secondaryPaint = textPaint(GREY_LIGHT, 11.5f, regularFace)
    private val monoSmallPaint = textPaint(GREY, 9.5f, monoFace).apply { letterSpacing = 0.06f }
    private val monoRightPaint = textPaint(GREY, 9.5f, monoFace).apply {
        textAlign = Paint.Align.RIGHT
        letterSpacing = 0.06f
    }
    private val dateRightPaint = textPaint(WHITE, 10f, monoFace).apply {
        textAlign = Paint.Align.RIGHT
        letterSpacing = 0.1f
    }
    private val wingTextPaint = textPaint(WHITE, 9.5f, monoBoldFace).apply { textAlign = Paint.Align.CENTER }
    private val buttonTextPaint = textPaint(WHITE, 10f, monoBoldFace).apply {
        textAlign = Paint.Align.CENTER
        letterSpacing = 0.14f
    }
    // Big numerals in the clean look (the dot look draws them with DotFont instead).
    private val heroPaint = textPaint(WHITE, 40f, mediumFace).apply {
        letterSpacing = -0.02f
        fontFeatureSettings = "tnum"
    }

    // The accent: unread dots, equaliser tips, the seek fill, the charging bolt. Its colour is set
    // by applyAccent(), so it follows the user's choice and, on the music card, the cover art.
    private val accentPaint = fill(IslandAppearance.DEFAULT_ACCENT)
    private val accentOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = IslandAppearance.DEFAULT_ACCENT
        style = Paint.Style.STROKE
    }
    private var accentNow = IslandAppearance.DEFAULT_ACCENT

    // Fixed signals that must never follow the accent: danger (low battery, decline) and answer.
    private val dangerPaint = fill(IslandAppearance.DANGER)
    private val successPaint = fill(IslandAppearance.SUCCESS)
    private val whitePaint = fill(WHITE)
    private val blackPaint = fill(BLACK)
    private val dimDotPaint = fill(0xFF4A4A47.toInt())
    private val offDotPaint = fill(0xFF2A2A29.toInt())
    private val surfacePaint = fill(0xFF141414.toInt())
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF3A3A38.toInt()
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    // Clean look: a faint divider, the empty part of bars and rings, a quiet glyph colour, and the
    // two strokes of a smooth ring gauge.
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF2C2C2E.toInt()
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val trackPaint = fill(TRACK_CLEAN)
    private val mutedPaint = fill(0xFF6E6E73.toInt())
    private val arcTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = TRACK_CLEAN
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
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

    // Reused every frame so drawing never allocates.
    private val pillRect = RectF()
    private val pillPath = Path()
    private val borderPath = Path()
    private val barRect = RectF()
    private val artRect = RectF()
    private val artSrc = Rect()
    private val artPath = Path()
    private val iconPath = Path()
    private val glyphPath = Path()

    // Touch targets of the card that is currently drawn. Cleared at the start of every draw.
    private val prevHit = RectF()
    private val playHit = RectF()
    private val nextHit = RectF()
    private val seekHit = RectF()
    private val bodyHit = RectF()
    private val btnAHit = RectF()
    private val btnBHit = RectF()
    private val slotLeftHit = RectF()
    private val slotRightHit = RectF()
    private val volumeHit = RectF()
    private val headphoneHit = RectF()
    private val quickHits = arrayOf(RectF(), RectF(), RectF())
    private var hitQuick = -1
    private var downQuick = -1
    private val rowHits = Array(MAX_ROWS + 1) { RectF() }
    private var rowCount = 0
    private var hitRow = -1
    private var downRow = -1
    private var downRowEvent: IslandEvent? = null
    private var bodyAction: PillAction? = null
    private var btnAAction: PillAction? = null
    private var btnBAction: PillAction? = null
    private var slotLeft: MediaSlotInfo? = null
    private var slotRight: MediaSlotInfo? = null
    private var seekBarLeft = 0f
    private var seekBarRight = 0f
    private var seekDurationMs = 0L
    private var seekEnabled = false
    private var volumeBarLeft = 0f
    private var volumeBarRight = 0f

    private enum class Mode { EVENT, CALL, MEDIA, POWER, READY }
    private enum class Wing { CALL, LIVE, MEDIA, CHARGING, NONE }
    private enum class Hit { NONE, PREV, PLAY, NEXT, SEEK, BODY, BTN_A, BTN_B, ROW, SLOT_LEFT, SLOT_RIGHT, VOLUME, HEADPHONES, QUICK }

    // Raw inputs, as last supplied by the service.
    private var eventState: IslandEvent? = null
    private var mediaState: MediaInfo? = null
    private var callState: CallInfo? = null
    private var headphoneState: HeadphoneInfo? = null
    private var batteryPercent = -1
    private var charging = false
    private var chargeRemainingMs = -1L
    private val eventBodyLines = Array<CharSequence>(2) { "" }

    /**
     * Corner radius of the open card in dp. The service sets it to the phone's own display corner
     * radius when Android reports one, so the card's corners run parallel to the screen's.
     */
    var cardCornerDp = IslandLayout.CARD_RADIUS
        set(value) {
            field = value.coerceIn(12f, 64f)
            invalidate()
        }

    private var mode = Mode.READY
    private var sectionText: CharSequence = ""
    private var primaryDisplay: CharSequence = ""
    private var secondaryDisplay: CharSequence = ""

    // Recent notifications shown under the main card, with their text prepared once per update.
    private var historyState: List<IslandEvent> = emptyList()

    // A running timer, download or navigation, shown as a strip under the main card.
    private var liveState: LiveInfo? = null
    private var liveShown = false
    private var liveLabel: CharSequence = ""
    private var liveTitle: CharSequence = ""
    private var liveSub: CharSequence = ""
    private var headphoneShown = false
    private var headphoneLabel: CharSequence = ""
    private var headphoneTitle: CharSequence = ""
    private var headphoneSub: CharSequence = ""
    private var rowEvents: List<IslandEvent> = emptyList()

    /** A block under the main card (live or headphone strip) that slides in and out instead of popping. */
    private class Section {
        val presence = Spring(0f, 0f, 0f, 0.44f, 0.9f, restDelta = 0.003f)
        var wanted = false
    }

    private val liveSection = Section()
    private val phoneSection = Section()
    private var liveLast: LiveInfo? = null
    private var headphoneLast: HeadphoneInfo? = null

    /**
     * One row of the recent list. It is kept after the notification is gone so it can animate
     * out: the row's height and opacity follow [presence], so clearing the list is a staggered
     * slide-away while the card height springs down with it, not a blink.
     */
    private class RowItem(val event: IslandEvent) {
        val presence = Spring(0f, 1f, 0f, 0.42f, 0.88f, restDelta = 0.003f)
        var leaving = false
        var delayMs = 0f
        var title: CharSequence = ""
        var body: CharSequence = ""
        var time: String = ""
    }

    private var rowItems = ArrayList<RowItem>()

    // Size of the idle pill in dp. The service passes these in from the measured camera cut-out.
    private var idleWidthDp = 52f
    private var idleHeightDp = 36f

    // Android draws the status bar above any overlay, so a touch inside it never reaches this
    // window. The collapsed island therefore reaches down past the status bar: only that lower
    // part ("the handle") can be tapped or dragged.
    private var statusBarDp = 0f

    /** Whether the small side "wings" may appear while something is live. */
    var wingsEnabled = true

    /** Haptic feedback on gestures and presses. */
    var hapticsEnabled = true

    /** Honour the system "remove animations" setting: motion snaps instead of springing. */
    var reduceMotion = false

    /** The look: [IslandStyle.CLEAN] is the Dynamic Island look, [IslandStyle.DOT] the dot-matrix one. */
    var style: IslandStyle = IslandStyle.DOT
        set(value) {
            if (field == value) return
            field = value
            applyStyle()
        }

    /** The signal colour: unread dot, equaliser, seek fill, charging ring and bolt. */
    var accentColor: Int = IslandAppearance.DEFAULT_ACCENT
        set(value) {
            if (field == value) return
            field = value
            applyAccent()
            invalidate()
        }

    /** When the player supplies cover art, the music card takes its colour from it instead of [accentColor]. */
    var tintFromArtwork: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            applyAccent()
            invalidate()
        }

    /**
     * The quick-action buttons on the home card, in order. Set by the service; empty hides the row.
     * A change in which buttons exist changes the card's height, a change in state only repaints.
     */
    var quickActions: List<QuickAction> = emptyList()
        set(value) {
            if (field == value) return
            val sameButtons = field.map { it.kind } == value.map { it.kind }
            field = value
            if (!sameButtons) applyContent()
            invalidate()
        }

    /** The next calendar event, shown as a line on the home card. Null hides it. */
    var agenda: AgendaInfo? = null
        set(value) {
            if (field == value) return
            field = value
            applyContent()
            invalidate()
        }

    /**
     * Width of the open card as a fraction of the screen. The service re-sizes its windows after
     * changing it, because it sizes them from [expandedWidthDp].
     */
    var widthFraction: Float = EXPANDED_WIDTH_FRACTION
        set(value) {
            field = value.coerceIn(0.8f, 0.96f)
            rebuildContent()
            invalidate()
        }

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

    // ---- Callbacks to the service ------------------------------------------------------------

    /** Tap anywhere that is not a control. Also what accessibility "click" triggers. */
    var onToggle: (() -> Unit)? = null
    var onDismiss: (() -> Unit)? = null
    /** Fired after the user presses a control, so the service can extend the idle timer. */
    var onInteraction: (() -> Unit)? = null
    var onAction: ((PillAction) -> Unit)? = null
    /** Fired when a row of the recent-notifications list is tapped. */
    var onOpenNotification: ((IslandEvent) -> Unit)? = null

    /** REST: a plain tap. The service decides between opening the app and expanding. */
    var onTapRest: (() -> Unit)? = null

    /** REST: a long press, which expands the island the way it does on iOS. */
    var onLongPressRest: (() -> Unit)? = null

    /** REST: a finger went down on the pill, so the stage should be made ready. */
    var onTouchDownRest: (() -> Unit)? = null
    /** REST: the finger came up without opening anything. */
    var onTouchCancelRest: (() -> Unit)? = null
    /** REST: while dragging down, the stage should show this much opening (0..1+). */
    var onDragProgress: ((Float) -> Unit)? = null
    /** REST or STAGE: a drag was let go. [velocity] is in progress units per second. */
    var onDragEnd: ((expand: Boolean, velocity: Float) -> Unit)? = null
    /** STAGE: a drag on the open card began, so the stage must not be put away. */
    var onDragBegin: (() -> Unit)? = null

    /** STAGE: the shape spring came to rest at open (true) or closed (false). */
    var onMotionSettled: ((expanded: Boolean) -> Unit)? = null
    var onWingTweenSettled: (() -> Unit)? = null
    /** Fired once, right after the first frame this window draws after it was shown. */
    var onFirstFrame: (() -> Unit)? = null

    init {
        isClickable = true
        isFocusable = true
    }

    // ---------------------------------------------------------------------------------------
    // State from the service
    // ---------------------------------------------------------------------------------------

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

    private var pendingSwap = false
    private var lastSignature = 0

    fun setIslandState(
        event: IslandEvent?,
        media: MediaInfo?,
        call: CallInfo?,
        batteryPercent: Int,
        charging: Boolean,
        history: List<IslandEvent> = emptyList(),
        live: LiveInfo? = null,
        headphones: HeadphoneInfo? = null,
        chargeRemainingMs: Long = -1L
    ) {
        this.chargeRemainingMs = chargeRemainingMs
        this.liveState = live
        this.historyState = history
        this.eventState = event
        this.mediaState = media
        this.callState = call
        this.headphoneState = headphones
        this.batteryPercent = batteryPercent
        this.charging = charging

        val signature = structureSignature()
        val structural = signature != lastSignature
        lastSignature = signature
        if (role == PillRole.STAGE && structural && progressValue() > 0.9f && !reduceMotion) {
            // The card is open and what it shows is changing in kind: dip the content, swap it
            // while it is invisible, bring it back. The card's height springs to the new size.
            pendingSwap = true
            swapSpring.retarget(0f)
            startMotion()
        } else {
            applyContent()
        }
        updateTicker()
        invalidate()
    }

    private fun applyContent() {
        pendingSwap = false
        rebuildContent()
        if (role == PillRole.STAGE) {
            if (progressValue() < 0.02f || reduceMotion) heightSpring.snapTo(primaryHeightDp())
            else heightSpring.retarget(primaryHeightDp())
            startMotion()
        }
    }

    /** Changes in this value mean the card is about to show something different, not just a new number. */
    private fun structureSignature(): Int {
        var h = 17
        h = h * 31 + (eventState?.notificationKey?.hashCode() ?: eventState?.kind?.ordinal ?: -1)
        h = h * 31 + (eventState?.title?.hashCode() ?: 0)
        h = h * 31 + (callState?.state?.ordinal ?: -1)
        h = h * 31 + (mediaState?.title?.hashCode() ?: 0)
        h = h * 31 + (mediaState?.slots?.size ?: -1)
        h = h * 31 + (if (charging) 1 else 0)
        // The live strip, headphone strip and recent list are deliberately not part of this: they
        // animate on their own, so a timer starting or the list being cleared never blanks the card.
        return h
    }

    // ---------------------------------------------------------------------------------------
    // Sizes. The service sizes the windows from these, so a window always fits what it draws.
    // ---------------------------------------------------------------------------------------

    /** The camera / status-bar band: whichever is taller. Cards start below it. */
    private fun bandDp(): Float = if (coverMode) idleHeightDp else max(idleHeightDp, statusBarDp)

    private fun handleDp(): Float = if (coverMode) 0f else HANDLE_DP

    /** Height of the visible collapsed pill: the band plus the handle below the status bar. */
    fun collapsedHeightDp(): Int = (bandDp() + handleDp()).roundToInt()

    /** The rest window is a little taller than the pill so the handle is easy to hit with a thumb. */
    fun collapsedWindowHeightDp(): Int = (bandDp() + handleDp() + TOUCH_SLACK_DP).roundToInt()

    /** Wider than the pill itself outside cover mode, so the small handle is easy to hit. */
    fun collapsedWindowWidthDp(): Int {
        val pill = (idleWidthDp + 2f * wingTargetDp()).roundToInt()
        return if (coverMode) pill else max(pill, MIN_TOUCH_WIDTH_DP)
    }

    /** The width of the collapsed pill as drawn right now (the wings may still be growing). */
    private fun collapsedWidthDp(): Float = idleWidthDp + 2f * shownWingDp()

    fun expandedWidthDp(): Int {
        val screenDp = resources.displayMetrics.widthPixels / density
        // Nine tenths of the screen by default, so the card reads like a system panel, but never
        // absurdly wide on a tablet.
        return min(screenDp * widthFraction, MAX_EXPANDED_WIDTH_DP).roundToInt()
    }

    fun expandedHeightDp(): Int = (bandDp() + targetContentHeightDp()).roundToInt()

    /** The stage window: as wide as the card plus slack for the overshoot, never resized while shown. */
    fun stageWidthDp(): Int = expandedWidthDp() + 2 * IslandLayout.STAGE_MARGIN_X

    fun stageHeightDp(): Int = expandedHeightDp() + IslandLayout.STAGE_MARGIN_BOTTOM

    /** Where the card's content ends up once every animation has settled. It sizes the window ahead of the card. */
    private fun targetContentHeightDp(): Float =
        primaryHeightDp() +
            (if (liveShown) IslandLayout.liveHeight(liveLast?.kind == LiveKind.PROGRESS) else 0f) +
            (if (headphoneShown) IslandLayout.HEADPHONE_H else 0f) +
            IslandLayout.inboxHeight(rowEvents.size)

    /** The content height as drawn right now, mid-animation. */
    private fun contentHeightDp(): Float =
        primaryShownDp() + liveHeightDp() + headphoneHeightDp() + inboxHeightDp()

    private fun primaryShownDp(): Float = if (heightSpring.value > 1f) heightSpring.value else primaryHeightDp()

    private fun liveHeightDp(): Float =
        IslandLayout.liveHeight(liveLast?.kind == LiveKind.PROGRESS) * liveSection.presence.value.coerceIn(0f, 1.05f)

    private fun headphoneHeightDp(): Float = IslandLayout.HEADPHONE_H * phoneSection.presence.value.coerceIn(0f, 1.05f)

    private fun primaryHeightDp(): Float = when (mode) {
        Mode.MEDIA -> IslandLayout.mediaHeight()
        Mode.CALL -> IslandLayout.callHeight(callHasButtons())
        Mode.READY -> IslandLayout.infoHeight(quickActionsShown(), agendaShown())
        Mode.POWER -> IslandLayout.chargeHeight()
        else -> if (eventIsPower()) IslandLayout.chargeHeight() else IslandLayout.eventHeight()
    }

    /** The agenda line and quick actions show on a bare home card only, so they never stack on other strips. */
    private fun homeExtrasAllowed(): Boolean =
        mode == Mode.READY && rowEvents.isEmpty() && !liveShown && !headphoneShown

    private fun quickActionsShown(): Boolean = homeExtrasAllowed() && quickActions.isNotEmpty()

    private fun agendaShown(): Boolean = homeExtrasAllowed() && agenda != null

    private fun inboxHeightDp(): Float {
        if (rowItems.isEmpty()) return 0f
        var rows = 0f
        var strongest = 0f
        for (item in rowItems) {
            val p = item.presence.value.coerceIn(0f, 1.05f)
            rows += IslandLayout.INBOX_ROW * p
            if (p > strongest) strongest = p
        }
        return (IslandLayout.INBOX_HEADER + 10f) * strongest.coerceAtMost(1f) + rows
    }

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
            live != null && live.kind == LiveKind.STATUS && live.shortText.length > 3 -> 46f
            else -> 30f
        }
    }

    /** How wide each wing wants to be right now. The service compares this with what is shown. */
    fun wingTargetDp(): Float = if (wingsActive()) wingDp() else 0f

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
        val pad = IslandLayout.PAD
        // The camera sits in the middle of the top band, so labels may only use the sides.
        val bandMax = max((cardWidth - dp(idleWidthDp)) / 2f - dp(34), dp(40))

        when {
            activeCall != null && activeCall.state == CallState.INCOMING -> buildCall(activeCall, cardWidth, bandMax)
            activeEvent != null -> {
                mode = Mode.EVENT
                sectionText = when {
                    eventIsPower() -> ellipsize(caps("Battery"), labelPaint, bandMax)
                    activeEvent.kind == IslandKind.HEADPHONES -> ellipsize(caps("Headphones"), labelPaint, bandMax)
                    activeEvent.kind == IslandKind.RINGER -> ellipsize(caps("Ringer"), labelPaint, bandMax)
                    activeEvent.kind == IslandKind.FOCUS -> ellipsize(caps("Focus"), labelPaint, bandMax)
                    activeEvent.title.equals(activeEvent.appName, ignoreCase = true) ->
                        ellipsize(caps("Notification"), labelPaint, bandMax)
                    else -> ellipsize(caps(activeEvent.appName), labelPaint, bandMax)
                }
                val textWidth = cardWidth - dp(pad + IslandLayout.EVENT_BADGE + 14f + pad)
                primaryDisplay = ellipsize(activeEvent.title.ifBlank { activeEvent.appName }, detailPaint, textWidth - dp(40f))
                // No stand-in text: a card with nothing more to say shows just its title.
                val lines = wrapLines(activeEvent.body, secondaryPaint, textWidth, 2)
                eventBodyLines[0] = lines.getOrElse(0) { "" }
                eventBodyLines[1] = lines.getOrElse(1) { "" }
                secondaryDisplay = eventBodyLines[0]
            }
            activeCall != null -> buildCall(activeCall, cardWidth, bandMax)
            activeMedia != null -> {
                mode = Mode.MEDIA
                val label = when {
                    !activeMedia.playing -> caps("Paused")
                    activeMedia.appName.isNotBlank() -> caps(activeMedia.appName)
                    else -> caps("Now playing")
                }
                sectionText = ellipsize(label, labelPaint, bandMax)
                val textWidth = cardWidth - dp(pad + IslandLayout.ART + 14f + pad)
                primaryDisplay = ellipsize(activeMedia.title, detailPaint, textWidth)
                secondaryDisplay = ellipsize(activeMedia.artist, secondaryPaint, textWidth)
            }
            charging -> {
                mode = Mode.POWER
                sectionText = ellipsize(caps("Charging"), labelPaint, bandMax)
                primaryDisplay = if (batteryPercent >= 0) "$batteryPercent%" else "--"
                secondaryDisplay = caps("Power connected")
            }
            else -> {
                mode = Mode.READY
                // The idle card is the time, the date and the battery: no caption, no brand name.
                sectionText = ""
                val now = Date()
                primaryDisplay = DateFormat.getTimeFormat(context).format(now).uppercase()
                secondaryDisplay = caps(SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(now))
            }
        }
        buildInbox(cardWidth)
        buildLive(cardWidth)
        buildHeadphones(cardWidth)
        syncSections()
        // Which extra buttons the music card shows, chosen once per update.
        chooseSlots()
        applyAccent()
    }

    private fun chooseSlots() {
        slotLeft = null
        slotRight = null
        val media = mediaState ?: return
        if (mode != Mode.MEDIA) return
        val byType = media.slots.associateBy { it.slot }
        val left = byType[MediaSlot.SHUFFLE] ?: byType[MediaSlot.LIKE]
        val right = byType[MediaSlot.REPEAT] ?: if (left?.slot == MediaSlot.SHUFFLE) byType[MediaSlot.LIKE] else null
        slotLeft = left
        slotRight = right
    }

    private fun buildLive(cardWidth: Float) {
        val live = liveState
        liveShown = live != null && (mode == Mode.MEDIA || mode == Mode.READY || mode == Mode.POWER)
        if (live != null) liveLast = live
        if (!liveShown || live == null) return
        val word = when (live.kind) {
            LiveKind.TIMER -> "Timer"
            LiveKind.PROGRESS -> "Progress"
            LiveKind.NAVIGATION -> "Navigation"
            LiveKind.STATUS -> "Live update"
        }
        val labelText = if (isClean) {
            word + "  \u00B7  " + live.appName
        } else {
            "LIVE  /  " + word.uppercase() + "  /  " + live.appName.uppercase()
        }
        liveLabel = ellipsize(labelText, labelPaint, cardWidth - dp(2 * IslandLayout.PAD))
        val room = when (live.kind) {
            LiveKind.TIMER -> 100
            LiveKind.PROGRESS -> 52
            LiveKind.NAVIGATION -> 0
            LiveKind.STATUS -> if (live.shortText.isNotEmpty()) 92 else 0
        }
        val textWidth = cardWidth - dp(IslandLayout.PAD + 30 + 12 + IslandLayout.PAD + room)
        liveTitle = ellipsize(live.title.ifBlank { live.appName }, detailRowPaint, textWidth)
        val fallback = when (live.kind) {
            LiveKind.TIMER -> if (live.countDown) "Counting down" else "Running"
            LiveKind.PROGRESS -> "In progress"
            LiveKind.NAVIGATION -> "Navigating"
            LiveKind.STATUS -> "Live update"
        }
        liveSub = ellipsize(live.text.ifBlank { fallback }, secondaryPaint, textWidth)
    }

    private fun buildHeadphones(cardWidth: Float) {
        val hp = headphoneState
        // A headphone connection is announced by its own event card; the strip is for the other cards.
        headphoneShown = hp != null && (mode == Mode.MEDIA || mode == Mode.READY || mode == Mode.POWER)
        if (hp != null) headphoneLast = hp
        if (!headphoneShown || hp == null) return
        val phoneLabelText = if (isClean) "Headphones  \u00B7  Connected" else "HEADPHONES  /  CONNECTED"
        headphoneLabel = ellipsize(phoneLabelText, labelPaint, cardWidth - dp(2 * IslandLayout.PAD + 100))
        val textWidth = cardWidth - dp(IslandLayout.PAD + 30 + 12 + IslandLayout.PAD + 70)
        headphoneTitle = ellipsize(hp.name, detailRowPaint, textWidth)
        headphoneSub = if (hp.batteryPercent >= 0) "Battery ${hp.batteryPercent}%" else "Connected"
    }

    private fun buildInbox(cardWidth: Float) {
        // Hit rectangles are only valid for the list that was last drawn.
        rowCount = 0
        val allowed = mode == Mode.MEDIA || mode == Mode.READY || mode == Mode.POWER
        rowEvents = if (allowed) historyState.take(MAX_ROWS) else emptyList()
        val snap = role == PillRole.REST || progressValue() < 0.02f || reduceMotion

        // Diff the new list against the rows already on screen, by identity: rows that are
        // still there stay, new ones slide in, rows that are gone are kept just long enough to
        // slide out. Several leaving at once (CLEAR) go one after another.
        val old = java.util.IdentityHashMap<IslandEvent, RowItem>()
        for (item in rowItems) old[item.event] = item
        val merged = ArrayList<RowItem>()
        for (ev in rowEvents) {
            val item = old[ev] ?: RowItem(ev).also { if (snap) it.presence.snapTo(1f) }
            item.leaving = false
            item.presence.retarget(1f)
            merged.add(item)
        }
        var leavingOrder = 0
        for ((index, item) in rowItems.withIndex()) {
            if (rowEvents.any { it === item.event }) continue
            if (snap) continue
            if (!item.leaving) {
                item.leaving = true
                item.delayMs = leavingOrder * ROW_STAGGER_MS
                // The first row goes at once; the others wait their turn in stepRows().
                if (item.delayMs <= 0f) item.presence.retarget(0f)
                leavingOrder++
            }
            merged.add(minOf(index, merged.size), item)
        }
        rowItems = merged

        val textWidth = cardWidth - dp(IslandLayout.PAD + 34 + 12 + IslandLayout.PAD + 34)
        val now = System.currentTimeMillis()
        for (item in rowItems) {
            val ev = item.event
            item.title = ellipsize(ev.title.ifBlank { ev.appName }, detailRowPaint, textWidth)
            item.body = ellipsize(ev.body, secondaryPaint, textWidth)
            item.time = relativeTime(now - ev.postedAtMs)
        }
    }

    /** Points the strips at their targets; snapped while the card is closed so it opens at its final size. */
    private fun syncSections() {
        val snap = role == PillRole.REST || progressValue() < 0.02f || reduceMotion
        liveSection.wanted = liveShown
        phoneSection.wanted = headphoneShown
        for ((section, wanted) in listOf(liveSection to liveShown, phoneSection to headphoneShown)) {
            val target = if (wanted) 1f else 0f
            if (snap) section.presence.snapTo(target) else section.presence.retarget(target)
        }
        if (snap) {
            rowItems.removeAll { it.leaving }
            for (item in rowItems) item.presence.snapTo(1f)
        }
    }

    private fun relativeTime(ageMs: Long): String {
        val minutes = (ageMs / 60_000L).coerceAtLeast(0L)
        return when {
            minutes < 1L -> caps("now")
            minutes < 60L -> caps(minutes.toString() + "m")
            minutes < 24L * 60L -> caps((minutes / 60L).toString() + "h")
            else -> caps((minutes / (24L * 60L)).toString() + "d")
        }
    }

    private fun buildCall(call: CallInfo, cardWidth: Float, bandMax: Float) {
        val incoming = call.state == CallState.INCOMING
        mode = Mode.CALL
        sectionText = ellipsize(caps(if (incoming) "Incoming call" else "On call"), labelPaint, bandMax)
        val fallback = if (incoming) "Incoming call" else "Call in progress"
        // An ongoing call also shows a dot-matrix timer on the right, which needs its own room.
        val timerRoom = if (incoming) 0 else 78
        val textWidth = cardWidth - dp(IslandLayout.PAD + IslandLayout.CALL_BADGE + 12f + IslandLayout.PAD + timerRoom)
        primaryDisplay = ellipsize(call.name.ifBlank { fallback }, nameTextPaint, textWidth)
        secondaryDisplay = ellipsize(caps(call.appName), monoSmallPaint, textWidth)
    }

    /** Ellipsize on grapheme-safe boundaries, so an emoji is never cut in half. */
    private fun ellipsize(text: String, paint: TextPaint, maxWidth: Float): CharSequence =
        TextUtils.ellipsize(
            text.replace('\n', ' ').replace('\r', ' '),
            paint,
            maxWidth,
            TextUtils.TruncateAt.END
        )

    // ---------------------------------------------------------------------------------------
    // Motion
    // ---------------------------------------------------------------------------------------

    // Opening bounces a little, closing barely does: that asymmetry is what makes it feel alive.
    private val expandSpring = Spring(0f, 0f, 0f, OPEN_RESPONSE, OPEN_DAMPING)
    private val heightSpring = Spring(0f, 0f, 0f, 0.46f, 0.92f, restDelta = 0.05f)
    private val wingSpring = Spring(0f, 0f, 0f, 0.42f, 0.84f, restDelta = 0.05f)
    private val swapSpring = Spring(1f, 1f, 0f, 0.16f, 1f)
    private val pressSpring = Spring(1f, 1f, 0f, 0.2f, 0.62f)

    private var dragging = false
    private var motionTarget = false
    private var motionPending = false
    private var wingTweenPending = false
    private var restWingDp = 0f
    private var firstFrameArmed = false
    private var pressedHit = Hit.NONE

    private val motionLoop = MotionLoop { dt -> stepMotion(dt) }

    /** Greedy word wrap into at most [maxLines] lines; the last one is ellipsized rather than cut. */
    private fun wrapLines(text: String, paint: TextPaint, maxWidth: Float, maxLines: Int): List<CharSequence> {
        val words = text.replace('\n', ' ').replace('\r', ' ').trim().split(' ').filter { it.isNotEmpty() }
        val lines = ArrayList<CharSequence>()
        var current = StringBuilder()
        var index = 0
        while (index < words.size) {
            val word = words[index]
            val trial = if (current.isEmpty()) word else current.toString() + " " + word
            if (paint.measureText(trial) <= maxWidth) {
                current = StringBuilder(trial)
                index++
            } else if (current.isEmpty()) {
                // A single word wider than the line: let ellipsize cut it.
                lines.add(ellipsize(word, paint, maxWidth))
                index++
            } else {
                lines.add(current.toString())
                current = StringBuilder()
            }
            if (lines.size == maxLines) break
        }
        if (lines.size < maxLines && current.isNotEmpty()) lines.add(current.toString())
        if (index < words.size && lines.isNotEmpty()) {
            // There is more text than fits: end the last line with an ellipsis.
            val rest = (lines.removeAt(lines.size - 1).toString() + " " + words.subList(index, words.size).joinToString(" "))
            lines.add(ellipsize(rest, paint, maxWidth))
        }
        return lines
    }

    /** 0 = collapsed pill, 1 = fully open. Slightly above 1 is the spring's overshoot. REST is always 0. */
    private fun progressValue(): Float = if (role == PillRole.REST) 0f else expandSpring.value

    val expandProgress: Float
        get() = progressValue()

    private fun shownWingDp(): Float = if (role == PillRole.REST) restWingDp else wingSpring.value

    private fun shownExpandedHeightDp(): Float = bandDp() + contentHeightDp()

    /** REST: the wing width this window was last sized for. Set by the service while the window is hidden. */
    fun setShownWings(dp: Float) {
        restWingDp = dp
        invalidate()
    }

    /** STAGE: make the wings match the REST pill exactly, with no animation. */
    fun snapWings(dp: Float) {
        wingSpring.snapTo(dp)
        invalidate()
    }

    /** STAGE: grow or shrink the wings with a spring. [onWingTweenSettled] fires when done. */
    fun animateWingsTo(dp: Float) {
        if (reduceMotion) {
            wingSpring.snapTo(dp)
            invalidate()
            post { onWingTweenSettled?.invoke() }
            return
        }
        wingSpring.retarget(dp)
        wingTweenPending = true
        startMotion()
    }

    /** STAGE: point the shape spring at open or closed. [velocity] is in progress units per second. */
    fun animateTo(expanded: Boolean, velocity: Float = 0f) {
        if (role != PillRole.STAGE) return
        dragging = false
        motionTarget = expanded
        // The card's height is only springy while it is already open; during the morph the
        // shape spring does the growing.
        if (progressValue() < 0.02f || !expanded) {
            heightSpring.snapTo(primaryHeightDp())
            snapSectionsNow()
        }
        if (reduceMotion) {
            expandSpring.snapTo(if (expanded) 1f else 0f)
            motionPending = true
            invalidate()
            // Reported on the next frame, never from inside the call that asked for the motion.
            post { if (motionPending && !dragging) finishMotion() }
            return
        }
        if (expanded) expandSpring.configure(OPEN_RESPONSE, OPEN_DAMPING) else expandSpring.configure(CLOSE_RESPONSE, CLOSE_DAMPING)
        expandSpring.retarget(if (expanded) 1f else 0f, velocity)
        motionPending = true
        startMotion()
    }

    /** STAGE: follow a finger. The spring is paused and the shape is set directly. */
    fun dragTo(progress: Float) {
        if (role != PillRole.STAGE) return
        if (!dragging) {
            dragging = true
            heightSpring.snapTo(primaryHeightDp())
            snapSectionsNow()
            expandSpring.snapTo(progress)
        }
        expandSpring.value = progress
        expandSpring.velocity = 0f
        invalidate()
    }

    private fun snapSectionsNow() {
        liveSection.presence.snapTo(if (liveShown) 1f else 0f)
        phoneSection.presence.snapTo(if (headphoneShown) 1f else 0f)
        rowItems.removeAll { it.leaving }
        for (item in rowItems) item.presence.snapTo(1f)
    }

    private fun startMotion() {
        if (!isAttachedToWindow) return
        motionLoop.start()
    }

    private fun anyUnsettled(): Boolean =
        (!dragging && !expandSpring.settled) || !heightSpring.settled || !wingSpring.settled ||
            !swapSpring.settled || !pressSpring.settled || !liveSection.presence.settled ||
            !phoneSection.presence.settled || rowItems.any { !it.presence.settled || it.delayMs > 0f }

    private fun stepMotion(dt: Float): Boolean {
        if (!dragging) expandSpring.step(dt)
        heightSpring.step(dt)
        wingSpring.step(dt)
        pressSpring.step(dt)
        swapSpring.step(dt)
        liveSection.presence.step(dt)
        phoneSection.presence.step(dt)
        stepRows(dt)
        if (pendingSwap && swapSpring.value < 0.06f) {
            applyContent()
            swapSpring.retarget(1f)
        }
        invalidate()
        if (motionPending && !dragging && expandSpring.settled) finishMotion()
        if (wingTweenPending && wingSpring.settled) {
            wingTweenPending = false
            onWingTweenSettled?.invoke()
        }
        updateTicker()
        return anyUnsettled()
    }

    private fun stepRows(dt: Float) {
        var i = 0
        while (i < rowItems.size) {
            val item = rowItems[i]
            if (item.leaving && item.delayMs > 0f) {
                item.delayMs -= dt * 1000f
                if (item.delayMs <= 0f) {
                    item.delayMs = 0f
                    item.presence.retarget(0f)
                }
            } else {
                item.presence.step(dt)
            }
            if (item.leaving && item.delayMs <= 0f && item.presence.settled && item.presence.value <= 0.001f) {
                rowItems.removeAt(i)
            } else {
                i++
            }
        }
    }

    private fun finishMotion() {
        motionPending = false
        if (motionTarget) announceContentChanged()
        onMotionSettled?.invoke(motionTarget)
    }

    // Test hooks, used by the JVM preview harness to step the springs without a display.
    internal fun debugStep(dtSeconds: Float) { stepMotion(dtSeconds) }
    internal fun debugShownHeightDp(): Float = shownExpandedHeightDp()
    internal fun debugSwap(): Float = swapSpring.value

    /** STAGE: forget any leftover motion so the next time it is shown it starts from the plain pill. */
    fun resetMotion() {
        dragging = false
        motionPending = false
        wingTweenPending = false
        pendingSwap = false
        expandSpring.snapTo(0f)
        swapSpring.snapTo(1f)
        pressSpring.snapTo(1f)
        pressedHit = Hit.NONE
        syncSections()
        invalidate()
    }

    /** The service calls this when it shows this window, so the next drawn frame can be reported. */
    fun armFirstFrame() {
        firstFrameArmed = true
        invalidate()
    }

    // ---------------------------------------------------------------------------------------
    // Drawing
    // ---------------------------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val viewWidth = width.toFloat()
        if (viewWidth <= 0f || height <= 0) return

        val p = max(progressValue(), 0f)
        val cx = viewWidth / 2f
        val collapsedW = dp(collapsedWidthDp())
        val collapsedH = dp(collapsedHeightDp())
        val pillW = lerp(collapsedW, dp(expandedWidthDp()), p)
        val pillH = lerp(collapsedH, dp(shownExpandedHeightDp()), p)
        pillRect.set(cx - pillW / 2f, 0f, cx + pillW / 2f, pillH)

        // The corner eases from a perfect capsule (hugging the camera) to a large continuous corner.
        val t = p.coerceIn(0f, 1f)
        val radius = min(lerp(collapsedH / 2f, dp(cardCornerDp), t), min(pillW, pillH) / 2f)
        // A true circular arc, so the card's corner has exactly the radius of the phone's own.
        val exponent = 2f
        SmoothShape.build(pillPath, pillRect.left, pillRect.top, pillRect.right, pillRect.bottom, radius, exponent)
        canvas.drawPath(pillPath, backgroundPaint)
        if (!isClean) {
            // The dot look has a hairline edge; the clean look is pure black so that it melts into
            // the camera. Inset the hairline by half its width so the window edge does not clip it.
            val half = borderPaint.strokeWidth / 2f
            SmoothShape.build(
                borderPath, pillRect.left + half, pillRect.top + half, pillRect.right - half, pillRect.bottom - half,
                max(radius - half, 0f), exponent
            )
            canvas.drawPath(borderPath, borderPaint)
        }

        canvas.save()
        canvas.clipPath(pillPath)
        val collapsedAlpha = (1f - p * 3.5f).coerceIn(0f, 1f)
        if (collapsedAlpha > 0f) drawLayered(canvas, collapsedAlpha) { drawCollapsed(canvas, cx) }
        // The card's content arrives after the shape has mostly grown, and leaves before it shrinks.
        val reveal = (smooth(((p - 0.28f) / 0.55f).coerceIn(0f, 1f)) * swapSpring.value).coerceIn(0f, 1f)
        if (role == PillRole.STAGE && reveal > 0f) {
            canvas.save()
            val top = dp(bandDp())
            val scale = lerp(0.95f, 1f, reveal)
            canvas.translate(0f, (1f - reveal) * -dp(5f))
            canvas.scale(scale, scale, cx, top)
            drawLayered(canvas, reveal) { drawExpanded(canvas, cx, reveal) }
            canvas.restore()
        }
        canvas.restore()

        if (firstFrameArmed) {
            firstFrameArmed = false
            // The frame is queued now and on screen a vsync or two later.
            postOnAnimation { postOnAnimation { onFirstFrame?.invoke() } }
        }
    }

    private fun smooth(t: Float): Float = t * t * (3f - 2f * t)

    private inline fun drawLayered(canvas: Canvas, alpha: Float, block: () -> Unit) {
        if (alpha >= 0.99f) {
            block()
            return
        }
        @Suppress("DEPRECATION")
        val saved = canvas.saveLayerAlpha(pillRect, (alpha * 255f).toInt())
        block()
        canvas.restoreToCount(saved)
    }

    /** Scales a control down while it is pressed, and springs it back. */
    private inline fun pressable(canvas: Canvas, hit: Hit, rect: RectF, block: () -> Unit) {
        if (pressedHit == hit && pressSpring.value != 1f) {
            canvas.save()
            canvas.scale(pressSpring.value, pressSpring.value, rect.centerX(), rect.centerY())
            block()
            canvas.restore()
        } else {
            block()
        }
    }

    /** Idle is a plain black pill around the camera. Wings only appear while something is live. */
    private fun drawCollapsed(canvas: Canvas, cx: Float) {
        if (!coverMode) drawHandle(canvas, cx)

        val wingW = dp(shownWingDp())
        if (!wingsEnabled || !coverMode || wingW < dp(2f)) return
        val wing = activeWing()
        if (wing == Wing.NONE) return
        val totalWidth = dp(collapsedWidthDp())
        val left = cx - totalWidth / 2f
        val right = left + totalWidth
        // Wing content is centred on the camera, which is the middle of the idle pill.
        val centerY = dp(idleHeightDp) / 2f
        val leftCenter = left + wingW / 2f
        val rightCenter = right - wingW / 2f
        // Contents fade in as the wing grows, so they never show squashed in a half-grown wing.
        val fade = (wingW / (dp(wingDp()) * 0.85f).coerceAtLeast(1f)).coerceIn(0f, 1f)

        drawLayered(canvas, fade) {
            when (wing) {
                Wing.CALL -> {
                    val call = callState
                    val incoming = call != null && call.state == CallState.INCOMING
                    val signal = if (incoming) accentPaint else whitePaint
                    val pulse = (SystemClock.uptimeMillis() % 1400L) / 1400f
                    pulsePaint.color = if (incoming) accentNow else WHITE
                    pulsePaint.alpha = ((1f - pulse) * 200f).toInt()
                    canvas.drawCircle(leftCenter, centerY, dp(3f) + dp(5f) * pulse, pulsePaint)
                    canvas.drawCircle(leftCenter, centerY, dp(2.6f), signal)
                    if (call != null && call.state == CallState.ONGOING) {
                        wingTextPaint.color = WHITE
                        canvas.drawText(elapsedText(call.startedAtMs), rightCenter, baselineFor(wingTextPaint, centerY), wingTextPaint)
                    } else {
                        wingTextPaint.color = accentNow
                        canvas.drawText(caps("Call"), rightCenter, baselineFor(wingTextPaint, centerY), wingTextPaint)
                    }
                }
                Wing.MEDIA -> {
                    val artSize = dp(18f)
                    drawArt(canvas, mediaState?.art, leftCenter - artSize / 2f, centerY - artSize / 2f, artSize, dp(5f))
                    drawEqualizer(canvas, rightCenter, centerY, columns = 4, pitch = 3.3f, dot = 1.05f)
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
                    // The same ring of dots as the card, small: the level on the left, a bolt on the right.
                    if (batteryPercent >= 0) {
                        drawRingGauge(canvas, leftCenter, centerY, dp(8.5f), batteryPercent / 100f, false, bolt = false, count = 16, dotScale = 0.7f)
                        wingTextPaint.color = WHITE
                        canvas.drawText(batteryPercent.toString(), rightCenter, baselineFor(wingTextPaint, centerY), wingTextPaint)
                    } else {
                        drawDotMatrix(canvas, leftCenter, centerY, compact = true)
                    }
                    drawBolt(canvas, leftCenter, centerY, dp(4f))
                }
                else -> Unit
            }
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
        if (isClean) {
            // One soft grabber instead of three dots. It breathes while something is live, and
            // takes the accent while charging or ringing.
            val incoming = callState?.state == CallState.INCOMING
            val paint = when (wing) {
                Wing.NONE -> dimDotPaint
                Wing.CHARGING -> accentPaint
                Wing.CALL -> if (incoming) accentPaint else whitePaint
                else -> whitePaint
            }
            val breathe = if (wing == Wing.NONE) 0f else (sin(t * 4f) + 1f) / 2f
            val halfW = dp(9f) + dp(3f) * breathe
            val halfH = dp(1.5f)
            canvas.drawRoundRect(cx - halfW, handleY - halfH, cx + halfW, handleY + halfH, halfH, halfH, paint)
            if (historyState.isNotEmpty()) canvas.drawCircle(cx + dp(20f), handleY, dp(1.8f), accentPaint)
            return
        }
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
                    paint = if (incoming) accentPaint else whitePaint
                    radius += dp(0.9f) * ((sin(t * 4f) + 1f) / 2f)
                }
                Wing.CHARGING -> paint = accentPaint
                else -> Unit
            }
            canvas.drawCircle(cx + i * dp(5f), handleY, radius, paint)
        }
        // A red dot beside the grip while there are notifications waiting in the island.
        if (historyState.isNotEmpty()) canvas.drawCircle(cx + dp(14f), handleY, dp(1.8f), accentPaint)
    }

    private fun drawExpanded(canvas: Canvas, cx: Float, reveal: Float) {
        val cardWidth = dp(expandedWidthDp())
        val left = cx - cardWidth / 2f
        val right = left + cardWidth
        // The label row is centred on the camera; the card content starts below the status bar.
        val bandCenter = dp(idleHeightDp) / 2f
        clearHits()

        if (!isClean) canvas.drawPath(pillPath, gridPaint)

        // Top band, only in cover mode (otherwise Android draws the status icons over it): the
        // label to the left of the camera, a live status to the right. The camera stays clear.
        if (coverMode) drawBand(canvas, left, right, bandCenter)

        val top = dp(bandDp())
        when (mode) {
            Mode.MEDIA -> drawMediaCard(canvas, left, right, top)
            Mode.CALL -> drawCallCard(canvas, left, right, top)
            Mode.EVENT -> if (eventIsPower()) drawChargeCard(canvas, left, right, top) else drawEventCard(canvas, left, right, top)
            Mode.POWER -> drawChargeCard(canvas, left, right, top)
            else -> drawInfoCard(canvas, left, right, top)
        }
        // The strips below arrive a beat after the main card.
        val stripAlpha = smooth(((reveal - 0.45f) / 0.55f).coerceIn(0f, 1f))
        val liveTop = top + dp(primaryShownDp())
        val phoneTop = liveTop + dp(liveHeightDp())
        val inboxTop = phoneTop + dp(headphoneHeightDp())
        val livePresence = liveSection.presence.value.coerceIn(0f, 1f)
        val phonePresence = phoneSection.presence.value.coerceIn(0f, 1f)
        drawLayered(canvas, stripAlpha) {
            if (livePresence > 0.01f) drawLayered(canvas, livePresence) { drawLive(canvas, left, right, liveTop) }
            if (phonePresence > 0.01f) drawLayered(canvas, phonePresence) { drawHeadphones(canvas, left, right, phoneTop) }
            if (rowItems.isNotEmpty()) drawInbox(canvas, left, right, inboxTop)
        }
    }

    private fun drawBand(canvas: Canvas, left: Float, right: Float, bandCenter: Float) {
        if (mode == Mode.READY) {
            // The idle card has no caption and shows its battery itself. In the dot look a lone
            // signal dot stays, like a Glyph LED that is simply on.
            if (!isClean) canvas.drawCircle(left + dp(26f), bandCenter, dp(2.4f), accentPaint)
            return
        }
        if (!isClean) canvas.drawCircle(left + dp(26f), bandCenter, dp(2.4f), accentPaint)
        val labelX = if (isClean) left + dp(28f) else left + dp(37f)
        canvas.drawText(sectionText, 0, sectionText.length, labelX, baselineFor(labelPaint, bandCenter), labelPaint)
        val playing = mode == Mode.MEDIA && mediaState?.playing == true
        when {
            playing -> drawEqualizer(canvas, right - dp(36f), bandCenter, columns = 4)
            mode == Mode.CALL || mode == Mode.POWER || (mode == Mode.EVENT && eventIsPower()) -> Unit
            batteryPercent >= 0 -> {
                val text = batteryPercent.toString() + "%"
                canvas.drawText(text, right - dp(26f), baselineFor(monoRightPaint, bandCenter), monoRightPaint)
            }
        }
    }

    private fun dottedDivider(canvas: Canvas, left: Float, right: Float, y: Float) {
        if (isClean) {
            // The clean look has no dots anywhere: a single faint hairline.
            canvas.drawLine(left + dp(IslandLayout.PAD), y, right - dp(IslandLayout.PAD), y, dividerPaint)
            return
        }
        var x = left + dp(IslandLayout.PAD)
        val end = right - dp(IslandLayout.PAD)
        while (x <= end) {
            canvas.drawCircle(x, y, dp(0.8f), offDotPaint)
            x += dp(6f)
        }
    }

    /** A running timer, download or navigation: dotted divider, label, badge, text and a big readout. */
    private fun drawLive(canvas: Canvas, left: Float, right: Float, top: Float) {
        val live = liveLast ?: return
        val pad = dp(IslandLayout.PAD)
        dottedDivider(canvas, left, right, top + dp(1f))
        canvas.drawText(liveLabel, 0, liveLabel.length, left + pad, baselineFor(labelPaint, top + dp(17f)), labelPaint)

        val badge = dp(30f)
        val badgeLeft = left + pad
        drawBadge(canvas, badgeLeft, top + dp(28f), badge, live.icon, live.appName, bolt = false)
        val textX = badgeLeft + badge + dp(12f)
        canvas.drawText(liveTitle, 0, liveTitle.length, textX, top + dp(40f), detailRowPaint)
        canvas.drawText(liveSub, 0, liveSub.length, textX, top + dp(55f), secondaryPaint)

        val centerY = top + dp(43f)
        when (live.kind) {
            LiveKind.TIMER -> heroText(
                canvas, liveClockText(live), right - pad, centerY,
                dp(3.1f), dp(1.15f), whitePaint, DotFont.ALIGN_RIGHT
            )
            LiveKind.PROGRESS -> {
                val percent = (live.progress.coerceAtLeast(0f) * 100f).roundToInt().toString() + "%"
                heroText(canvas, percent, right - pad, centerY, dp(3.1f), dp(1.15f), whitePaint, DotFont.ALIGN_RIGHT)
                drawDotMeter(canvas, left + pad, right - pad, top + dp(77f), live.progress, barPaint(), false)
            }
            LiveKind.NAVIGATION -> Unit
            LiveKind.STATUS -> if (live.shortText.isNotEmpty()) {
                heroText(canvas, live.shortText.uppercase().take(6), right - pad, centerY, dp(2.8f), dp(1.05f), whitePaint, DotFont.ALIGN_RIGHT)
            }
        }
        if (live.open != null && liveSection.wanted && liveSection.presence.value > 0.9f) {
            btnAHit.set(left, top + dp(20f), right, top + dp(IslandLayout.liveHeight(live.kind == LiveKind.PROGRESS)))
            btnAAction = PillAction.OPEN_LIVE
        }
    }

    /**
     * Headphones: name, battery when the headset reported one, a way into the maker's own app
     * when it is installed, and a volume bar for the music stream.
     */
    private fun drawHeadphones(canvas: Canvas, left: Float, right: Float, top: Float) {
        val hp = headphoneLast ?: return
        val pad = dp(IslandLayout.PAD)
        dottedDivider(canvas, left, right, top + dp(1f))
        canvas.drawText(headphoneLabel, 0, headphoneLabel.length, left + pad, baselineFor(labelPaint, top + dp(17f)), labelPaint)
        if (hp.companionApp != null) {
            canvas.drawText(hp.companionLabel, right - pad, baselineFor(clearPaint, top + dp(17f)), clearPaint)
            if (phoneSection.wanted && phoneSection.presence.value > 0.9f) headphoneHit.set(right - dp(150f), top + dp(2f), right, top + dp(32f))
        }

        val badge = dp(30f)
        val badgeLeft = left + pad
        val badgeTop = top + dp(28f)
        drawBadge(canvas, badgeLeft, badgeTop, badge, null, "", bolt = false, headphones = true)
        val textX = badgeLeft + badge + dp(12f)
        canvas.drawText(headphoneTitle, 0, headphoneTitle.length, textX, top + dp(40f), detailRowPaint)
        canvas.drawText(headphoneSub, 0, headphoneSub.length, textX, top + dp(55f), secondaryPaint)
        if (hp.batteryPercent >= 0) {
            heroText(
                canvas, hp.batteryPercent.toString() + "%", right - pad, top + dp(43f),
                dp(3.1f), dp(1.15f), if (hp.batteryPercent <= 20) dangerPaint else whitePaint, DotFont.ALIGN_RIGHT
            )
        }

        val volY = top + dp(80f)
        if (isClean) {
            drawSpeakerGlyph(canvas, left + pad + dp(8f), volY, dp(7f))
        } else {
            canvas.drawText("VOL", left + pad, baselineFor(monoSmallPaint, volY), monoSmallPaint)
        }
        volumeBarLeft = left + pad + dp(34f)
        volumeBarRight = right - pad
        val fraction = if (volumeScrubbing) volumeScrubFraction else currentVolume()
        drawDotMeter(canvas, volumeBarLeft, volumeBarRight, volY, fraction, whitePaint, true, volumeScrubbing)
        if (phoneSection.wanted && phoneSection.presence.value > 0.9f) volumeHit.set(volumeBarLeft - dp(12f), volY - dp(16f), volumeBarRight + dp(12f), volY + dp(16f))
    }

    /**
     * Recent notifications: a dotted divider, a small header with a CLEAR chip, then the rows.
     * Rows come and go individually: each row's height and opacity follow its own spring, and a
     * leaving row slides away to the right, so clearing the list is a staggered swipe, not a cut.
     */
    private fun drawInbox(canvas: Canvas, left: Float, right: Float, top: Float) {
        val pad = dp(IslandLayout.PAD)
        var strongest = 0f
        for (item in rowItems) strongest = max(strongest, item.presence.value.coerceIn(0f, 1f))
        if (strongest <= 0.01f) return

        drawLayered(canvas, strongest) {
            dottedDivider(canvas, left, right, top + dp(1f))
            val headerY = top + dp(19f)
            val recentCount = rowItems.count { it.presence.value > 0.5f }
            val recentLabel = if (isClean) "Recent" else "RECENT  /  $recentCount"
            canvas.drawText(recentLabel, left + pad, baselineFor(labelPaint, headerY), labelPaint)
            // Clear: a small chip in the accent, outlined in the dot look and filled in the clean one.
            val chipW = dp(54f)
            val chipH = dp(22f)
            val chipL = right - pad - chipW
            btnBHit.set(chipL - dp(10f), top, right, top + dp(IslandLayout.INBOX_HEADER))
            if (rowEvents.isNotEmpty()) btnBAction = PillAction.CLEAR_HISTORY
            artRect.set(chipL, headerY - chipH / 2f, chipL + chipW, headerY + chipH / 2f)
            if (isClean) {
                canvas.drawRoundRect(artRect, chipH / 2f, chipH / 2f, surfacePaint)
            } else {
                accentOutlinePaint.strokeWidth = dp(1f)
                canvas.drawRoundRect(artRect, chipH / 2f, chipH / 2f, accentOutlinePaint)
            }
            clearPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(caps("Clear"), artRect.centerX(), baselineFor(clearPaint, headerY), clearPaint)
            clearPaint.textAlign = Paint.Align.RIGHT
            if (rowEvents.isEmpty()) btnBHit.setEmpty()
        }

        var y = top + dp(IslandLayout.INBOX_HEADER) * strongest.coerceAtMost(1f)
        val badge = dp(34f)
        val textX = left + pad + badge + dp(12f)
        val full = dp(IslandLayout.INBOX_ROW)
        var targetIndex = 0
        for (item in rowItems) {
            val p = item.presence.value.coerceIn(0f, 1.05f)
            val rowHeight = full * p
            if (rowHeight < dp(0.5f)) continue
            val ev = item.event
            // Keep the content centred in the shrinking band and clip to it, so a leaving row
            // squeezes shut instead of its text sliding over the next row.
            val contentTop = y - (full - rowHeight) / 2f
            val alpha = (p.coerceIn(0f, 1f)).let { it * it }
            val slide = if (item.leaving) (1f - p.coerceIn(0f, 1f)) * dp(36f) else 0f
            canvas.save()
            canvas.clipRect(left, y, right, y + rowHeight)
            drawLayered(canvas, alpha) {
                canvas.translate(slide, 0f)
                drawBadge(canvas, left + pad, contentTop + (full - badge) / 2f, badge, ev.icon, ev.appName, bolt = false)
                canvas.drawText(item.title, 0, item.title.length, textX, contentTop + dp(25f), detailRowPaint)
                canvas.drawText(item.body, 0, item.body.length, textX, contentTop + dp(43f), secondaryPaint)
                canvas.drawText(item.time, right - pad, contentTop + dp(25f), monoRightPaint)
            }
            canvas.restore()
            if (!item.leaving) {
                if (targetIndex < rowHits.size && p > 0.9f) {
                    rowHits[targetIndex].set(left, y, right, y + rowHeight)
                }
                targetIndex++
                rowCount = targetIndex
            }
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
        slotLeftHit.setEmpty()
        slotRightHit.setEmpty()
        volumeHit.setEmpty()
        headphoneHit.setEmpty()
        for (rect in quickHits) rect.setEmpty()
        bodyAction = null
        btnAAction = null
        btnBAction = null
        for (r in rowHits) r.setEmpty()
        rowCount = 0
        seekEnabled = false
    }

    private fun drawEventCard(canvas: Canvas, left: Float, right: Float, top: Float) {
        val activeEvent = eventState
        val pad = dp(IslandLayout.PAD)
        val badge = dp(IslandLayout.EVENT_BADGE)
        val badgeLeft = left + pad
        val badgeTop = top + (dp(primaryHeightDp()) - badge) / 2f
        val headphones = activeEvent?.kind == IslandKind.HEADPHONES
        val glyph = activeEvent?.glyph ?: EventGlyph.NONE
        val status = glyph != EventGlyph.NONE
        if (headphones) {
            drawBadge(canvas, badgeLeft, badgeTop, badge, null, "", bolt = false, headphones = true)
        } else if (status) {
            drawBadge(canvas, badgeLeft, badgeTop, badge, null, "", bolt = false, glyph = glyph)
        } else {
            drawBadge(canvas, badgeLeft, badgeTop, badge, activeEvent?.icon, activeEvent?.appName.orEmpty(), bolt = false)
        }
        val textX = badgeLeft + badge + dp(14f)
        val mid = badgeTop + badge / 2f
        val hasSecondLine = eventBodyLines[1].isNotEmpty()
        val hasBody = eventBodyLines[0].isNotEmpty()
        val titlePaint = if (status) nameTextPaint else detailPaint
        val titleY = when {
            hasSecondLine -> mid - dp(11f)
            hasBody -> mid - dp(3f)
            else -> baselineFor(titlePaint, mid)
        }
        canvas.drawText(primaryDisplay, 0, primaryDisplay.length, textX, titleY, titlePaint)
        if (hasBody) canvas.drawText(eventBodyLines[0], 0, eventBodyLines[0].length, textX, titleY + dp(19f), secondaryPaint)
        if (hasSecondLine) canvas.drawText(eventBodyLines[1], 0, eventBodyLines[1].length, textX, titleY + dp(35f), secondaryPaint)

        if (!headphones && !status) {
            // "now" with the accent unread dot, right-aligned on the title line.
            val nowText = caps("now")
            canvas.drawText(nowText, right - pad, baselineFor(monoRightPaint, titleY - dp(4f)), monoRightPaint)
            canvas.drawCircle(right - pad - monoRightPaint.measureText(nowText) - dp(8f), titleY - dp(4f), dp(2.4f), accentPaint)
        }
        if (activeEvent != null && (activeEvent.open != null || headphones)) {
            bodyHit.set(left, top, right, top + dp(contentHeightDp()))
            bodyAction = if (headphones) PillAction.OPEN_HEADPHONES else PillAction.OPEN_EVENT
            if (headphones && headphoneState?.companionApp == null) {
                bodyHit.setEmpty()
                bodyAction = null
            }
        }
    }

    private fun meterPaint(): Paint = if (batteryPercent in 0..20 && !charging) dangerPaint else whitePaint

    private fun drawInfoCard(canvas: Canvas, left: Float, right: Float, top: Float) {
        val pad = dp(IslandLayout.PAD)
        val cy = top + dp(46f)
        heroText(canvas, primaryDisplay, left + pad, cy, dp(5.2f), dp(1.95f), whitePaint, DotFont.ALIGN_LEFT)
        // Date, then a small battery ring with its figure, stacked on the right.
        canvas.drawText(secondaryDisplay, 0, secondaryDisplay.length, right - pad, baselineFor(dateRightPaint, cy - dp(12f)), dateRightPaint)
        if (batteryPercent >= 0) {
            val ringR = dp(10f)
            val ringCx = right - pad - ringR
            val ringCy = cy + dp(16f)
            drawRingGauge(canvas, ringCx, ringCy, ringR - dp(1.5f), batteryPercent / 100f, batteryPercent <= 15 && !charging, bolt = false, count = 20, dotScale = 0.8f)
            canvas.drawText("$batteryPercent%", ringCx - ringR - dp(8f), baselineFor(monoRightPaint, ringCy), monoRightPaint)
        }
        var rowTop = top + dp(86f)
        if (agendaShown()) {
            drawAgendaRow(canvas, left, right, rowTop)
            rowTop += dp(IslandLayout.AGENDA_H)
        }
        if (quickActionsShown()) drawQuickRow(canvas, left, right, rowTop)
    }

    /** The next calendar event: its time, its title, and how long until it starts. */
    private fun drawAgendaRow(canvas: Canvas, left: Float, right: Float, top: Float) {
        val info = agenda ?: return
        val pad = dp(IslandLayout.PAD)
        val centerY = top + dp(IslandLayout.AGENDA_H) / 2f
        var relative = IslandAgenda.relative(info, System.currentTimeMillis())
        if (isClean) relative = relative.lowercase()
        val timeText = caps(DateFormat.getTimeFormat(context).format(Date(info.startMs)))
        var x = left + pad
        if (!isClean) {
            canvas.drawCircle(x + dp(2.4f), centerY, dp(2.4f), accentPaint)
            x += dp(12f)
        }
        canvas.drawText(timeText, x, baselineFor(monoSmallPaint, centerY), monoSmallPaint)
        canvas.drawText(relative, right - pad, baselineFor(monoRightPaint, centerY), monoRightPaint)
        val titleX = x + monoSmallPaint.measureText(timeText) + dp(10f)
        val room = right - pad - monoRightPaint.measureText(relative) - dp(10f) - titleX
        // An event with no title shows its time alone; nothing is made up in its place.
        if (info.title.isNotEmpty() && room > dp(24f)) {
            val title = ellipsize(info.title, secondaryPaint, room)
            canvas.drawText(title, 0, title.length, titleX, baselineFor(secondaryPaint, centerY), secondaryPaint)
        }
    }

    /** The home card's quick actions: equal-width buttons, white while the thing they switch is on. */
    private fun drawQuickRow(canvas: Canvas, left: Float, right: Float, rowTop: Float) {
        val pad = dp(IslandLayout.PAD)
        val gap = dp(8f)
        val count = quickActions.size.coerceAtMost(quickHits.size)
        if (count == 0) return
        val width = (right - left - 2 * pad - gap * (count - 1)) / count
        for (i in 0 until count) {
            val action = quickActions[i]
            val l = left + pad + i * (width + gap)
            quickHits[i].set(l, rowTop, l + width, rowTop + dp(IslandLayout.QUICK_H))
            val label = when (action.kind) {
                QuickKind.TORCH -> caps("Light")
                QuickKind.RINGER -> if (action.on) caps("Silent") else caps("Ring")
                QuickKind.FOCUS -> caps("Focus")
            }
            pressable(canvas, if (downQuick == i) Hit.QUICK else Hit.NONE, quickHits[i]) {
                drawPillButton(
                    canvas, quickHits[i], label,
                    if (action.on) whitePaint else surfacePaint,
                    if (action.on) BLACK else WHITE
                )
            }
        }
    }

    /**
     * Charging, and the low-battery and unplugged events: a ring of dots as the gauge, a big
     * dot-matrix percentage as the hero, and one supporting stat on the right.
     */
    private fun drawChargeCard(canvas: Canvas, left: Float, right: Float, top: Float) {
        val pad = dp(IslandLayout.PAD)
        val height = dp(IslandLayout.chargeHeight())
        val cy = top + height / 2f
        val low = eventIsPower() && eventState?.kind == IslandKind.LOW_BATTERY || (batteryPercent in 0..15 && !charging)
        val fraction = if (batteryPercent >= 0) batteryPercent / 100f else 0f

        val ringCx = left + pad + dp(IslandLayout.RING) / 2f
        drawRingGauge(canvas, ringCx, cy, dp(IslandLayout.RING) / 2f - dp(3f), fraction, low, bolt = charging)

        val heroX = ringCx + dp(IslandLayout.RING) / 2f + dp(18f)
        val pitch = dp(5.2f)
        val percent = if (batteryPercent >= 0) "$batteryPercent%" else "--"
        heroText(canvas, percent, heroX, cy - dp(7f), pitch, dp(1.95f), if (low) dangerPaint else whitePaint, DotFont.ALIGN_LEFT)
        // The top band already says CHARGING, so the caption adds something else.
        val caption = when {
            low -> caps("Low battery")
            charging -> caps("Power connected")
            else -> caps("On battery")
        }
        canvas.drawText(caption, heroX, baselineFor(monoSmallPaint, cy + dp(26f)), monoSmallPaint)

        // The one supporting stat, right-aligned: time to full when Android can estimate it.
        if (charging && chargeRemainingMs > 0L) {
            canvas.drawText(caps("Full in"), right - pad, baselineFor(monoRightPaint, cy - dp(16f)), monoRightPaint)
            val minutes = (chargeRemainingMs / 60_000L).coerceAtLeast(1L)
            val text = (minutes / 60L).toString() + ":" + (minutes % 60L).toString().padStart(2, '0')
            heroText(canvas, text, right - pad, cy + dp(6f), dp(3.1f), dp(1.15f), whitePaint, DotFont.ALIGN_RIGHT)
        }
    }

    private fun drawCallCard(canvas: Canvas, left: Float, right: Float, top: Float) {
        val call = callState ?: return
        val incoming = call.state == CallState.INCOMING
        val pad = dp(IslandLayout.PAD)
        val badge = dp(IslandLayout.CALL_BADGE)
        val badgeLeft = left + pad
        val badgeTop = top + dp(IslandLayout.TOP_GAP)
        drawBadge(canvas, badgeLeft, badgeTop, badge, null, call.name, bolt = false)
        val textX = badgeLeft + badge + dp(14f)
        val mid = badgeTop + badge / 2f
        canvas.drawText(primaryDisplay, 0, primaryDisplay.length, textX, mid - dp(2f), nameTextPaint)
        canvas.drawText(secondaryDisplay, 0, secondaryDisplay.length, textX, mid + dp(17f), monoSmallPaint)
        if (!incoming) {
            heroText(
                canvas, elapsedText(call.startedAtMs), right - pad, mid,
                dp(3.2f), dp(1.2f), whitePaint, DotFont.ALIGN_RIGHT
            )
        } else {
            // The ring pulses while it rings.
            val pulse = (SystemClock.uptimeMillis() % 1400L) / 1400f
            pulsePaint.color = accentNow
            pulsePaint.alpha = ((1f - pulse) * 170f).toInt()
            canvas.drawCircle(badgeLeft + badge / 2f, mid, badge / 2f + dp(6f) * pulse, pulsePaint)
        }
        if (call.open != null) {
            bodyHit.set(left, top, right, badgeTop + badge + dp(6f))
            bodyAction = PillAction.OPEN_CALL
        }

        if (!callHasButtons()) return
        val buttonTop = badgeTop + badge + dp(14f)
        val buttonHeight = dp(IslandLayout.CALL_BUTTON_H)
        if (incoming) {
            val gap = dp(12f)
            val half = (right - left - 2 * pad - gap) / 2f
            btnAHit.set(left + pad, buttonTop, left + pad + half, buttonTop + buttonHeight)
            btnBHit.set(btnAHit.right + gap, buttonTop, right - pad, buttonTop + buttonHeight)
            btnAAction = PillAction.DECLINE
            btnBAction = PillAction.ANSWER
            pressable(canvas, Hit.BTN_A, btnAHit) { drawPillButton(canvas, btnAHit, caps("Decline"), dangerPaint, WHITE) }
            pressable(canvas, Hit.BTN_B, btnBHit) { drawPillButton(canvas, btnBHit, caps("Answer"), if (isClean) successPaint else whitePaint, BLACK) }
        } else {
            btnBHit.set(left + pad, buttonTop, right - pad, buttonTop + buttonHeight)
            btnBAction = PillAction.HANG_UP
            pressable(canvas, Hit.BTN_B, btnBHit) { drawPillButton(canvas, btnBHit, caps("Hang up"), dangerPaint, WHITE) }
        }
    }

    private fun drawPillButton(canvas: Canvas, rect: RectF, label: String, background: Paint, textColor: Int) {
        val radius = rect.height() / 2f
        canvas.drawRoundRect(rect, radius, radius, background)
        buttonTextPaint.color = textColor
        canvas.drawText(label, rect.centerX(), baselineFor(buttonTextPaint, rect.centerY()), buttonTextPaint)
    }

    /**
     * A round badge on a hairline ring: the app's own small icon in white when Android gave us
     * one, otherwise the first letter in dot matrix. [bolt] and [headphones] draw their own glyph.
     */
    private fun drawBadge(
        canvas: Canvas, left: Float, top: Float, size: Float, icon: Bitmap?, name: String,
        bolt: Boolean, headphones: Boolean = false, glyph: EventGlyph = EventGlyph.NONE
    ) {
        val cx = left + size / 2f
        val cy = top + size / 2f
        drawRingButton(canvas, cx, cy, size / 2f, filled = false)
        if (glyph != EventGlyph.NONE) {
            drawStatusGlyph(canvas, cx, cy, size / dp(44f), glyph)
            return
        }
        if (bolt) {
            drawBolt(canvas, cx, cy, size * 0.26f)
            return
        }
        if (headphones) {
            drawHeadphoneGlyph(canvas, cx, cy, size * 0.36f)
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
            heroText(canvas, initial.toString(), cx, cy, size * 0.075f, size * 0.03f, whitePaint, DotFont.ALIGN_CENTER)
        } else {
            drawDotMatrix(canvas, cx, cy, compact = true)
        }
    }

    private fun drawMediaCard(canvas: Canvas, left: Float, right: Float, top: Float) {
        val media = mediaState ?: return
        val pad = dp(IslandLayout.PAD)

        val artSize = dp(IslandLayout.ART)
        val artLeft = left + pad
        val artTop = top + dp(IslandLayout.mediaArtTop())
        drawArt(canvas, media.art, artLeft, artTop, artSize, dp(IslandLayout.ART_RADIUS))
        val textX = artLeft + artSize + dp(14f)
        // Outside cover mode the top band is hidden, so the source app is named in the card.
        val showLabel = !coverMode
        if (showLabel) canvas.drawText(sectionText, 0, sectionText.length, textX, artTop + dp(11f), labelPaint)
        val titleY = artTop + dp(if (showLabel) 31f else 25f)
        canvas.drawText(primaryDisplay, 0, primaryDisplay.length, textX, titleY, detailPaint)
        canvas.drawText(secondaryDisplay, 0, secondaryDisplay.length, textX, titleY + dp(19f), secondaryPaint)
        // Tapping the cover or the title opens the player app.
        bodyHit.set(left, artTop - dp(4f), right, artTop + artSize + dp(4f))
        bodyAction = PillAction.OPEN_PLAYER

        val barY = top + dp(IslandLayout.mediaMeterCenter())
        val barLeft = left + pad + dp(32f)
        val barRight = right - pad - dp(32f)
        val duration = media.durationMs
        val fraction = displayedFraction(media)
        val shownMs = if (duration > 0L) (fraction * duration).toLong() else 0L
        canvas.drawText(formatMs(shownMs), left + pad, baselineFor(monoSmallPaint, barY), monoSmallPaint)
        if (duration > 0L) {
            canvas.drawText(formatMs(duration), right - pad, baselineFor(monoRightPaint, barY), monoRightPaint)
        }
        drawDotMeter(canvas, barLeft, barRight, barY, fraction, barPaint(), duration > 0L && media.canSeek, scrubbing)
        if (duration > 0L) {
            seekBarLeft = barLeft
            seekBarRight = barRight
            seekDurationMs = duration
            seekEnabled = media.canSeek
            seekHit.set(barLeft - dp(12f), barY - dp(16f), barRight + dp(12f), barY + dp(16f))
        }

        drawMediaControls(canvas, (left + right) / 2f, top + dp(IslandLayout.mediaControlsCenter()), media, (right - left) / 2f)
    }

    /**
     * A row of fine dots instead of a bar: lit up to [fraction], dim after. With [thumb] a short
     * red bar marks the exact position, and grows while the finger is on it.
     */
    private fun drawDotMeter(
        canvas: Canvas, left: Float, right: Float, cy: Float, fraction: Float, lit: Paint,
        thumb: Boolean, grabbed: Boolean = false
    ) {
        val span = right - left
        if (span <= 0f) return
        if (isClean) {
            // A rounded bar that thickens while a finger holds it, like the system sliders.
            val thickness = dp(if (grabbed) 8f else 5f)
            val filled = fraction.coerceIn(0f, 1f)
            barRect.set(left, cy - thickness / 2f, right, cy + thickness / 2f)
            canvas.drawRoundRect(barRect, thickness / 2f, thickness / 2f, trackPaint)
            if (filled > 0f) {
                barRect.set(left, cy - thickness / 2f, left + max(span * filled, thickness), cy + thickness / 2f)
                canvas.drawRoundRect(barRect, thickness / 2f, thickness / 2f, lit)
            }
            return
        }
        val count = (span / dp(5.6f)).toInt().coerceAtLeast(2)
        val step = span / (count - 1)
        val clamped = fraction.coerceIn(0f, 1f)
        val reached = clamped * (count - 1)
        val radius = dp(1.3f)
        for (i in 0 until count) {
            canvas.drawCircle(left + i * step, cy, radius, if (i <= reached) lit else offDotPaint)
        }
        if (thumb) {
            val x = left + span * clamped
            val halfW = if (grabbed) dp(2.4f) else dp(1.7f)
            val halfH = if (grabbed) dp(9f) else dp(7f)
            canvas.drawRoundRect(x - halfW, cy - halfH, x + halfW, cy + halfH, halfW, halfW, accentPaint)
        }
    }

    private fun drawMediaControls(canvas: Canvas, centerX: Float, cy: Float, media: MediaInfo, halfWidth: Float) {
        val transport = dp(IslandLayout.TRANSPORT_OFFSET)
        val hitHalfW = dp(28f)
        val hitHalfH = dp(26f)
        val prevX = centerX - transport
        val nextX = centerX + transport
        nextHit.set(nextX - hitHalfW, cy - hitHalfH, nextX + hitHalfW, cy + hitHalfH)
        playHit.set(centerX - hitHalfW, cy - hitHalfH, centerX + hitHalfW, cy + hitHalfH)
        prevHit.set(prevX - hitHalfW, cy - hitHalfH, prevX + hitHalfW, cy + hitHalfH)

        pressable(canvas, Hit.PREV, prevHit) {
            drawRingButton(canvas, prevX, cy, dp(IslandLayout.NAV_RADIUS), filled = false)
            drawSkip(canvas, prevX, cy, forward = false)
        }
        pressable(canvas, Hit.NEXT, nextHit) {
            drawRingButton(canvas, nextX, cy, dp(IslandLayout.NAV_RADIUS), filled = false)
            drawSkip(canvas, nextX, cy, forward = true)
        }
        pressable(canvas, Hit.PLAY, playHit) {
            drawRingButton(canvas, centerX, cy, dp(IslandLayout.PLAY_RADIUS), filled = true)
            if (media.playing) {
                canvas.drawRoundRect(centerX - dp(6.5f), cy - dp(8f), centerX - dp(2.2f), cy + dp(8f), dp(1.3f), dp(1.3f), blackPaint)
                canvas.drawRoundRect(centerX + dp(2.2f), cy - dp(8f), centerX + dp(6.5f), cy + dp(8f), dp(1.3f), dp(1.3f), blackPaint)
            } else {
                iconPath.rewind()
                iconPath.moveTo(centerX - dp(4.5f), cy - dp(9f))
                iconPath.lineTo(centerX + dp(8f), cy)
                iconPath.lineTo(centerX - dp(4.5f), cy + dp(9f))
                iconPath.close()
                canvas.drawPath(iconPath, blackPaint)
            }
        }

        // Loop / shuffle / like sit outside prev and next, only when the player offers them and
        // the card is wide enough that they do not crowd the transport row.
        val radius = dp(IslandLayout.SECONDARY_RADIUS)
        val offset = min(dp(IslandLayout.SECONDARY_OFFSET), halfWidth - dp(IslandLayout.PAD) - radius + dp(6f))
        val fits = offset - radius >= transport + dp(IslandLayout.NAV_RADIUS) + dp(4f)
        val l = slotLeft
        val r = slotRight
        if (fits && l != null) {
            val x = centerX - offset
            slotLeftHit.set(x - hitHalfW, cy - hitHalfH, x + hitHalfW, cy + hitHalfH)
            pressable(canvas, Hit.SLOT_LEFT, slotLeftHit) { drawSlot(canvas, l, x, cy) }
        }
        if (fits && r != null) {
            val x = centerX + offset
            slotRightHit.set(x - hitHalfW, cy - hitHalfH, x + hitHalfW, cy + hitHalfH)
            pressable(canvas, Hit.SLOT_RIGHT, slotRightHit) { drawSlot(canvas, r, x, cy) }
        }
    }

    /**
     * One of the player's own extra buttons. When the player's wording makes the state certain,
     * "on" is a solid white button with a black glyph and "off" is a dim ring; when it does not,
     * the button is a plain ring and no state is claimed. The player's own icon is used when we
     * could load it (so a green "on" state stays green); otherwise a glyph in the island's style.
     */
    private fun drawSlot(canvas: Canvas, slot: MediaSlotInfo, cx: Float, cy: Float) {
        val on = slot.hint == SlotHint.ON
        val dim = slot.hint == SlotHint.OFF
        drawRingButton(canvas, cx, cy, dp(IslandLayout.SECONDARY_RADIUS), filled = on)
        val icon = slot.icon
        if (icon != null) {
            val size = dp(19f)
            artRect.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
            artSrc.set(0, 0, icon.width, icon.height)
            val paint = when {
                !slot.tintWhite -> artPaint
                on -> iconTintBlackPaint
                dim -> iconTintGreyPaint
                else -> iconTintPaint
            }
            canvas.drawBitmap(icon, artSrc, artRect, paint)
            return
        }
        glyphStrokePaint.color = if (on) BLACK else if (dim) GREY else WHITE
        glyphStrokePaint.strokeWidth = dp(1.5f)
        when (slot.slot) {
            MediaSlot.REPEAT -> drawRepeatGlyph(canvas, cx, cy)
            MediaSlot.SHUFFLE -> drawShuffleGlyph(canvas, cx, cy)
            MediaSlot.LIKE -> drawHeartGlyph(canvas, cx, cy)
        }
        glyphStrokePaint.color = WHITE
        glyphStrokePaint.strokeWidth = dp(1.6f)
    }

    private val iconTintGreyPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = PorterDuffColorFilter(GREY, PorterDuff.Mode.SRC_IN)
    }
    private val iconTintBlackPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = PorterDuffColorFilter(BLACK, PorterDuff.Mode.SRC_IN)
    }

    private fun chevron(canvas: Canvas, x: Float, y: Float, dir: Float) {
        glyphPath.rewind()
        glyphPath.moveTo(x - dir * dp(2.6f), y - dp(2.6f))
        glyphPath.lineTo(x, y)
        glyphPath.lineTo(x - dir * dp(2.6f), y + dp(2.6f))
        canvas.drawPath(glyphPath, glyphStrokePaint)
    }

    /** Two arrows chasing round a rounded rectangle: the universal loop mark. */
    private fun drawRepeatGlyph(canvas: Canvas, cx: Float, cy: Float) {
        canvas.save()
        canvas.scale(0.82f, 0.82f, cx, cy)
        glyphPath.rewind()
        glyphPath.moveTo(cx - dp(7f), cy + dp(1.5f))
        glyphPath.lineTo(cx - dp(7f), cy - dp(1f))
        glyphPath.quadTo(cx - dp(7f), cy - dp(4f), cx - dp(4f), cy - dp(4f))
        glyphPath.lineTo(cx + dp(5.5f), cy - dp(4f))
        glyphPath.moveTo(cx + dp(7f), cy - dp(1.5f))
        glyphPath.lineTo(cx + dp(7f), cy + dp(1f))
        glyphPath.quadTo(cx + dp(7f), cy + dp(4f), cx + dp(4f), cy + dp(4f))
        glyphPath.lineTo(cx - dp(5.5f), cy + dp(4f))
        canvas.drawPath(glyphPath, glyphStrokePaint)
        chevron(canvas, cx + dp(6f), cy - dp(4f), 1f)
        chevron(canvas, cx - dp(6f), cy + dp(4f), -1f)
        canvas.restore()
    }

    private fun drawShuffleGlyph(canvas: Canvas, cx: Float, cy: Float) {
        canvas.save()
        canvas.scale(0.82f, 0.82f, cx, cy)
        glyphPath.rewind()
        glyphPath.moveTo(cx - dp(7.5f), cy - dp(4f))
        glyphPath.lineTo(cx - dp(3f), cy - dp(4f))
        glyphPath.cubicTo(cx + dp(1f), cy - dp(4f), cx - dp(1f), cy + dp(4f), cx + dp(3f), cy + dp(4f))
        glyphPath.lineTo(cx + dp(6f), cy + dp(4f))
        glyphPath.moveTo(cx - dp(7.5f), cy + dp(4f))
        glyphPath.lineTo(cx - dp(3f), cy + dp(4f))
        glyphPath.cubicTo(cx + dp(1f), cy + dp(4f), cx - dp(1f), cy - dp(4f), cx + dp(3f), cy - dp(4f))
        glyphPath.lineTo(cx + dp(6f), cy - dp(4f))
        canvas.drawPath(glyphPath, glyphStrokePaint)
        chevron(canvas, cx + dp(7f), cy + dp(4f), 1f)
        chevron(canvas, cx + dp(7f), cy - dp(4f), 1f)
        canvas.restore()
    }

    private fun drawHeartGlyph(canvas: Canvas, cx: Float, cy: Float) {
        canvas.save()
        canvas.scale(0.82f, 0.82f, cx, cy)
        glyphPath.rewind()
        glyphPath.moveTo(cx, cy + dp(6f))
        glyphPath.cubicTo(cx - dp(9f), cy - dp(0.5f), cx - dp(6f), cy - dp(7f), cx, cy - dp(3f))
        glyphPath.cubicTo(cx + dp(6f), cy - dp(7f), cx + dp(9f), cy - dp(0.5f), cx, cy + dp(6f))
        canvas.drawPath(glyphPath, glyphStrokePaint)
        canvas.restore()
    }

    /** Bell, muted bell, vibration and moon: the pictures for ringer and Focus changes. [k] scales a 44 dp badge. */
    private fun drawStatusGlyph(canvas: Canvas, cx: Float, cy: Float, k: Float, glyph: EventGlyph) {
        canvas.save()
        canvas.scale(k * 1.15f, k * 1.15f, cx, cy)
        glyphStrokePaint.color = WHITE
        glyphStrokePaint.strokeWidth = dp(1.7f)
        when (glyph) {
            EventGlyph.BELL, EventGlyph.BELL_OFF -> {
                glyphPath.rewind()
                glyphPath.moveTo(cx - dp(6f), cy + dp(3f))
                glyphPath.lineTo(cx - dp(6f), cy - dp(1f))
                glyphPath.quadTo(cx - dp(6f), cy - dp(7f), cx, cy - dp(7f))
                glyphPath.quadTo(cx + dp(6f), cy - dp(7f), cx + dp(6f), cy - dp(1f))
                glyphPath.lineTo(cx + dp(6f), cy + dp(3f))
                glyphPath.lineTo(cx + dp(7.5f), cy + dp(5f))
                glyphPath.lineTo(cx - dp(7.5f), cy + dp(5f))
                glyphPath.close()
                canvas.drawPath(glyphPath, glyphStrokePaint)
                canvas.drawCircle(cx, cy + dp(8.2f), dp(1.5f), whitePaint)
                if (glyph == EventGlyph.BELL_OFF) {
                    // The slash is the one red mark: the ringer is off.
                    glyphStrokePaint.color = IslandAppearance.DANGER
                    glyphStrokePaint.strokeWidth = dp(2f)
                    canvas.drawLine(cx - dp(9f), cy - dp(9f), cx + dp(9f), cy + dp(10f), glyphStrokePaint)
                }
            }
            EventGlyph.VIBRATE -> {
                canvas.drawRoundRect(cx - dp(3.6f), cy - dp(7f), cx + dp(3.6f), cy + dp(7f), dp(1.8f), dp(1.8f), glyphStrokePaint)
                for (side in intArrayOf(-1, 1)) {
                    canvas.drawLine(cx + side * dp(7f), cy - dp(3.5f), cx + side * dp(7f), cy + dp(3.5f), glyphStrokePaint)
                    canvas.drawLine(cx + side * dp(10.2f), cy - dp(2f), cx + side * dp(10.2f), cy + dp(2f), glyphStrokePaint)
                }
            }
            EventGlyph.MOON -> {
                canvas.drawCircle(cx, cy, dp(7.5f), whitePaint)
                canvas.drawCircle(cx + dp(4f), cy - dp(3f), dp(6.4f), surfacePaint)
            }
            EventGlyph.NONE -> Unit
        }
        glyphStrokePaint.color = WHITE
        glyphStrokePaint.strokeWidth = dp(1.6f)
        canvas.restore()
    }

    /** A headband and two ear cups, in the same outline weight as the transport icons. */
    private fun drawHeadphoneGlyph(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        artRect.set(cx - s * 0.78f, cy - s * 0.95f, cx + s * 0.78f, cy + s * 0.6f)
        canvas.drawArc(artRect, 180f, 180f, false, glyphStrokePaint)
        val cupW = s * 0.34f
        canvas.drawRoundRect(cx - s * 0.98f, cy - s * 0.15f, cx - s * 0.98f + cupW, cy + s * 0.75f, dp(1.4f), dp(1.4f), whitePaint)
        canvas.drawRoundRect(cx + s * 0.98f - cupW, cy - s * 0.15f, cx + s * 0.98f, cy + s * 0.75f, dp(1.4f), dp(1.4f), whitePaint)
    }

    /** A solid skip glyph: a triangle and a bar, balanced inside its ring. */
    private fun drawSkip(canvas: Canvas, cx: Float, cy: Float, forward: Boolean) {
        val s = if (forward) 1f else -1f
        iconPath.rewind()
        iconPath.moveTo(cx - s * dp(5.5f), cy - dp(6.5f))
        iconPath.lineTo(cx + s * dp(4.5f), cy)
        iconPath.lineTo(cx - s * dp(5.5f), cy + dp(6.5f))
        iconPath.close()
        canvas.drawPath(iconPath, whitePaint)
        canvas.drawRoundRect(
            if (forward) cx + dp(5.6f) else cx - dp(7.8f), cy - dp(6.5f),
            if (forward) cx + dp(7.8f) else cx - dp(5.6f), cy + dp(6.5f), dp(1f), dp(1f), whitePaint
        )
    }

    /** Rounded cover art with a hairline, or a dot-matrix tile when the player gave no picture. */
    private fun drawArt(canvas: Canvas, bitmap: Bitmap?, left: Float, top: Float, size: Float, radius: Float) {
        artRect.set(left, top, left + size, top + size)
        if (bitmap == null) {
            canvas.drawRoundRect(artRect, radius, radius, surfacePaint)
            if (!isClean) canvas.drawRoundRect(artRect, radius, radius, ringPaint)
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
        if (!isClean) canvas.drawRoundRect(artRect, radius, radius, ringPaint)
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

    /**
     * Columns of dots that rise and fall, the top lit dot of each column in red. Compact enough
     * to sit in the top band beside the camera.
     */
    private fun drawEqualizer(canvas: Canvas, centerX: Float, centerY: Float, columns: Int = 3, pitch: Float = 4.2f, dot: Float = 1.25f) {
        val spacing = dp(pitch)
        val radius = dp(dot)
        val rows = 4
        val t = (SystemClock.uptimeMillis() % 100_000L) / 1000f
        if (isClean) {
            // Rounded bars that rise and fall, all in the accent.
            val barWidth = max(spacing * 0.55f, dp(1.8f))
            val tallest = spacing * (rows - 1) + radius * 2f
            val shortest = tallest * 0.25f
            for (i in 0 until columns) {
                val wave = (sin(t * (5.1f + i * 1.3f) + i * 1.9f) + 1f) / 2f
                val h = shortest + (tallest - shortest) * wave
                val x = centerX + (i - (columns - 1) / 2f) * spacing
                barRect.set(x - barWidth / 2f, centerY - h / 2f, x + barWidth / 2f, centerY + h / 2f)
                canvas.drawRoundRect(barRect, barWidth / 2f, barWidth / 2f, accentPaint)
            }
            return
        }
        for (i in 0 until columns) {
            val wave = (sin(t * (5.1f + i * 1.3f) + i * 1.9f) + 1f) / 2f
            val lit = 1 + (wave * (rows - 1)).toInt()
            val x = centerX + (i - (columns - 1) / 2f) * spacing
            for (row in 0 until rows) {
                val y = centerY + ((rows - 1) / 2f - row) * spacing
                val paint = when {
                    row == lit - 1 -> accentPaint
                    row < lit -> whitePaint
                    else -> offDotPaint
                }
                canvas.drawCircle(x, y, radius, paint)
            }
        }
    }

    /**
     * A ring of dots, the way Nothing's Glyph Interface draws a level: lit dots run clockwise
     * from the top, the leading dot is red, the rest are dim. [danger] turns the whole arc red.
     */
    private fun drawRingGauge(
        canvas: Canvas, cx: Float, cy: Float, radius: Float, fraction: Float, danger: Boolean, bolt: Boolean,
        count: Int = RING_DOTS, dotScale: Float = 1f
    ) {
        val clamped = fraction.coerceIn(0f, 1f)
        if (isClean) {
            // A smooth ring: a faint full circle with the level drawn over it from the top.
            val stroke = max(radius * 0.16f, dp(2f))
            arcTrackPaint.strokeWidth = stroke
            arcPaint.strokeWidth = stroke
            arcPaint.color = if (danger) IslandAppearance.DANGER else accentNow
            artRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
            canvas.drawArc(artRect, 0f, 360f, false, arcTrackPaint)
            if (clamped > 0f) canvas.drawArc(artRect, -90f, 360f * clamped, false, arcPaint)
            if (bolt) drawBolt(canvas, cx, cy, radius * 0.3f)
            return
        }
        val lit = if (clamped <= 0f) 0 else (clamped * count).roundToInt().coerceIn(1, count)
        for (i in 0 until count) {
            val angle = -Math.PI / 2.0 + i * 2.0 * Math.PI / count
            val x = cx + radius * Math.cos(angle).toFloat()
            val y = cy + radius * Math.sin(angle).toFloat()
            when {
                i == lit - 1 -> canvas.drawCircle(x, y, dp(2.3f) * dotScale, if (danger) dangerPaint else accentPaint)
                i < lit -> canvas.drawCircle(x, y, dp(1.6f) * dotScale, if (danger) dangerPaint else whitePaint)
                else -> canvas.drawCircle(x, y, dp(1.1f) * dotScale, offDotPaint)
            }
        }
        if (bolt) drawBolt(canvas, cx, cy, radius * 0.3f)
    }

    /** A round button: a hairline ring on black, or solid white when it is the primary or switched-on one. */
    private fun drawRingButton(canvas: Canvas, cx: Float, cy: Float, radius: Float, filled: Boolean) {
        if (filled) {
            canvas.drawCircle(cx, cy, radius, whitePaint)
        } else {
            canvas.drawCircle(cx, cy, radius, surfacePaint)
            if (!isClean) canvas.drawCircle(cx, cy, radius - ringPaint.strokeWidth / 2f, ringPaint)
        }
    }

    private fun drawDotMatrix(canvas: Canvas, centerX: Float, centerY: Float, compact: Boolean) {
        if (isClean) {
            // No cover art: a quiet music note on the tile. Tiny tiles stay empty.
            if (!compact) drawNoteGlyph(canvas, centerX, centerY, dp(9f))
            return
        }
        val spacing = if (compact) dp(4.6f) else dp(5.5f)
        val radius = if (compact) dp(1.05f) else dp(1.3f)
        val startX = centerX - spacing
        val startY = centerY - spacing
        for (row in 0..2) {
            for (column in 0..2) {
                val isAccent = (row == 0 && column == 2) || (row == 2 && column == 0)
                val paint = when {
                    isAccent && !compact -> accentPaint
                    row == 1 && column == 1 -> whitePaint
                    else -> dimDotPaint
                }
                canvas.drawCircle(startX + column * spacing, startY + row * spacing, radius, paint)
            }
        }
    }

    /**
     * Big numerals. The dot look draws them with [DotFont]; the clean look uses the system font.
     * The arguments are [DotFont.draw]'s, so both looks lay out identically: [pitch] sets the size.
     */
    private fun heroText(
        canvas: Canvas, text: CharSequence, x: Float, centerY: Float, pitch: Float, dotRadius: Float,
        paint: Paint, align: Int
    ) {
        if (!isClean) {
            DotFont.draw(canvas, text, x, centerY, pitch, dotRadius, paint, align)
            return
        }
        heroPaint.color = paint.color
        heroPaint.textSize = pitch * HERO_SIZE_PER_PITCH
        heroPaint.textAlign = when (align) {
            DotFont.ALIGN_LEFT -> Paint.Align.LEFT
            DotFont.ALIGN_RIGHT -> Paint.Align.RIGHT
            else -> Paint.Align.CENTER
        }
        // Numerals sit on the baseline, so centre their height (not the font's line) on centerY.
        canvas.drawText(text, 0, text.length, x, centerY + heroPaint.textSize * DIGIT_HALF_HEIGHT, heroPaint)
    }

    /** The colour of a progress fill: the accent in the clean look, white in the dot look. */
    private fun barPaint(): Paint = if (isClean) accentPaint else whitePaint

    /** A music note: a head, a stem and a flag. */
    private fun drawNoteGlyph(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        canvas.drawCircle(cx - s * 0.22f, cy + s * 0.55f, s * 0.42f, mutedPaint)
        canvas.drawRoundRect(cx + s * 0.02f, cy - s * 0.85f, cx + s * 0.2f, cy + s * 0.55f, s * 0.09f, s * 0.09f, mutedPaint)
        iconPath.rewind()
        iconPath.moveTo(cx + s * 0.02f, cy - s * 0.85f)
        iconPath.quadTo(cx + s * 0.75f, cy - s * 0.65f, cx + s * 0.6f, cy + s * 0.05f)
        iconPath.quadTo(cx + s * 0.55f, cy - s * 0.45f, cx + s * 0.2f, cy - s * 0.45f)
        iconPath.close()
        canvas.drawPath(iconPath, mutedPaint)
    }

    /** A speaker with a sound arc, for the volume bar. */
    private fun drawSpeakerGlyph(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        glyphPath.rewind()
        glyphPath.moveTo(cx - s * 0.95f, cy - s * 0.35f)
        glyphPath.lineTo(cx - s * 0.5f, cy - s * 0.35f)
        glyphPath.lineTo(cx + s * 0.05f, cy - s * 0.85f)
        glyphPath.lineTo(cx + s * 0.05f, cy + s * 0.85f)
        glyphPath.lineTo(cx - s * 0.5f, cy + s * 0.35f)
        glyphPath.lineTo(cx - s * 0.95f, cy + s * 0.35f)
        glyphPath.close()
        canvas.drawPath(glyphPath, mutedPaint)
        glyphStrokePaint.color = 0xFF6E6E73.toInt()
        glyphStrokePaint.strokeWidth = dp(1.5f)
        artRect.set(cx - s * 0.55f, cy - s * 0.6f, cx + s * 0.85f, cy + s * 0.6f)
        canvas.drawArc(artRect, -50f, 100f, false, glyphStrokePaint)
        glyphStrokePaint.color = WHITE
        glyphStrokePaint.strokeWidth = dp(1.6f)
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
        canvas.drawPath(iconPath, accentPaint)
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
        if (live.kind == LiveKind.STATUS) {
            live.shortText.uppercase().take(6)
        } else if (live.kind == LiveKind.PROGRESS) {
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
    // Volume (the music stream, for the headphone strip)
    // ---------------------------------------------------------------------------------------

    private var volumeScrubbing = false
    private var volumeScrubFraction = 0f
    private var volumeCached = 0f
    private var volumeCachedAt = 0L
    private var lastVolumeIndex = -1

    private fun currentVolume(): Float {
        val now = SystemClock.uptimeMillis()
        if (now - volumeCachedAt > 250L) {
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            volumeCached = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
            volumeCachedAt = now
        }
        return volumeCached
    }

    private fun applyVolume(fraction: Float) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val index = (fraction.coerceIn(0f, 1f) * max).roundToInt().coerceIn(0, max)
        if (index != lastVolumeIndex) {
            lastVolumeIndex = index
            try {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, index, 0)
            } catch (ignored: SecurityException) {
                // Some modes (Do Not Disturb policies) refuse; the bar then simply snaps back.
            }
            tick()
        }
        volumeCached = fraction.coerceIn(0f, 1f)
        volumeCachedAt = SystemClock.uptimeMillis()
    }

    private fun volumeFractionAt(x: Float): Float {
        val span = volumeBarRight - volumeBarLeft
        return if (span <= 0f) 0f else ((x - volumeBarLeft) / span).coerceIn(0f, 1f)
    }

    // ---------------------------------------------------------------------------------------
    // Ticker. Runs only while something animates: the equaliser, the progress bar or a timer.
    // The springs have their own loop; this one is for content that changes with the clock.
    // ---------------------------------------------------------------------------------------

    private var ticking = false
    private var suspended = false
    // The minute the idle clock was last built for, so the time flips exactly when the minute does.
    private var lastClockMinute = 0L

    /** The REST pill stops animating while the stage covers it. */
    fun setSuspended(value: Boolean) {
        suspended = value
        updateTicker()
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!shouldTick()) {
                ticking = false
                return
            }
            if (mode == Mode.READY && progressValue() > 0.5f) {
                val minute = System.currentTimeMillis() / 60_000L
                if (minute != lastClockMinute) {
                    lastClockMinute = minute
                    rebuildContent()
                }
            }
            invalidate()
            postDelayed(this, tickInterval())
        }
    }

    private fun shouldTick(): Boolean {
        if (!isAttachedToWindow || visibility != VISIBLE || suspended) return false
        val open = progressValue() > 0.05f
        if (role == PillRole.STAGE && !open) return false
        if (role == PillRole.REST && shownWingDp() < 1f && !(!coverMode && hasLiveActivity())) return false
        val media = mediaState
        val call = callState
        return (media != null && media.playing) ||
            (call != null && call.state == CallState.ONGOING) ||
            liveState?.kind == LiveKind.TIMER ||
            (open && mode == Mode.READY)
    }

    private fun tickInterval(): Long = when {
        progressValue() > 0.5f && mediaState?.playing == true -> TICK_EXPANDED_MS
        progressValue() > 0.5f -> TICK_SLOW_MS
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
        if (anyUnsettled()) startMotion()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tickRunnable)
        removeCallbacks(longPressRunnable)
        motionLoop.stop()
        ticking = false
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) {
            updateTicker()
            if (anyUnsettled()) startMotion()
        }
    }

    // ---------------------------------------------------------------------------------------
    // Touch. REST: tap, long-press, and pulling down to open the card with the finger.
    // STAGE: card controls, scrubbing, pulling up to close with the finger, tap to close.
    // ---------------------------------------------------------------------------------------

    private var downX = 0f
    private var downY = 0f
    private var downHit = Hit.NONE
    private var downOutside = false
    private var gestureHandled = false
    private var dragActive = false
    private var scrubbing = false
    private var scrubFraction = 0f
    private var seekHoldUntil = 0L
    private var seekHoldFraction = 0f
    private var velocity: VelocityTracker? = null

    private val dragTravelPx: Float get() = dp(DRAG_TRAVEL_DP)

    private val longPressRunnable = Runnable {
        gestureHandled = true
        releasePress()
        haptic(HapticFeedbackConstants.LONG_PRESS)
        if (role == PillRole.REST) {
            // Long-press on the collapsed island expands it. The stage was warmed on touch-down,
            // so the spring starts at once; then the stage is let go of.
            onLongPressRest?.invoke()
            onTouchCancelRest?.invoke()
        } else {
            onDismiss?.invoke()
        }
    }

    private fun haptic(kind: Int) {
        if (hapticsEnabled) performHapticFeedback(kind)
    }

    private fun tick() = haptic(HapticFeedbackConstants.CLOCK_TICK)

    private fun gestureStartHaptic() =
        haptic(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_START else HapticFeedbackConstants.CLOCK_TICK)

    private fun confirmHaptic() =
        haptic(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CLOCK_TICK)

    private fun press(hit: Hit) {
        val pressable = hit == Hit.PLAY || hit == Hit.PREV || hit == Hit.NEXT || hit == Hit.SLOT_LEFT ||
            hit == Hit.SLOT_RIGHT || hit == Hit.BTN_A || hit == Hit.BTN_B || hit == Hit.QUICK
        if (!pressable || reduceMotion) return
        pressedHit = hit
        pressSpring.retarget(0.86f)
        startMotion()
    }

    private fun releasePress() {
        if (pressedHit == Hit.NONE) return
        pressSpring.retarget(1f)
        startMotion()
        // Keep drawing it scaled until the spring is back, then forget which one it was.
        postOnAnimation { if (pressSpring.target == 1f && pressSpring.settled) pressedHit = Hit.NONE }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean =
        if (role == PillRole.REST) restTouch(event) else stageTouch(event)

    private fun trackVelocity(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            velocity?.recycle()
            velocity = VelocityTracker.obtain()
        }
        velocity?.addMovement(event)
    }

    private fun yVelocityPxPerSec(): Float {
        val v = velocity ?: return 0f
        v.computeCurrentVelocity(1000)
        return v.yVelocity
    }

    private fun endTracking() {
        velocity?.recycle()
        velocity = null
    }

    private fun restTouch(event: MotionEvent): Boolean {
        trackVelocity(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                gestureHandled = false
                dragActive = false
                // Get the stage ready while the finger is still going down, so a tap or a pull
                // starts moving on the very next frame.
                onTouchDownRest?.invoke()
                postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout().toLong())
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (!gestureHandled && !dragActive && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                    removeCallbacks(longPressRunnable)
                }
                if (!gestureHandled && !dragActive && dy > touchSlop * 0.75f && dy > abs(dx) * 0.8f) {
                    dragActive = true
                    removeCallbacks(longPressRunnable)
                    gestureStartHaptic()
                }
                if (dragActive) onDragProgress?.invoke(rubberBand(dy / dragTravelPx, 1f))
                return true
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPressRunnable)
                if (dragActive) {
                    dragActive = false
                    val vy = yVelocityPxPerSec()
                    val progress = rubberBand((event.y - downY) / dragTravelPx, 1f)
                    val projected = progress + projectedTravel(vy) / dragTravelPx
                    val expand = projected > DRAG_COMMIT_OPEN
                    if (expand) confirmHaptic()
                    onDragEnd?.invoke(expand, vy / dragTravelPx)
                } else if (!gestureHandled) {
                    val stayedPut = abs(event.x - downX) <= touchSlop && abs(event.y - downY) <= touchSlop
                    // Toggle first and release the stage afterwards: the stage was warmed on
                    // touch-down, and letting it go before the click would hide it again for nothing.
                    if (stayedPut) {
                        tick()
                        val tap = onTapRest
                        if (tap != null) tap() else performClick()
                    }
                    onTouchCancelRest?.invoke()
                }
                endTracking()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                if (dragActive) {
                    dragActive = false
                    onDragEnd?.invoke(false, 0f)
                } else {
                    onTouchCancelRest?.invoke()
                }
                endTracking()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun stageTouch(event: MotionEvent): Boolean {
        trackVelocity(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                gestureHandled = false
                dragActive = false
                scrubbing = false
                volumeScrubbing = false
                downOutside = !pillRect.contains(event.x, event.y)
                downHit = if (progressValue() >= 0.8f) hitAt(event.x, event.y) else Hit.NONE
                downRow = if (downHit == Hit.ROW) hitRow else -1
                downQuick = if (downHit == Hit.QUICK) hitQuick else -1
                downRowEvent = if (downHit == Hit.ROW) rowEvents.getOrNull(hitRow) else null
                if (downHit == Hit.SEEK) {
                    // A bar that cannot seek still swallows the touch so it does not collapse the card.
                    gestureHandled = true
                    if (seekEnabled) {
                        scrubbing = true
                        scrubFraction = fractionAt(event.x)
                        tick()
                        invalidate()
                    }
                    return true
                }
                if (downHit == Hit.VOLUME) {
                    gestureHandled = true
                    volumeScrubbing = true
                    volumeScrubFraction = volumeFractionAt(event.x)
                    applyVolume(volumeScrubFraction)
                    invalidate()
                    return true
                }
                press(downHit)
                postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout().toLong())
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (scrubbing) {
                    scrubFraction = fractionAt(event.x)
                    invalidate()
                    return true
                }
                if (volumeScrubbing) {
                    volumeScrubFraction = volumeFractionAt(event.x)
                    applyVolume(volumeScrubFraction)
                    invalidate()
                    return true
                }
                val dx = event.x - downX
                val dy = event.y - downY
                if (!gestureHandled && !dragActive && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                    removeCallbacks(longPressRunnable)
                    releasePress()
                }
                if (!gestureHandled && !dragActive && dy < -touchSlop && -dy > abs(dx)) {
                    // Pulling the open card up: the card follows the finger from here.
                    dragActive = true
                    removeCallbacks(longPressRunnable)
                    gestureStartHaptic()
                    onDragBegin?.invoke()
                }
                if (dragActive) {
                    val offset = -dy / dragTravelPx
                    // Linear while closing, a little resistance if pushed past fully open.
                    val p = if (offset >= 0f) 1f - offset else 1f + rubberBand(-offset, 0.2f)
                    dragTo(p.coerceAtLeast(-0.05f))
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
                    tick()
                    onInteraction?.invoke()
                    invalidate()
                } else if (volumeScrubbing) {
                    volumeScrubbing = false
                    onInteraction?.invoke()
                    invalidate()
                } else if (dragActive) {
                    dragActive = false
                    val vy = yVelocityPxPerSec()
                    val progress = progressValue()
                    val projected = progress + projectedTravel(vy) / dragTravelPx
                    val stayOpen = projected > DRAG_KEEP_OPEN
                    if (!stayOpen) confirmHaptic()
                    onDragEnd?.invoke(stayOpen, vy / dragTravelPx)
                } else {
                    releasePress()
                    val stayedPut = abs(event.x - downX) <= touchSlop && abs(event.y - downY) <= touchSlop
                    if (!gestureHandled && stayedPut) handleTap(event.x, event.y)
                }
                endTracking()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                releasePress()
                scrubbing = false
                volumeScrubbing = false
                if (dragActive) {
                    dragActive = false
                    onDragEnd?.invoke(true, 0f)
                }
                endTracking()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun rowAt(x: Float, y: Float): Int {
        for (i in 0 until rowCount) if (rowHits[i].contains(x, y)) return i
        return -1
    }

    private fun quickAt(x: Float, y: Float): Int {
        for (i in quickHits.indices) if (quickHits[i].contains(x, y)) return i
        return -1
    }

    private fun dispatchQuick(index: Int): Boolean = when (quickActions.getOrNull(index)?.kind) {
        QuickKind.TORCH -> dispatch(PillAction.TOGGLE_TORCH)
        QuickKind.RINGER -> dispatch(PillAction.TOGGLE_RINGER)
        QuickKind.FOCUS -> dispatch(PillAction.TOGGLE_FOCUS)
        null -> false
    }

    private fun quickLabel(index: Int): String {
        val action = quickActions.getOrNull(index) ?: return ""
        return when (action.kind) {
            QuickKind.TORCH -> if (action.on) "Turn flashlight off" else "Turn flashlight on"
            QuickKind.RINGER -> if (action.on) "Ringer is silent. Turn the ringer on" else "Ringer is on. Switch to vibrate"
            QuickKind.FOCUS -> if (action.on) "Do Not Disturb is on. Turn it off" else "Turn Do Not Disturb on"
        }
    }

    private fun hitAt(x: Float, y: Float): Hit = when {
        rowAt(x, y).also { hitRow = it } >= 0 -> Hit.ROW
        seekHit.contains(x, y) -> Hit.SEEK
        volumeHit.contains(x, y) -> Hit.VOLUME
        playHit.contains(x, y) -> Hit.PLAY
        nextHit.contains(x, y) -> Hit.NEXT
        prevHit.contains(x, y) -> Hit.PREV
        slotLeftHit.contains(x, y) -> Hit.SLOT_LEFT
        slotRightHit.contains(x, y) -> Hit.SLOT_RIGHT
        btnAHit.contains(x, y) -> Hit.BTN_A
        btnBHit.contains(x, y) -> Hit.BTN_B
        quickAt(x, y).also { hitQuick = it } >= 0 -> Hit.QUICK
        headphoneHit.contains(x, y) -> Hit.HEADPHONES
        bodyHit.contains(x, y) -> Hit.BODY
        else -> Hit.NONE
    }

    private fun fractionAt(x: Float): Float {
        val span = seekBarRight - seekBarLeft
        if (span <= 0f) return 0f
        return ((x - seekBarLeft) / span).coerceIn(0f, 1f)
    }

    private fun handleTap(x: Float, y: Float) {
        val hit = if (progressValue() >= 0.8f) hitAt(x, y) else Hit.NONE
        // The finger must lift on the same control it went down on.
        if (hit != Hit.NONE && hit == downHit && !(hit == Hit.QUICK && hitQuick != downQuick)) {
            if (activate(hit)) {
                tick()
                onInteraction?.invoke()
                return
            }
        }
        // Anything else, including the transparent edge of the window, closes the card.
        performClick()
    }

    /** Performs what a control does. Shared by touch and by TalkBack, so they can never differ. */
    private fun activate(hit: Hit): Boolean = when (hit) {
        Hit.PLAY -> { IslandBus.mediaActions?.togglePlayPause(); true }
        Hit.NEXT -> { IslandBus.mediaActions?.skipNext(); true }
        Hit.PREV -> { IslandBus.mediaActions?.skipPrevious(); true }
        Hit.SLOT_LEFT -> slotLeft?.let { IslandBus.mediaActions?.pressSlot(it.slot) } ?: false
        Hit.SLOT_RIGHT -> slotRight?.let { IslandBus.mediaActions?.pressSlot(it.slot) } ?: false
        Hit.BTN_A -> dispatch(btnAAction)
        Hit.BTN_B -> dispatch(btnBAction)
        Hit.BODY -> dispatch(bodyAction)
        Hit.HEADPHONES -> dispatch(PillAction.OPEN_HEADPHONES)
        Hit.QUICK -> dispatchQuick(hitQuick)
        Hit.ROW -> {
            val ev = rowEvents.getOrNull(hitRow.takeIf { it >= 0 } ?: downRow)
            if (ev != null && (downRowEvent == null || ev === downRowEvent)) {
                onOpenNotification?.invoke(ev)
                true
            } else {
                false
            }
        }
        else -> false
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
    // TalkBack. The card is drawn on one canvas, so every control is exposed as a virtual node
    // with a label, a role and an action. The loop button carries the player's own label.
    // ---------------------------------------------------------------------------------------

    private fun a11yBounds(id: Int): RectF? = when (id) {
        ID_PLAY -> playHit
        ID_PREV -> prevHit
        ID_NEXT -> nextHit
        ID_SEEK -> seekHit
        ID_BODY -> bodyHit
        ID_BTN_A -> btnAHit
        ID_BTN_B -> btnBHit
        ID_SLOT_L -> slotLeftHit
        ID_SLOT_R -> slotRightHit
        ID_VOLUME -> volumeHit
        ID_HEADPHONES -> headphoneHit
        in ID_QUICK0..ID_QUICK2 -> quickHits[id - ID_QUICK0]
        else -> if (id >= ID_ROW0 && id - ID_ROW0 < rowCount) rowHits[id - ID_ROW0] else null
    }?.takeIf { !it.isEmpty }

    private fun a11yIds(): List<Int> {
        val ids = ArrayList<Int>()
        for (id in ID_PLAY..ID_QUICK2) if (a11yBounds(id) != null) ids.add(id)
        for (i in 0 until rowCount) ids.add(ID_ROW0 + i)
        return ids
    }

    private fun a11yLabel(id: Int): String = when (id) {
        ID_PLAY -> if (mediaState?.playing == true) "Pause" else "Play"
        ID_PREV -> "Previous track"
        ID_NEXT -> "Next track"
        ID_SEEK -> "Playback position"
        ID_BODY -> when (bodyAction) {
            PillAction.OPEN_PLAYER -> "Open ${mediaState?.appName?.ifBlank { null } ?: "player"}"
            PillAction.OPEN_CALL -> "Open call"
            PillAction.OPEN_HEADPHONES -> "Open ${headphoneState?.companionLabel?.lowercase()?.ifBlank { null } ?: "headphone app"}"
            else -> "Open notification"
        }
        ID_BTN_A, ID_BTN_B -> when (if (id == ID_BTN_A) btnAAction else btnBAction) {
            PillAction.DECLINE -> "Decline call"
            PillAction.ANSWER -> "Answer call"
            PillAction.HANG_UP -> "Hang up"
            PillAction.CLEAR_HISTORY -> "Clear recent notifications"
            PillAction.OPEN_LIVE -> "Open ${liveState?.appName ?: "activity"}"
            else -> "Button"
        }
        ID_SLOT_L -> slotLeft?.label ?: ""
        ID_SLOT_R -> slotRight?.label ?: ""
        ID_VOLUME -> "Volume"
        in ID_QUICK0..ID_QUICK2 -> quickLabel(id - ID_QUICK0)
        ID_HEADPHONES -> "Open ${headphoneState?.companionLabel?.lowercase()?.ifBlank { null } ?: "headphone app"}"
        else -> rowEvents.getOrNull(id - ID_ROW0)?.let { it.title.ifBlank { it.appName } + ". " + it.body } ?: ""
    }

    private fun newNode(id: Int): AccessibilityNodeInfo =
        if (Build.VERSION.SDK_INT >= 30) {
            AccessibilityNodeInfo(this, id)
        } else {
            @Suppress("DEPRECATION")
            AccessibilityNodeInfo.obtain(this, id)
        }

    private fun percentRange(current: Float): AccessibilityNodeInfo.RangeInfo =
        if (Build.VERSION.SDK_INT >= 30) {
            AccessibilityNodeInfo.RangeInfo(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT, 0f, 100f, current)
        } else {
            @Suppress("DEPRECATION")
            AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT, 0f, 100f, current)
        }

    private val a11yProvider = object : AccessibilityNodeProvider() {
        override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? {
            if (virtualViewId == HOST_VIEW_ID) {
                val host = if (Build.VERSION.SDK_INT >= 30) {
                    AccessibilityNodeInfo(this@IslandPillView)
                } else {
                    @Suppress("DEPRECATION")
                    AccessibilityNodeInfo.obtain(this@IslandPillView)
                }
                this@IslandPillView.onInitializeAccessibilityNodeInfo(host)
                host.contentDescription = cardDescription()
                for (id in a11yIds()) host.addChild(this@IslandPillView, id)
                return host
            }
            val rect = a11yBounds(virtualViewId) ?: return null
            val info = newNode(virtualViewId)
            info.setParent(this@IslandPillView)
            info.packageName = context.packageName
            info.className = when (virtualViewId) {
                ID_SEEK, ID_VOLUME -> "android.widget.SeekBar"
                ID_SLOT_L, ID_SLOT_R -> if (slotFor(virtualViewId)?.hint != SlotHint.UNKNOWN) "android.widget.ToggleButton" else "android.widget.Button"
                in ID_QUICK0..ID_QUICK2 -> "android.widget.ToggleButton"
                else -> "android.widget.Button"
            }
            info.contentDescription = a11yLabel(virtualViewId)
            info.isEnabled = true
            info.isVisibleToUser = true
            val inParent = Rect(rect.left.toInt(), rect.top.toInt(), rect.right.toInt(), rect.bottom.toInt())
            @Suppress("DEPRECATION")
            info.setBoundsInParent(inParent)
            val origin = IntArray(2)
            getLocationOnScreen(origin)
            info.setBoundsInScreen(Rect(inParent).apply { offset(origin[0], origin[1]) })
            when (virtualViewId) {
                ID_SEEK -> {
                    val media = mediaState
                    info.rangeInfo = percentRange((media?.let { displayedFraction(it) } ?: 0f) * 100f)
                    if (seekEnabled) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS)
                    info.isFocusable = true
                }
                ID_VOLUME -> {
                    info.rangeInfo = percentRange(currentVolume() * 100f)
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS)
                    info.isFocusable = true
                }
                else -> {
                    info.isClickable = true
                    info.isFocusable = true
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
                    if (virtualViewId in ID_QUICK0..ID_QUICK2) {
                        info.isCheckable = true
                        info.isChecked = quickActions.getOrNull(virtualViewId - ID_QUICK0)?.on == true
                    }
                    val slot = slotFor(virtualViewId)
                    if (slot != null && slot.hint != SlotHint.UNKNOWN) {
                        // The wording of the player's own label told us the state: expose it as a toggle.
                        info.isCheckable = true
                        info.isChecked = slot.hint == SlotHint.ON
                    }
                }
            }
            return info
        }

        override fun performAction(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
            if (virtualViewId == HOST_VIEW_ID) return this@IslandPillView.performAccessibilityAction(action, arguments)
            when (action) {
                AccessibilityNodeInfo.ACTION_CLICK -> {
                    val hit = hitForId(virtualViewId)
                    if (virtualViewId >= ID_ROW0) hitRow = virtualViewId - ID_ROW0
                    if (virtualViewId in ID_QUICK0..ID_QUICK2) hitQuick = virtualViewId - ID_QUICK0
                    val ok = activate(hit)
                    if (ok) onInteraction?.invoke()
                    return ok
                }
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id -> {
                    val value = arguments?.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE) ?: return false
                    val fraction = (value / 100f).coerceIn(0f, 1f)
                    if (virtualViewId == ID_SEEK && seekEnabled && seekDurationMs > 0L) {
                        IslandBus.mediaActions?.seekTo((fraction * seekDurationMs).toLong())
                        seekHoldFraction = fraction
                        seekHoldUntil = SystemClock.uptimeMillis() + SEEK_HOLD_MS
                        invalidate()
                        return true
                    }
                    if (virtualViewId == ID_VOLUME) {
                        applyVolume(fraction)
                        invalidate()
                        return true
                    }
                    return false
                }
            }
            return false
        }
    }

    private fun slotFor(id: Int): MediaSlotInfo? = if (id == ID_SLOT_L) slotLeft else if (id == ID_SLOT_R) slotRight else null

    private fun hitForId(id: Int): Hit = when (id) {
        ID_PLAY -> Hit.PLAY
        ID_PREV -> Hit.PREV
        ID_NEXT -> Hit.NEXT
        ID_BODY -> Hit.BODY
        ID_BTN_A -> Hit.BTN_A
        ID_BTN_B -> Hit.BTN_B
        ID_SLOT_L -> Hit.SLOT_LEFT
        ID_SLOT_R -> Hit.SLOT_RIGHT
        ID_HEADPHONES -> Hit.HEADPHONES
        in ID_QUICK0..ID_QUICK2 -> Hit.QUICK
        else -> if (id >= ID_ROW0) Hit.ROW else Hit.NONE
    }

    private fun cardDescription(): String = when (mode) {
        Mode.MEDIA -> "Now playing. ${primaryDisplay}, ${secondaryDisplay}"
        Mode.CALL -> "${sectionText}. ${primaryDisplay}"
        Mode.EVENT -> "${sectionText}. ${primaryDisplay}. ${secondaryDisplay}"
        Mode.POWER -> "Charging, ${batteryPercent} percent"
        Mode.READY -> "${primaryDisplay}, ${secondaryDisplay}"
    }

    // The provider only exists while the card is open; collapsed, the plain content description is used.
    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider? =
        if (role == PillRole.STAGE && progressValue() >= 0.8f) a11yProvider else super.getAccessibilityNodeProvider()

    private fun announceContentChanged() {
        if (role == PillRole.STAGE) post { sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) }
    }

    // ---------------------------------------------------------------------------------------

    private fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.FILL
    }

    private fun textPaint(color: Int, sizeDp: Float, typeface: Typeface): TextPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            // dp, not sp: the overlay uses a fixed layout, so it must not grow with font scale.
            textSize = dp(sizeDp)
            this.typeface = typeface
            style = Paint.Style.FILL
        }

    private val isClean: Boolean
        get() = style == IslandStyle.CLEAN

    /** Dot look: capitals, as dot-matrix labels always were. Clean look: the text as written. */
    private fun caps(text: String): String = if (isClean) text else text.uppercase()

    private fun restyle(paint: TextPaint, face: Typeface, sizeDp: Float, spacing: Float, tabular: Boolean) {
        paint.typeface = face
        paint.textSize = dp(sizeDp)
        paint.letterSpacing = spacing
        // Equal-width digits, so a ticking timer or a progress time never shivers.
        paint.fontFeatureSettings = if (tabular) "tnum" else null
    }

    /** Switches every style-dependent paint, then rebuilds the text that was measured with the old ones. */
    private fun applyStyle() {
        val clean = isClean
        surfacePaint.color = if (clean) SURFACE_CLEAN else SURFACE_DOT
        restyle(labelPaint, if (clean) mediumFace else monoFace, if (clean) 12f else 8.5f, if (clean) 0f else 0.14f, false)
        labelPaint.color = if (clean) GREY_CLEAN else GREY
        restyle(clearPaint, if (clean) mediumFace else monoBoldFace, if (clean) 13f else 9f, if (clean) 0f else 0.14f, false)
        restyle(monoSmallPaint, if (clean) mediumFace else monoFace, if (clean) 12f else 9.5f, if (clean) 0f else 0.06f, clean)
        monoSmallPaint.color = if (clean) GREY_CLEAN else GREY
        restyle(monoRightPaint, if (clean) mediumFace else monoFace, if (clean) 12f else 9.5f, if (clean) 0f else 0.06f, clean)
        monoRightPaint.color = if (clean) GREY_CLEAN else GREY
        restyle(dateRightPaint, if (clean) mediumFace else monoFace, if (clean) 14f else 10f, if (clean) 0f else 0.1f, clean)
        dateRightPaint.color = if (clean) GREY_LIGHT else WHITE
        restyle(wingTextPaint, if (clean) mediumFace else monoBoldFace, if (clean) 12f else 9.5f, 0f, clean)
        restyle(buttonTextPaint, if (clean) mediumFace else monoBoldFace, if (clean) 15f else 10f, if (clean) 0f else 0.14f, false)
        rebuildContent()
        invalidate()
    }

    /**
     * The colour the accent shows as right now: the cover's colour while music is on the card (if
     * that is switched on and the player supplied art), otherwise the colour the user chose.
     */
    private fun applyAccent() {
        val media = mediaState
        val art = media?.accent ?: 0
        val fromArt = tintFromArtwork && mode == Mode.MEDIA && art != 0 && media?.art != null
        accentNow = if (fromArt) art else accentColor
        accentPaint.color = accentNow
        accentOutlinePaint.color = accentNow
        clearPaint.color = accentNow
    }

    private fun lerp(from: Float, to: Float, t: Float): Float = from + (to - from) * t

    private fun dp(value: Float): Float = value * density

    private fun dp(value: Int): Float = value * density

    companion object {
        private const val ID_PLAY = 1
        private const val ID_PREV = 2
        private const val ID_NEXT = 3
        private const val ID_SEEK = 4
        private const val ID_BODY = 5
        private const val ID_BTN_A = 6
        private const val ID_BTN_B = 7
        private const val ID_SLOT_L = 8
        private const val ID_SLOT_R = 9
        private const val ID_VOLUME = 10
        private const val ID_HEADPHONES = 11
        private const val ID_QUICK0 = 12
        private const val ID_QUICK1 = 13
        private const val ID_QUICK2 = 14
        private const val ID_ROW0 = 20

        const val EXPANDED_WIDTH_FRACTION = 0.9f
        const val MAX_EXPANDED_WIDTH_DP = 520f
        private const val MAX_ROWS = 5
        private const val RING_DOTS = 40
        private const val ROW_STAGGER_MS = 55f

        /** How far the collapsed pill reaches below the status bar, and the extra touch margin. */
        private const val HANDLE_DP = 10f
        private const val TOUCH_SLACK_DP = 12f
        private const val MIN_TOUCH_WIDTH_DP = 64

        /** How far a finger drags to carry the card from closed to open (or back). */
        private const val DRAG_TRAVEL_DP = 60f

        /**
         * How far (0 = closed, 1 = open) a pull must reach, counting where a fling would carry it,
         * before letting go opens the card. Low on purpose: a short, slow pull down opens it.
         * Closing the open card asks a little more, so a stray touch does not fold it away.
         */
        private const val DRAG_COMMIT_OPEN = 0.25f
        private const val DRAG_KEEP_OPEN = 0.6f

        // Opening has a touch of bounce; closing is nearly critically damped.
        private const val OPEN_RESPONSE = 0.50f
        private const val OPEN_DAMPING = 0.76f
        private const val CLOSE_RESPONSE = 0.42f
        private const val CLOSE_DAMPING = 0.92f

        // Nothing's palette: black, white, one signal red and a few greys.
        private const val BLACK = 0xFF000000.toInt()
        private const val WHITE = 0xFFFFFFFF.toInt()
        // Clean look: size of a numeral per unit of dot pitch, and half a numeral's height per unit of size.
        private const val HERO_SIZE_PER_PITCH = 7.6f
        private const val DIGIT_HALF_HEIGHT = 0.356f
        private const val GREY_CLEAN = 0xFF8E8E93.toInt()
        private const val SURFACE_CLEAN = 0xFF1C1C1E.toInt()
        private const val SURFACE_DOT = 0xFF141414.toInt()
        private const val TRACK_CLEAN = 0xFF3A3A3C.toInt()
        private const val GREY = 0xFF8A8A87.toInt()
        private const val GREY_LIGHT = 0xFFB4B4B0.toInt()
        private const val TICK_INTERVAL_MS = 66L
        private const val TICK_EXPANDED_MS = 33L
        private const val TICK_SLOW_MS = 250L
        private const val TICK_CALL_MS = 500L
        private const val SEEK_HOLD_MS = 900L
    }
}
