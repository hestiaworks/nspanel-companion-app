package dev.hacompanion.panel.ui.notify

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.hacompanion.panel.NotificationButton
import dev.hacompanion.panel.PanelNotification
import dev.hacompanion.panel.QuestionPhase
import dev.hacompanion.panel.ui.components.PanelText
import dev.hacompanion.panel.ui.theme.LocalPanelColors
import kotlinx.coroutines.delay

/*
 * The question sheet: an important sheet that also carries a deadline and
 * offers its own buttons. Every measurement is from Panel Backup Power.dc.html,
 * third section, "Confirmation with countdown".
 */

/** The sheet's heights, as drawn; ConfirmationBudgetTest adds them up against the screen. */
object ConfirmationSize {
    const val TITLE_LINES = 2
    const val MESSAGE_LINES = 3

    val rule: Dp = 2.dp
    /** The band along the top edge that empties as time runs out. */
    val band: Dp = 6.dp
    val top: Dp = 18.dp
    /** One row, as tall as the countdown's 34 px figure: pill, time, label, figure. */
    val header: Dp = 34.dp
    val titleGap: Dp = 12.dp
    /** 28 px at a line height of 1.12. */
    val titleLine: Dp = 31.36.dp
    val messageGap: Dp = 8.dp
    /** 17 px at a line height of 1.42. */
    val messageLine: Dp = 24.14.dp
    /** "Couldn’t send — try again", above the buttons. */
    val statusGap: Dp = 10.dp
    val statusLine: Dp = 24.14.dp
    val buttonsGap: Dp = 20.dp
    val stroke: Dp = 1.dp
    val buttons: Dp = 100.dp
}

/** A question's countdown, worked out on the panel from the projected Home Assistant clock. */
object QuestionCountdown {
    /** Minutes and seconds left, "4:05" as drawn; minutes run past 59 rather than gaining an hour. A part second counts whole. */
    fun text(untilMs: Long, nowMs: Long): String {
        val seconds = ((untilMs - nowMs).coerceAtLeast(0L) + 999L) / 1000L
        return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
    }

    /** How much of the band is left: full when it was sent, empty when time is up. */
    fun fraction(sentAtMs: Long, untilMs: Long, nowMs: Long): Float {
        val span = untilMs - sentAtMs
        if (span <= 0L) return 0f
        return ((untilMs - nowMs).toFloat() / span).coerceIn(0f, 1f)
    }

    /** How long until [text] shows another second. */
    fun nextTickMs(untilMs: Long, nowMs: Long): Long {
        val left = untilMs - nowMs
        return if (left <= 0L || left % 1000L == 0L) 1000L else left % 1000L
    }
}

/**
 * The top row while a question waits, and in the few seconds after it is
 * answered or cleared, when the result line stands in for the buttons: by
 * then it no longer asks, so the countdown, its band and its label go.
 */
object QuestionHeader {
    fun pill(phase: QuestionPhase): String = if (phase is QuestionPhase.Closing) "ANSWERED" else "ANSWER NEEDED"

    fun counting(phase: QuestionPhase, untilMs: Long?): Boolean = untilMs != null && phase !is QuestionPhase.Closing
}

/** The given order, with the destructive answer moved to the right, as in every confirm. */
fun slabOrder(buttons: List<NotificationButton>): List<NotificationButton> =
    buttons.filter { it.style != "destructive" } + buttons.filter { it.style == "destructive" }

/**
 * [clock] read again each time the countdown shows another second, until it
 * runs out; [clock] once when there is none.
 */
@Composable
internal fun rememberCountdownNow(untilMs: Long?, clock: () -> Long): Long {
    val read by rememberUpdatedState(clock)
    var now by remember { mutableStateOf(clock()) }
    LaunchedEffect(untilMs) {
        if (untilMs == null) return@LaunchedEffect
        while (true) {
            now = read()
            if (now >= untilMs) break
            delay(QuestionCountdown.nextTickMs(untilMs, now))
        }
    }
    return now
}

