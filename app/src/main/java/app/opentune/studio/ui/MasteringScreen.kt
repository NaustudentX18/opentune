package app.opentune.studio.ui

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.opentune.studio.App
import app.opentune.studio.audio.core.MixInput
import app.opentune.studio.audio.core.Renderer
import app.opentune.studio.project.MasterPresets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Master bus: presets and sliders persist on the session and are applied
 * only at mix render / export. Preview renders a temporary WAV and plays it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MasteringScreen() {
    val context = LocalContext.current
    val engine = App.engine(context)
    val session = App.session(context)
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    var busy by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose { engine.stopPlayback() }
    }

    val m = session.master

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "Mastering",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                onClick = { session.undo() },
                enabled = session.canUndo,
            ) { Text("Undo") }
            OutlinedButton(
                onClick = { session.redo() },
                enabled = session.canRedo,
            ) { Text("Redo") }
        }
        Text(
            "Master bus — applied to the mix at render/export (non-destructive).",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Presets", style = MaterialTheme.typography.titleMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MasterPresets.all().forEach { preset ->
                        FilterChip(
                            selected = m == preset.settings,
                            onClick = { session.updateMaster(preset.settings) },
                            label = { Text(preset.name) },
                        )
                    }
                }
            }
        }

        if (!m.enabled) {
            StatusBanner("Master bypassed — mix exports unprocessed.")
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                LabeledSlider(
                    label = "Comp threshold",
                    value = m.compThresholdDb.toFloat(),
                    range = -60f..0f,
                    enabled = m.enabled,
                    valueText = "%.1f dB".format(m.compThresholdDb),
                    onValueChange = { session.updateMaster(m.copy(compThresholdDb = it.toDouble()), coalesceKey = "master-compThreshold") },
                )
                LabeledSlider(
                    label = "Comp ratio",
                    value = m.compRatio.toFloat(),
                    range = 1f..10f,
                    enabled = m.enabled,
                    valueText = "%.1f:1".format(m.compRatio),
                    onValueChange = { session.updateMaster(m.copy(compRatio = it.toDouble()), coalesceKey = "master-compRatio") },
                )
                LabeledSlider(
                    label = "Limiter ceiling",
                    value = m.limiterCeilingDb.toFloat(),
                    range = -12f..0f,
                    enabled = m.enabled,
                    valueText = "%.1f dB".format(m.limiterCeilingDb),
                    onValueChange = { session.updateMaster(m.copy(limiterCeilingDb = it.toDouble()), coalesceKey = "master-limiter") },
                )
                LabeledSlider(
                    label = "EQ bass",
                    value = m.eqBassDb.toFloat(),
                    range = -12f..12f,
                    enabled = m.enabled,
                    valueText = "%+.1f dB".format(m.eqBassDb),
                    onValueChange = { session.updateMaster(m.copy(eqBassDb = it.toDouble()), coalesceKey = "master-eqBass") },
                )
                LabeledSlider(
                    label = "EQ mid",
                    value = m.eqMidDb.toFloat(),
                    range = -12f..12f,
                    enabled = m.enabled,
                    valueText = "%+.1f dB".format(m.eqMidDb),
                    onValueChange = { session.updateMaster(m.copy(eqMidDb = it.toDouble()), coalesceKey = "master-eqMid") },
                )
                LabeledSlider(
                    label = "EQ treble",
                    value = m.eqTrebleDb.toFloat(),
                    range = -12f..12f,
                    enabled = m.enabled,
                    valueText = "%+.1f dB".format(m.eqTrebleDb),
                    onValueChange = { session.updateMaster(m.copy(eqTrebleDb = it.toDouble()), coalesceKey = "master-eqTreble") },
                )
                LabeledSlider(
                    label = "Output gain",
                    value = m.outputGainDb.toFloat(),
                    range = -12f..12f,
                    enabled = m.enabled,
                    valueText = "%+.1f dB".format(m.outputGainDb),
                    onValueChange = { session.updateMaster(m.copy(outputGainDb = it.toDouble()), coalesceKey = "master-outputGain") },
                )
            }
        }

        Button(
            onClick = {
                scope.launch {
                    busy = true
                    statusError = false
                    statusText = null
                    try {
                        val inputs = session.tracks.map {
                            MixInput(File(it.sourceFile), it.gainDb, it.pan, it.muted, it.solo, it.chain)
                        }.let { all ->
                            val existing = all.filter { it.file.isFile }
                            existing.ifEmpty { all }
                        }
                        val chain = session.master.toChain()
                        val out = File(context.filesDir, "renders/master-preview.wav")
                        withContext(Dispatchers.IO) {
                            out.parentFile?.mkdirs()
                            Renderer.renderMix(inputs, chain, out)
                        }
                        engine.play(out) {
                            mainHandler.post {
                                statusText = "Preview finished"
                                statusError = false
                            }
                        }
                        statusText = "Previewing mastered mix"
                        statusError = false
                    } catch (e: Exception) {
                        statusText = e.message ?: "Preview failed"
                        statusError = true
                    } finally {
                        busy = false
                    }
                }
            },
            enabled = session.tracks.isNotEmpty() && !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Preview mastered mix")
        }
        OutlinedButton(
            onClick = { engine.stopPlayback() },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Stop preview")
        }

        if (busy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        statusText?.let { StatusBanner(it, isError = statusError) }
    }
}
