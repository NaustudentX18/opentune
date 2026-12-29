package app.opentune.studio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import app.opentune.studio.export.M4aExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Mixer: list of takes, per-track effect-chain editor, mix render, and
 * stem export (B1). The mix is the "current session output" other screens consume.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MixerScreen() {
    val context = LocalContext.current
    val engine = remember { App.engine(context) }
    val scope = rememberCoroutineScope()
    var takes by remember { mutableStateOf(SessionState.takes.toList()) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var renamingFile by remember { mutableStateOf<File?>(null) }
    LaunchedEffect(Unit) { takes = SessionState.takes.toList() }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Mixer", style = MaterialTheme.typography.headlineMedium)

        if (takes.isEmpty()) {
            Text("No takes yet. Record one in the Recorder tab.")
        } else {
            takes.forEach { f ->
                val isSelected = SessionState.selected == f
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (isSelected)
                            MaterialTheme.colorScheme.secondaryContainer
                        else MaterialTheme.colorScheme.surface
                    )
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(f.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(onClick = { engine.play(f) }) { Text("Play") }
                            OutlinedButton(onClick = {
                                SessionState.selected = f
                                SessionState.persistSelection(context)
                                status = "Selected: ${f.name}"
                            }) { Text(if (isSelected) "Selected" else "Select") }
                            OutlinedButton(onClick = {
                                // Delete this take: remove from state and from disk.
                                try {
                                    if (f.exists()) f.delete()
                                    SessionState.takes.remove(f)
                                    if (SessionState.selected == f) {
                                        SessionState.selected = SessionState.takes.firstOrNull()
                                        SessionState.persistSelection(context)
                                    }
                                    takes = SessionState.takes.toList()
                                    status = "Deleted: ${f.name}"
                                } catch (e: Exception) {
                                    status = "Delete failed: ${e.message}"
                                }
                            }) { Text("Delete") }
                            OutlinedButton(onClick = { renamingFile = f }) { Text("Rename") }
                        }
                        EffectChainEditor(file = f, onChanged = { status = "Chain edited for ${f.name}" })
                    }
                }
            }
        }

        Button(enabled = !busy, onClick = {
            busy = true
            status = "Mixing..."
            scope.launch {
                try {
                    val out = withContext(Dispatchers.IO) {
                        val mixDir = File(context.filesDir, "mixes")
                        val file = File(mixDir, "mix-${System.currentTimeMillis()}.wav")
                        engine.mix(SessionState.takes.toList(), file)
                        file
                    }
                    SessionState.takes.add(out)
                    takes = SessionState.takes.toList()
                    SessionState.selected = out
                    status = "Mixed: ${out.name}"
                } catch (e: Exception) {
                    status = "Mix failed: ${e.message}"
                } finally {
                    busy = false
                }
            }
        }) { Text("Mix all tracks") }

        Button(enabled = !busy && takes.size > 1, onClick = {
            busy = true
            status = "Exporting stems..."
            scope.launch {
                try {
                    val stems = withContext(Dispatchers.IO) {
                        exportStems(context, SessionState.takes.toList())
                    }
                    SessionState.takes.addAll(stems)
                    takes = SessionState.takes.toList()
                    status = "Exported ${stems.size} stems"
                } catch (e: Exception) {
                    status = "Stem export failed: ${e.message}"
                } finally {
                    busy = false
                }
            }
        }) { Text("Export stems") }

        if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodyMedium)
    }

    renamingFile?.let { f ->
        var newName by remember(f) { mutableStateOf(f.nameWithoutExtension) }
        AlertDialog(
            onDismissRequest = { renamingFile = null },
            title = { Text("Rename take") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("Name") }
                )
            },
            confirmButton = {
                Button(onClick = {
                    val trimmed = newName.trim()
                    when {
                        trimmed.isEmpty() -> {
                            status = "Name cannot be empty"
                        }
                        trimmed == f.nameWithoutExtension -> {
                            status = "Name unchanged"
                            renamingFile = null
                        }
                        else -> {
                            val newFile = File(f.parentFile, "$trimmed.wav")
                            val ok = f.renameTo(newFile)
                            android.widget.Toast.makeText(
                                context,
                                if (ok) "Renamed to ${newFile.name}"
                                else "Rename failed: ${f.absolutePath}",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                            android.util.Log.d("OpenTune", "rename $f -> $newFile ok=$ok")
                            if (ok) {
                                val idx = SessionState.takes.indexOf(f)
                                if (idx >= 0) SessionState.takes[idx] = newFile
                                if (SessionState.selected == f) {
                                    SessionState.selected = newFile
                                    SessionState.persistSelection(context)
                                }
                                takes = SessionState.takes.toList()
                                status = "Renamed to ${newFile.name}"
                            } else {
                                status = "Rename failed: ${f.absolutePath}"
                            }
                            renamingFile = null
                        }
                    }
                }) { Text("Rename") }
            },
            dismissButton = {
                OutlinedButton(onClick = { renamingFile = null }) { Text("Cancel") }
            }
        )
    }
}