/** The sheet's top edge: danger when an answer turns something off, accent otherwise. */
@Composable
private fun edgeColor(item: PanelNotification): Color {
    val colors = LocalPanelColors.current
    return if (item.buttons.any { it.style == "destructive" }) colors.danger else colors.accent
}

/**
 * A question on screen. No LATER: closing it would only let the timer
 * decide. Taps are ignored once the countdown has run out, and the buttons
 * say so.
 */
@Composable
internal fun BoxScope.ConfirmationSheet(
    item: PanelNotification,
    position: Int,
    of: Int,
    time: String,
    phase: QuestionPhase,
    clock: () -> Long,
    actions: NotificationLayerActions,
) {
    val colors = LocalPanelColors.current
    val rise = remember { Animatable(1f) }
    var height by remember { mutableStateOf(480) }
    LaunchedEffect(Unit) { rise.animateTo(0f, tween(220)) }
    val until = item.countdownUntilMs
    val counting = QuestionHeader.counting(phase, until)
    // Answered: the clock stops being read, so the sheet no longer redraws each second.
    val now = rememberCountdownNow(until.takeIf { counting }, clock)
    val timeUp = until != null && now >= until
    val edge = if (phase is QuestionPhase.Closing) colors.line else edgeColor(item)
    Dim()
    Column(
        Modifier.align(Alignment.BottomStart).fillMaxWidth()
            .onSizeChanged { height = it.height }
            .graphicsLayer { translationY = rise.value * height }
            .background(colors.canvas),
    ) {
        Box(Modifier.fillMaxWidth().height(ConfirmationSize.rule).background(edge))
        if (until != null) {
            // Kept as empty space once answered, so nothing below it moves.
            Box(Modifier.fillMaxWidth().height(ConfirmationSize.band).background(if (counting) colors.line else colors.canvas)) {
                if (counting) {
                    Box(
                        Modifier.fillMaxWidth(QuestionCountdown.fraction(item.at, until, now)).fillMaxHeight()
                            .background(edge),
                    )
                }
            }
        }
        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = ConfirmationSize.top)) {
            Row(
                Modifier.fillMaxWidth().then(if (until != null) Modifier.height(ConfirmationSize.header) else Modifier),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (phase is QuestionPhase.Closing) {
                    Pill(QuestionHeader.pill(phase), 12, 0.14f, colors.line, colors.ink, horizontal = 9, vertical = 5)
                } else {
                    Pill(QuestionHeader.pill(phase), 12, 0.14f, colors.ink, colors.onAccent, horizontal = 9, vertical = 5)
                }
                PanelText(
                    if (of > 1) "$time · $position OF $of" else time,
                    13.sp, semibold = true, muted = true, letterSpacing = 0.12.em, maxLines = 1,
                )
                // The label takes what is left and gives way first; without one, nothing is kept for it.
                val label = item.countdownLabel?.takeIf { counting && !timeUp && it.isNotBlank() }
                if (label != null) {
                    PanelText(
                        label.uppercase(), 13.sp, Modifier.weight(1f), semibold = true, muted = true,
                        letterSpacing = 0.12.em, maxLines = 1, align = TextAlign.End,
                    )
                } else {
                    Box(Modifier.weight(1f))
                }
                if (counting && timeUp) {
                    // Its own line height, free of the row: the digits have nothing below the
                    // baseline and fit a 34 px line exactly, but the tail of the "p" does not.
                    PanelText("Time’s up", 34.sp, Modifier.wrapContentHeight(unbounded = true), bold = true, maxLines = 1)
                } else if (counting) {
                    PanelText(QuestionCountdown.text(until!!, now), 34.sp, bold = true, maxLines = 1, lineHeight = 34.sp)
                }
            }
            PanelText(
                item.title.ifBlank { "Notification" }, 28.sp, Modifier.padding(top = ConfirmationSize.titleGap),
                bold = true, maxLines = ConfirmationSize.TITLE_LINES, lineHeight = ConfirmationSize.titleLine.value.sp,
            )
            if (item.message.isNotBlank()) {
                PanelText(
                    item.message, 17.sp, Modifier.padding(top = ConfirmationSize.messageGap), muted = true,
                    maxLines = ConfirmationSize.MESSAGE_LINES, lineHeight = ConfirmationSize.messageLine.value.sp,
                )
            }
            if (phase == QuestionPhase.Failed && !timeUp) FailedLine()
        }
        Box(Modifier.padding(top = ConfirmationSize.buttonsGap).fillMaxWidth().height(ConfirmationSize.stroke).background(colors.line))
        QuestionButtons(item.buttons, phase, enabled = !timeUp) { actions.answerAction(item.id, it) }
    }
}

