package app.opentune.studio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.opentune.studio.R
import app.opentune.studio.audio.core.MixInput
import app.opentune.studio.audio.core.Renderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

/** Waveform display from a normalized peak envelope (0..1 buckets). */
@Composable
fun Waveform(
    peaks: FloatArray,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    backgroundColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    contentDescription: String = "Waveform",
) {
    val description = contentDescription
    Canvas(
        modifier = modifier
            .semantics { this.contentDescription = description }
            .clip(RoundedCornerShape(8.dp))
            .background(backgroundColor),
    ) {
        if (peaks.isEmpty()) return@Canvas
        val n = peaks.size
        val midY = size.height / 2f
        val slot = size.width / n
        val barWidth = max(1.5f, slot * 0.55f)
        for (i in 0 until n) {
            val amp = peaks[i].coerceIn(0f, 1f) * (size.height / 2f - 1f)
            if (amp <= 0f) continue
            val x = i * slot + (slot - barWidth) / 2f
            drawRect(
                color = color,
                topLeft = Offset(x, midY - amp),
                size = Size(barWidth, amp * 2f),
            )
        }
        // center line for silence
        drawLine(
            color = color.copy(alpha = 0.25f),
            start = Offset(0f, midY),
            end = Offset(size.width, midY),
            strokeWidth = 1f,
        )
    }
}

/** Loads peaks for [file] off the main thread; re-loads when the file changes. */
@Composable
fun rememberPeaks(file: File, buckets: Int = 120): FloatArray {
    val peaks by produceState(
        initialValue = FloatArray(0),
        key1 = file.absolutePath,
        key2 = file.lastModified(),
    ) {
        value = withContext(Dispatchers.IO) {
            runCatching { Renderer.peaks(file, buckets) }.getOrDefault(FloatArray(0))
        }
    }
    return peaks
}

/** Non-blocking banner when an in-memory mix may exceed half the heap. */
@Composable
fun LargeMixWarning(inputs: List<MixInput>, modifier: Modifier = Modifier) {
    val key = inputs.joinToString("|") { inp ->
        val file = inp.file
        "${file.absolutePath}:${file.length()}:${file.lastModified()}"
    }
    val warn by produceState(false, key) {
        value = withContext(Dispatchers.IO) {
            Renderer.estimatedMixBytes(inputs) > Runtime.getRuntime().maxMemory() / 2
        }
    }
    if (warn) {
        StatusBanner(
            "Large project: mix renders in memory and may be slow",
            modifier = modifier,
        )
    }
}

/** Compact slider with label + current value text. */
@Composable
fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueText: String = "%.1f".format(value),
    enabled: Boolean = true,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(valueText, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
        }
        val announced = valueText
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { stateDescription = announced },
        )
    }
}

/** Simple horizontal level meter, [level] 0..1. */
@Composable
fun LevelMeter(
    level: Float,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    contentDescription: String = stringResource(R.string.cd_level_meter),
) {
    val clamped = level.coerceIn(0f, 1f)
    val description = contentDescription
    Box(
        modifier = modifier
            .semantics {
                this.contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(clamped, 0f..1f)
            }
            .fillMaxWidth()
            .height(10.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(clamped)
                .height(10.dp)
                .background(color),
        )
    }
}

@Composable
fun StatusBanner(
    text: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
) {
    if (text.isEmpty()) return
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        shape = RoundedCornerShape(10.dp),
        color = if (isError) MaterialTheme.colorScheme.error.copy(alpha = 0.16f)
        else MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
fun EmptyState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Text(
            subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

fun formatDurationMs(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0) / 1000).toInt()
    val min = totalSec / 60
    val sec = totalSec % 60
    return "%d:%02d".format(min, sec)
}

fun formatElapsedMs(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0) / 1000).toInt()
    val min = totalSec / 60
    val sec = totalSec % 60
    val tenths = ((ms.coerceAtLeast(0) % 1000) / 100)
    return "%d:%02d.%d".format(min, sec, tenths)
}

