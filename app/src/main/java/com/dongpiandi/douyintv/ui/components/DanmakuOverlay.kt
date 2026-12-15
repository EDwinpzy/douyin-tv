package com.dongpiandi.douyintv.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import com.dongpiandi.douyintv.model.DanmakuMessage
import kotlinx.coroutines.delay

private const val LANE_COUNT = 5
private const val TRAVEL_DURATION_MS = 12_000L
private const val DEFAULT_REFRESH_INTERVAL_MS = 33L
private const val MAX_TEXT_LENGTH = 42

internal data class ScheduledDanmaku(
    val message: DanmakuMessage,
    val startMs: Long,
    val displayText: String,
)

internal fun scheduleDanmaku(
    messages: List<DanmakuMessage>,
    laneCount: Int = LANE_COUNT,
): List<List<ScheduledDanmaku>> {
    if (laneCount <= 0) return emptyList()
    val lanes = List(laneCount) { mutableListOf<ScheduledDanmaku>() }
    val ordered = messages.asSequence()
        .filter { it.text.isNotBlank() }
        .distinctBy(DanmakuMessage::id)
        .sortedWith(compareBy(DanmakuMessage::offsetMs, DanmakuMessage::id))

    val laneAvailableAtMs = LongArray(laneCount)
    ordered.forEach { message ->
        val startMs = message.offsetMs.coerceAtLeast(0)
        val laneIndex = lanes.indices
            .filter { laneIndex -> laneAvailableAtMs[laneIndex] <= startMs }
            .minByOrNull { laneIndex -> laneAvailableAtMs[laneIndex] }
            ?: return@forEach
        lanes[laneIndex] += ScheduledDanmaku(
            message = message,
            startMs = startMs,
            displayText = message.text.toDisplayText(),
        )
        laneAvailableAtMs[laneIndex] = startMs + TRAVEL_DURATION_MS
    }
    return lanes
}

internal fun activeDanmaku(
    laneMessages: List<ScheduledDanmaku>,
    positionMs: Long,
): List<ScheduledDanmaku> {
    val active = activeDanmakuRange(laneMessages, positionMs)
    return if (active.isEmpty()) emptyList() else laneMessages.subList(active.first, active.last + 1)
}

/**
 * Indices of the messages that are on screen at [positionMs]. A lane is ordered by start time and
 * every message stays visible for the same duration, so the visible messages are a contiguous
 * window that can be found without scanning the whole lane on every frame.
 */
internal fun activeDanmakuRange(
    laneMessages: List<ScheduledDanmaku>,
    positionMs: Long,
): IntRange {
    if (laneMessages.isEmpty()) return IntRange.EMPTY
    val earliestStartMs = positionMs - TRAVEL_DURATION_MS
    var low = 0
    var high = laneMessages.size
    while (low < high) {
        val middle = (low + high) ushr 1
        if (laneMessages[middle].startMs <= earliestStartMs) low = middle + 1 else high = middle
    }
    var end = low
    while (end < laneMessages.size && laneMessages[end].startMs <= positionMs) end++
    return if (low >= end) IntRange.EMPTY else low until end
}

private fun String.toDisplayText(): String {
    val singleLine = replace('\n', ' ')
    return if (singleLine.length > MAX_TEXT_LENGTH) {
        singleLine.take(MAX_TEXT_LENGTH - 1) + "…"
    } else {
        singleLine
    }
}

@Composable
fun DanmakuOverlay(
    messages: List<DanmakuMessage>,
    player: Player,
    modifier: Modifier = Modifier,
    refreshIntervalMs: Long = DEFAULT_REFRESH_INTERVAL_MS,
    animating: Boolean = true,
) {
    var positionMs by remember { mutableLongStateOf(player.currentPosition.coerceAtLeast(0)) }
    val safeRefreshIntervalMs = refreshIntervalMs.coerceAtLeast(16L)

    LaunchedEffect(player, messages.isEmpty(), safeRefreshIntervalMs, animating) {
        if (messages.isEmpty() || !animating) return@LaunchedEffect
        while (true) {
            val nextPosition = player.currentPosition.coerceAtLeast(0)
            if (nextPosition != positionMs) {
                positionMs = nextPosition
            }
            delay(if (player.isPlaying) safeRefreshIntervalMs else 120L)
        }
    }

    val lanes = remember(messages) { scheduleDanmaku(messages) }
    val density = LocalDensity.current
    val textSize = with(density) { 22.sp.toPx() }
    val horizontalPadding = with(density) { 8.dp.toPx() }
    val textPaint = remember(textSize) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            this.textSize = textSize
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
    }
    val textWidthCache = remember(messages, textPaint) { mutableMapOf<String, Float>() }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds(),
    ) {
        if (lanes.isEmpty()) return@Canvas
        val currentPosition = positionMs
        val laneHeight = size.height / lanes.size

        lanes.forEachIndexed { laneIndex, laneMessages ->
            for (index in activeDanmakuRange(laneMessages, currentPosition)) {
                val scheduled = laneMessages[index]
                val elapsed = (currentPosition - scheduled.startMs).coerceAtLeast(0)
                val progress = (elapsed.toFloat() / TRAVEL_DURATION_MS).coerceIn(0f, 1f)
                val text = scheduled.displayText
                val textWidth = textWidthCache.getOrPut(text) {
                    textPaint.measureText(text)
                }
                val travel = size.width + textWidth + horizontalPadding * 2
                val x = size.width + horizontalPadding - progress * travel
                val baseline = laneIndex * laneHeight + laneHeight / 2f -
                    (textPaint.ascent() + textPaint.descent()) / 2f
                drawContext.canvas.nativeCanvas.drawText(
                    text,
                    x,
                    baseline,
                    textPaint,
                )
            }
        }
    }
}