/**
 * Per-track effect chain editor. Sliders set the chain; "Apply to track"
 * processes the track in place (processed WAV written back) so playback
 * and export hear the effect.
 */
@Composable
private fun EffectChainEditor(file: File, onChanged: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var pitch by rememberSaveable { mutableStateOf(0f) }
    var reverbWet by rememberSaveable { mutableStateOf(0f) }
    var reverbDecay by rememberSaveable { mutableStateOf(0.5f) }
    var compThreshold by rememberSaveable { mutableStateOf(-12f) }
    var compRatio by rememberSaveable { mutableStateOf(1f) }
    var limiterCeiling by rememberSaveable { mutableStateOf(0f) }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Pitch: ${"%.1f".format(pitch)} st", style = MaterialTheme.typography.labelMedium)
        Slider(value = pitch, onValueChange = { pitch = it }, valueRange = -12f..12f)
        Text("Reverb wet: ${"%.2f".format(reverbWet)}", style = MaterialTheme.typography.labelMedium)
        Slider(value = reverbWet, onValueChange = { reverbWet = it }, valueRange = 0f..1f)
        Text("Reverb decay: ${"%.2f".format(reverbDecay)} s", style = MaterialTheme.typography.labelMedium)
        Slider(value = reverbDecay, onValueChange = { reverbDecay = it }, valueRange = 0.1f..3f)
        Text("Compressor threshold: ${"%.0f".format(compThreshold)} dB", style = MaterialTheme.typography.labelMedium)
        Slider(value = compThreshold, onValueChange = { compThreshold = it }, valueRange = -60f..0f)
        Text("Compressor ratio: ${"%.1f".format(compRatio)}", style = MaterialTheme.typography.labelMedium)
        Slider(value = compRatio, onValueChange = { compRatio = it }, valueRange = 1f..10f)
        Text("Limiter ceiling: ${"%.1f".format(limiterCeiling)} dB", style = MaterialTheme.typography.labelMedium)
        Slider(value = limiterCeiling, onValueChange = { limiterCeiling = it }, valueRange = -12f..0f)
        Button(enabled = !busy, onClick = {
            busy = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val chain = buildChain(pitch, reverbWet, reverbDecay, compThreshold, compRatio, limiterCeiling)
                        TarsosEngine.applyEffectsTo(file, chain)
                    }
                    onChanged()
                } catch (_: Exception) {
                } finally {
                    busy = false
                }
            }
        }) { Text(if (busy) "Applying..." else "Apply to track") }
    }
}

/** Build the chain from the editor state. Pure — testable. */
internal fun buildChain(
    pitch: Float, reverbWet: Float, reverbDecay: Float,
    compThreshold: Float, compRatio: Float, limiterCeiling: Float
): EffectChain {
    val effects = mutableListOf<Effect>()
    if (pitch != 0f) effects.add(Effect.PitchShift(pitch.toDouble()))
    if (reverbWet > 0f) effects.add(Effect.Reverb(reverbWet, reverbDecay))
    if (compRatio > 1f) effects.add(Effect.Compressor(compThreshold.toDouble(), compRatio.toDouble(), 10.0, 100.0))
    if (limiterCeiling < 0f) effects.add(Effect.Limiter(limiterCeiling.toDouble()))
    return EffectChain(effects)
}

/**
 * B1: stem export. Each track is copied to its own stem file and encoded
 * to a stem M4A alongside. Returns the stem WAV files (playable standalone).
 */
internal fun exportStems(context: android.content.Context, tracks: List<File>): List<File> {
    val stemDir = File(context.filesDir, "stems")
    stemDir.mkdirs()
    return tracks.mapIndexed { i, f ->
        val stem = File(stemDir, "stem-$i-${f.nameWithoutExtension}.wav")
        f.copyTo(stem, overwrite = true)
        val m4a = File(stemDir, "stem-$i-${f.nameWithoutExtension}.m4a")
        M4aExporter().export(stem, m4a)
        stem
    }
}
