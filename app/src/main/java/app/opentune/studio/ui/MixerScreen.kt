package app.opentune.studio.ui

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.opentune.studio.App
import app.opentune.studio.R
import app.opentune.studio.audio.core.ChainParams
import app.opentune.studio.audio.core.EffectPresets
import app.opentune.studio.audio.core.Renderer
import app.opentune.studio.audio.core.toParams
import app.opentune.studio.project.ProjectTrack
import app.opentune.studio.project.toMixInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Mixer: per-track gain/pan/mute/solo, non-destructive effects chains,
 * full mixdown render (with share), and take management. Reads the shared
 * [app.opentune.studio.App.session] directly so state is always live.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MixerScreen() {
    val context = LocalContext.current
    val engine = App.engine(context)
    val session = App.session(context)
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    var busy by remember { mutableStateOf(false) }
    var renderProgress by remember { mutableStateOf(0f) }
    val cancelRequested = remember { AtomicBoolean(false) }
    val renderGeneration = remember { AtomicInteger(0) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var playingId by remember { mutableStateOf<String?>(null) }
    var lastMix by remember { mutableStateOf<File?>(null) }
    var renameTrackId by remember { mutableStateOf<String?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var deleteTrackId by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose { engine.stopPlayback() }
    }

    fun togglePlayback(track: ProjectTrack) {
        if (playingId == track.id) {
            engine.stopPlayback()
            playingId = null
            return
        }
        playingId = track.id
        val hasEdits = track.trimStartMs != 0L || track.trimEndMs != 0L ||
            track.fadeInMs != 0 || track.fadeOutMs != 0 || track.normalize
        if (track.chain.isEmpty && !hasEdits) {
            engine.play(File(track.sourceFile), onComplete = {
                mainHandler.post { if (playingId == track.id) playingId = null }
            })
            return
        }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val out = File(context.filesDir, "preview/preview-${track.id}.wav")
                    out.parentFile?.mkdirs()
                    Renderer.renderTrack(
                        File(track.sourceFile),
                        out,
                        track.chain,
                        trimStartMs = track.trimStartMs,
                        trimEndMs = track.trimEndMs,
                        fadeInMs = track.fadeInMs,
                        fadeOutMs = track.fadeOutMs,
                        normalize = track.normalize,
                    )
                    out
                }
            }
            result.onSuccess { preview ->
                engine.play(preview, onComplete = {
                    mainHandler.post { if (playingId == track.id) playingId = null }
                })
            }.onFailure { t ->
                if (playingId == track.id) playingId = null
                statusError = true
                statusText = "Preview failed: ${t.message ?: "unknown error"}"
            }
        }
    }

    fun updateChain(track: ProjectTrack, coalesceKey: String, update: (ChainParams) -> ChainParams) {
        session.updateTrack(track.id, coalesceKey) { it.copy(chain = update(it.chain.toParams()).toChain()) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "Mixer",
                style = MaterialTheme.typography.headlineMedium,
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
            "${session.tracks.size} takes",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (session.tracks.isEmpty()) {
            EmptyState(
                title = "Nothing to mix yet",
                subtitle = "Record or import a take in the Recorder tab first.",
            )
        } else {
            session.tracks.forEach { track ->
                val file = File(track.sourceFile)
                val selected = session.selectedId == track.id
                val isPlaying = playingId == track.id

                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (selected) {
                            MaterialTheme.colorScheme.surfaceVariant
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                    ),
                    border = if (selected) {
                        BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                    } else {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    },
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                track.name,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Waveform(
                                peaks = rememberPeaks(file),
                                modifier = Modifier.width(120.dp).height(36.dp),
                                contentDescription = stringResource(R.string.cd_waveform),
                            )
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = { togglePlayback(track) },
                                enabled = !busy,
                            ) {
                                Text(if (isPlaying) "Stop" else "Play FX")
                            }
                            OutlinedButton(onClick = { session.select(track.id) }) {
                                Text(if (selected) "Selected" else "Select")
                            }
                            OutlinedButton(
                                onClick = {
                                    renameTrackId = track.id
                                    renameValue = track.name
                                }
                            ) {
                                Text("Rename")
                            }
                            OutlinedButton(onClick = { deleteTrackId = track.id }) {
                                Text("Delete")
                            }
                        }

                        LabeledSlider(
                            label = "Volume",
                            value = track.gainDb.toFloat(),
                            range = -24f..12f,
                            onValueChange = { db ->
                                session.updateTrack(track.id, "gain-${track.id}") { it.copy(gainDb = db.toDouble()) }
                            },
                            valueText = "%.1f dB".format(track.gainDb),
                        )
                        LabeledSlider(
                            label = "Pan",
                            value = track.pan.toFloat(),
                            range = -1f..1f,
                            onValueChange = { pan ->
                                session.updateTrack(track.id, "pan-${track.id}") { it.copy(pan = pan.toDouble()) }
                            },
                            valueText = when {
                                track.pan < -0.05 -> "%.0f%% L".format(-track.pan * 100)
                                track.pan > 0.05 -> "%.0f%% R".format(track.pan * 100)
                                else -> "Center"
                            },
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = track.muted,
                                onClick = {
                                    session.updateTrack(track.id, "muted-${track.id}") { it.copy(muted = !it.muted) }
                                },
                                label = { Text("Mute") },
                            )
                            FilterChip(
                                selected = track.solo,
                                onClick = {
                                    session.updateTrack(track.id, "solo-${track.id}") { it.copy(solo = !it.solo) }
                                },
                                label = { Text("Solo") },
                            )
                        }

                        var effectsExpanded by rememberSaveable(track.id) { mutableStateOf(false) }
                        OutlinedButton(onClick = { effectsExpanded = !effectsExpanded }) {
                            Text(if (effectsExpanded) "Hide effects" else "Effects")
                        }
                        if (effectsExpanded) {
                            val params = track.chain.toParams()
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                EffectPresets.all().forEach { preset ->
                                    FilterChip(
                                        selected = params == preset.params,
                                        onClick = {
                                            session.updateTrack(track.id, "preset-${track.id}") {
                                                it.copy(chain = preset.params.toChain())
                                            }
                                        },
                                        label = { Text(preset.name) },
                                    )
                                }
                            }
                            LabeledSlider(
                                label = "Pitch",
                                value = params.pitchSemitones.toFloat(),
                                range = -12f..12f,
                                onValueChange = { v ->
                                    updateChain(track, "pitch-${track.id}") { it.copy(pitchSemitones = v.toDouble()) }
                                },
                                valueText = "%.1f st".format(params.pitchSemitones),
                            )
                            LabeledSlider(
                                label = "Reverb wet",
                                value = params.reverbWet,
                                range = 0f..1f,
                                onValueChange = { v ->
                                    updateChain(track, "reverbWet-${track.id}") { it.copy(reverbWet = v) }
                                },
                                valueText = "%.2f".format(params.reverbWet),
                            )
                            LabeledSlider(
                                label = "Reverb decay",
                                value = params.reverbDecay,
                                range = 0.1f..3f,
                                onValueChange = { v ->
                                    updateChain(track, "reverbDecay-${track.id}") { it.copy(reverbDecay = v) }
                                },
                                valueText = "%.2f s".format(params.reverbDecay),
                            )
                            LabeledSlider(
                                label = "Comp threshold",
                                value = params.compThresholdDb.toFloat(),
                                range = -60f..0f,
                                onValueChange = { v ->
                                    updateChain(track, "compThreshold-${track.id}") { it.copy(compThresholdDb = v.toDouble()) }
                                },
                                valueText = "%.0f dB".format(params.compThresholdDb),
                            )
                            LabeledSlider(
                                label = "Comp ratio",
                                value = params.compRatio.toFloat(),
                                range = 1f..10f,
                                onValueChange = { v ->
                                    updateChain(track, "compRatio-${track.id}") { it.copy(compRatio = v.toDouble()) }
                                },
                                valueText = "%.1f".format(params.compRatio),
                            )
                            LabeledSlider(
                                label = "Limiter ceiling",
                                value = params.limiterCeilingDb.toFloat(),
                                range = -12f..0f,
                                onValueChange = { v ->
                                    updateChain(track, "limiter-${track.id}") { it.copy(limiterCeilingDb = v.toDouble()) }
                                },
                                valueText = "%.1f dB".format(params.limiterCeilingDb),
                            )
                            LabeledSlider(
                                label = "EQ bass",
                                value = params.eqBassDb.toFloat(),
                                range = -12f..12f,
                                onValueChange = { v ->
                                    updateChain(track, "eqBass-${track.id}") { it.copy(eqBassDb = v.toDouble()) }
                                },
                                valueText = "%.1f dB".format(params.eqBassDb),
                            )
                            LabeledSlider(
                                label = "EQ mid",
                                value = params.eqMidDb.toFloat(),
                                range = -12f..12f,
                                onValueChange = { v ->
                                    updateChain(track, "eqMid-${track.id}") { it.copy(eqMidDb = v.toDouble()) }
                                },
                                valueText = "%.1f dB".format(params.eqMidDb),
                            )
                            LabeledSlider(
                                label = "EQ treble",
                                value = params.eqTrebleDb.toFloat(),
                                range = -12f..12f,
                                onValueChange = { v ->
                                    updateChain(track, "eqTreble-${track.id}") { it.copy(eqTrebleDb = v.toDouble()) }
                                },
                                valueText = "%.1f dB".format(params.eqTrebleDb),
                            )
                        }

                        var editExpanded by rememberSaveable(track.id) { mutableStateOf(false) }
                        OutlinedButton(onClick = { editExpanded = !editExpanded }) {
                            Text(if (editExpanded) "Hide edit" else "Edit")
                        }
                        if (editExpanded) {
                            val source = File(track.sourceFile)
                            val durationMs by produceState(0L, track.sourceFile) {
                                value = withContext(Dispatchers.IO) { Renderer.durationMs(source) }
                            }
                            val durationSec = durationMs / 1000f
                            val trimMax = if (durationSec > 0f) durationSec else 1f
                            LabeledSlider(
                                label = "Trim start",
                                value = (track.trimStartMs / 1000f).coerceIn(0f, trimMax),
                                range = 0f..trimMax,
                                enabled = durationSec > 0f,
                                onValueChange = { v ->
                                    session.updateTrack(track.id, "trimStart-${track.id}") {
                                        it.copy(trimStartMs = (v * 1000f).toLong())
                                    }
                                },
                                valueText = "%.2f s".format(track.trimStartMs / 1000.0),
                            )
                            LabeledSlider(
                                label = "Trim end",
                                value = if (track.trimEndMs <= 0L) 0f
                                else (track.trimEndMs / 1000f).coerceIn(0f, trimMax),
                                range = 0f..trimMax,
                                enabled = durationSec > 0f,
                                onValueChange = { v ->
                                    session.updateTrack(track.id, "trimEnd-${track.id}") {
                                        it.copy(trimEndMs = (v * 1000f).toLong())
                                    }
                                },
                                valueText = if (track.trimEndMs <= 0L) "End"
                                else "%.2f s".format(track.trimEndMs / 1000.0),
                            )
                            LabeledSlider(
                                label = "Fade in",
                                value = track.fadeInMs.toFloat().coerceIn(0f, 3000f),
                                range = 0f..3000f,
                                onValueChange = { v ->
                                    session.updateTrack(track.id, "fadeIn-${track.id}") { it.copy(fadeInMs = v.toInt()) }
                                },
                                valueText = "%d ms".format(track.fadeInMs),
                            )
                            LabeledSlider(
                                label = "Fade out",
                                value = track.fadeOutMs.toFloat().coerceIn(0f, 3000f),
                                range = 0f..3000f,
                                onValueChange = { v ->
                                    session.updateTrack(track.id, "fadeOut-${track.id}") { it.copy(fadeOutMs = v.toInt()) }
                                },
                                valueText = "%d ms".format(track.fadeOutMs),
                            )
                            FilterChip(
                                selected = track.normalize,
                                onClick = {
                                    session.updateTrack(track.id, "normalize-${track.id}") { it.copy(normalize = !it.normalize) }
                                },
                                label = { Text("Normalize") },
                            )
                        }
                    }
                }
            }
        }

        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Mixdown", style = MaterialTheme.typography.titleMedium)
                LargeMixWarning(session.tracks.map { it.toMixInput() })
                Button(
                    onClick = {
                        if (session.tracks.isEmpty()) return@Button
                        scope.launch {
                            cancelRequested.set(false)
                            val gen = renderGeneration.incrementAndGet()
                            renderProgress = 0f
                            busy = true
                            statusError = false
                            statusText = "Rendering mix…"
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    val inputs = session.tracks.map { it.toMixInput() }
                                    val out = File(
                                        context.filesDir,
                                        "renders/mix-${System.currentTimeMillis()}.wav",
                                    )
                                    out.parentFile?.mkdirs()
                                    Renderer.renderMix(
                                        inputs,
                                        session.master.toChain(),
                                        out,
                                        onProgress = { p ->
                                            mainHandler.post { if (renderGeneration.get() == gen) renderProgress = p }
                                        },
                                        cancel = { cancelRequested.get() },
                                    )
                                    out
                                }
                            }
                            result.onSuccess { out ->
                                lastMix = out
                                engine.play(out)
                                statusError = false
                                statusText = "Mix rendered: ${out.name}"
                            }.onFailure { t ->
                                if (t is Renderer.CancelledException) {
                                    statusError = false
                                    statusText = "Render cancelled"
                                } else {
                                    statusError = true
                                    statusText = "Render failed: ${t.message ?: "unknown error"}"
                                }
                            }
                            renderGeneration.incrementAndGet()
                            renderProgress = 0f
                            cancelRequested.set(false)
                            busy = false
                        }
                    },
                    enabled = session.tracks.isNotEmpty() && !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (busy) "Rendering…" else "Render mix")
                }
                if (busy) {
                    Text("${(renderProgress * 100f).toInt()}%")
                    LinearProgressIndicator(progress = { renderProgress }, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(onClick = { cancelRequested.set(true) }) {
                        Text("Cancel")
                    }
                }
                val status = statusText
                if (status != null) {
                    StatusBanner(status, isError = statusError)
                }
                val mix = lastMix
                if (mix != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            mix.name,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = {
                                runCatching { ShareUtils.shareFile(context, mix, "audio/wav") }
                                    .onFailure {
                                        statusError = true
                                        statusText = "Share failed: ${it.message ?: "unknown error"}"
                                    }
                            }
                        ) {
                            Text("Share WAV")
                        }
                    }
                }
            }
        }
    }

    val renameId = renameTrackId
    if (renameId != null) {
        AlertDialog(
            onDismissRequest = { renameTrackId = null },
            title = { Text("Rename take") },
            text = {
                OutlinedTextField(
                    value = renameValue,
                    onValueChange = { renameValue = it },
                    singleLine = true,
                    label = { Text("Name") },
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val newName = renameValue.trim()
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                session.renameTrack(renameId, newName)
                            }
                            renameTrackId = null
                            statusError = !ok
                            statusText = if (ok) {
                                "Renamed to $newName"
                            } else {
                                "Rename failed: name empty or already used"
                            }
                        }
                    }
                ) {
                    Text("Rename")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { renameTrackId = null }) { Text("Cancel") }
            },
        )
    }

    val deleteId = deleteTrackId
    if (deleteId != null) {
        val trackName = session.tracks.firstOrNull { it.id == deleteId }?.name ?: "this take"
        AlertDialog(
            onDismissRequest = { deleteTrackId = null },
            title = { Text("Delete take") },
            text = { Text("Delete \"$trackName\"? The audio file is removed from disk.") },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                session.removeTrack(deleteId, deleteFile = true)
                            }
                            deleteTrackId = null
                            statusError = false
                            statusText = "Deleted $trackName"
                        }
                    }
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { deleteTrackId = null }) { Text("Cancel") }
            },
        )
    }
}