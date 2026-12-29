package app.opentune.studio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.opentune.studio.App
import app.opentune.studio.SessionState
import app.opentune.studio.audio.core.Effect
import app.opentune.studio.audio.core.EffectChain
import app.opentune.studio.audio.tarsos.TarsosEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Mastering: apply a full chain (compressor + limiter + EQ gain) to the
 * selected take, in place. The result is what export/stems consume.
 */
@Composable
fun MasteringScreen() {
    val context = LocalContext.current
    val engine = remember { App.engine(context) }
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var threshold by rememberSaveable { mutableStateOf(-12f) }
    var ratio by rememberSaveable { mutableStateOf(2f) }
    var ceiling by rememberSaveable { mutableStateOf(-1f) }
    var gainDb by rememberSaveable { mutableStateOf(0f) }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Mastering", style = MaterialTheme.typography.headlineMedium)
        Text("Apply a mastering chain to the selected take.", style = MaterialTheme.typography.bodyMedium)
        Text("Compressor threshold: ${"%.0f".format(threshold)} dB", style = MaterialTheme.typography.labelMedium)
        Slider(value = threshold, onValueChange = { threshold = it }, valueRange = -60f..0f)
        Text("Compressor ratio: ${"%.1f".format(ratio)}", style = MaterialTheme.typography.labelMedium)
        Slider(value = ratio, onValueChange = { ratio = it }, valueRange = 1f..10f)
        Text("Limiter ceiling: ${"%.1f".format(ceiling)} dB", style = MaterialTheme.typography.labelMedium)
        Slider(value = ceiling, onValueChange = { ceiling = it }, valueRange = -12f..0f)
        Text("Output gain: ${"%.1f".format(gainDb)} dB", style = MaterialTheme.typography.labelMedium)
        Slider(value = gainDb, onValueChange = { gainDb = it }, valueRange = -12f..12f)
        Button(enabled = !busy, onClick = {
            val sel = SessionState.selected
            if (sel == null) {
                status = "Select a take first (Mixer tab)"
                return@Button
            }
            busy = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val chain = buildChain(0f, 0f, 0f, threshold, ratio, ceiling)
                        val withGain = EffectChain(
                            chain.effects + Effect.Equalizer(
                                listOf(gainDb.toDouble()), listOf(1000.0), listOf(0.707)
                            )
                        )
                        TarsosEngine.applyEffectsTo(sel, withGain)
                        engine.play(sel)
                    }
                    status = "Mastered ${sel.name}"
                } catch (e: Exception) {
                    status = "Mastering failed: ${e.message}"
                } finally {
                    busy = false
                }
            }
        }) { Text(if (busy) "Applying..." else "Apply mastering chain") }
        if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodyMedium)
    }
}