@Composable
internal fun FailedLine() {
    PanelText(
        "Couldn’t send — try again", 17.sp, Modifier.padding(top = ConfirmationSize.statusGap),
        semibold = true, color = LocalPanelColors.current.danger, maxLines = 1,
        lineHeight = ConfirmationSize.statusLine.value.sp,
    )
}

/**
 * A question's buttons, in slab order, 100 px tall: on the sheet and on its
 * own screen in the list. While one is sending, every button is off and the
 * tapped one spins; once it is closing, the result line stands in their place.
 */
@Composable
internal fun QuestionButtons(
    buttons: List<NotificationButton>,
    phase: QuestionPhase,
    enabled: Boolean,
    onAnswer: (action: String) -> Unit,
) {
    val colors = LocalPanelColors.current
    // The countdown recomposes the sheet every second with a new [onAnswer];
    // keying the tap on it would restart the gesture and drop a press that
    // spans the tick.
    val answer by rememberUpdatedState(onAnswer)
    if (phase is QuestionPhase.Closing) {
        Box(
            Modifier.fillMaxWidth().height(ConfirmationSize.buttons).background(colors.card).padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center,
        ) { PanelText(phase.line, 21.sp, semibold = true, maxLines = 2, align = TextAlign.Center) }
        return
    }
    val sending = (phase as? QuestionPhase.Sending)?.action
    val live = enabled && sending == null
    val drawn = slabOrder(buttons).map { button ->
        val coloured = live || button.action == sending
        val (fill, ink) = when {
            !coloured -> colors.card to colors.disabled
            // Destructive is the only coloured one, as in every confirm; primary is drawn as normal.
            button.style == "destructive" -> colors.danger to colors.onAccent
            else -> colors.card to colors.ink
        }
        Triple(button, fill, ink)
    }
    Row(Modifier.fillMaxWidth().height(ConfirmationSize.buttons)) {
        drawn.forEachIndexed { index, (button, fill, ink) ->
            // Two plain buttons side by side need the hairline the footer uses.
            if (index > 0 && fill == colors.card && drawn[index - 1].second == colors.card) {
                Box(Modifier.width(1.dp).fillMaxHeight().background(colors.line))
            }
            Box(
                Modifier.weight(1f).fillMaxHeight().background(fill)
                    .then(
                        if (live) Modifier.pointerInput(button.action) { detectTapGestures { answer(button.action) } }
                        else Modifier,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (button.action == sending) {
                    Spinner(ink, 24.dp)
                } else {
                    PanelText(
                        button.title, 21.sp, Modifier.padding(horizontal = 8.dp),
                        bold = button.style == "destructive", semibold = button.style != "destructive",
                        color = ink, maxLines = 1, align = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** Three quarters of a ring, turning: the answer is on its way. */
@Composable
private fun Spinner(color: Color, size: Dp) {
    val turn by rememberInfiniteTransition().animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
    )
    Canvas(Modifier.size(size)) {
        val width = 3.dp.toPx()
        rotate(turn) {
            drawArc(
                color, startAngle = 0f, sweepAngle = 270f, useCenter = false,
                topLeft = Offset(width / 2, width / 2),
                size = Size(this.size.width - width, this.size.height - width),
                style = Stroke(width, cap = StrokeCap.Round),
            )
        }
    }
}
