package app.opentune.studio.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateListOf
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
import androidx.core.content.ContextCompat
import app.opentune.studio.App
import app.opentune.studio.R
import app.opentune.studio.audio.android.AudioImporter
import app.opentune.studio.playback.RecordingController
import app.opentune.studio.audio.core.Metronome
import app.opentune.studio.audio.core.Renderer
import app.opentune.studio.project.toMixInput
import app.opentune.studio.session.StudioSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Recorder: capture takes from the mic, import external audio, and manage
 * the take list (play, select, rename, delete). All takes live in the
 * shared [app.opentune.studio.App.session] so other screens see them.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecorderScreen() {
    val context = LocalContext.current
    val engine = App.engine(context)
    val session = App.session(context)
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    var isRecording by remember { mutableStateOf(engine.isRecording) }
    var busy by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var elapsedMs by remember { mutableStateOf(0L) }
    var level by remember { mutableStateOf(0f) }
    val levelHistory = remember { mutableStateListOf<Float>() }
    var playingId by remember { mutableStateOf<String?>(null) }
    var renameTrackId by remember { mutableStateOf<String?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var deleteTrackId by remember { mutableStateOf<String?>(null) }
    var bpm by rememberSaveable { mutableStateOf(120) }
    var countInBars by rememberSaveable { mutableStateOf(0) }
    var metronomeOn by rememberSaveable { mutableStateOf(false) }
    var playMixOn by rememberSaveable { mutableStateOf(false) }
    var countingIn by remember { mutableStateOf(false) }
    var countRemainingMs by remember { mutableStateOf(0L) }
    val captureEpoch = remember { AtomicInteger(0) }

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Denied: keep recording; the notification may be hidden. */ }

    fun abortStart(t: Throwable) {
        captureEpoch.incrementAndGet()
        countingIn = false
        isRecording = false
        busy = false
        countRemainingMs = 0L
        scope.launch(Dispatchers.IO) {
            runCatching { engine.stopPlayback() }
            runCatching { engine.stopClickLoop() }
            if (engine.isRecording) {
                runCatching {
                    val partial = engine.stopRecording(context.cacheDir)
                    partial.delete()
                }
            }
        }
        statusError = true
        statusText = "Could not start recording: ${t.message ?: "unknown error"}"
    }

    fun loopClicks(epoch: Int, barFile: File) {
        if (captureEpoch.get() != epoch) return
        engine.play(barFile, foreground = false, onComplete = {
            mainHandler.post {
                if (captureEpoch.get() == epoch) loopClicks(epoch, barFile)
            }
        })
    }

    fun beginCapture(epoch: Int, mixFile: File?, barFile: File?) {
        if (captureEpoch.get() != epoch) return
        scope.launch {
            val started = withContext(Dispatchers.IO) {
                runCatching { engine.startRecording(44100) }
            }
            if (captureEpoch.get() != epoch) {
                if (engine.isRecording) {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            engine.stopRecording(context.cacheDir).delete()
                        }
                    }
                }
                return@launch
            }
            started.onFailure { t ->
                abortStart(t)
                return@launch
            }
            countingIn = false
            countRemainingMs = 0L
            isRecording = true
            elapsedMs = 0L
            busy = false
            statusError = false
            statusText = "Recording…"
            try {
                if (mixFile != null) {
                    engine.play(mixFile, foreground = false, onComplete = null)
                }
                if (barFile != null) {
                    if (mixFile != null) {
                        // play() is one voice; clicks ride a second AudioTrack.
                        engine.startClickLoop(barFile)
                    } else {
                        loopClicks(epoch, barFile)
                    }
                }
            } catch (t: Throwable) {
                abortStart(t)
            }
        }
    }

    fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        // Do not wait: denial must not block capture. The FGS still runs.
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    fun beginRecord() {
        if (isRecording || countingIn || busy) return
        requestNotificationPermission()
        scope.launch {
            busy = true
            statusError = false
            statusText = null
            val epoch = captureEpoch.incrementAndGet()
            try {
                val wantMix = playMixOn && session.tracks.isNotEmpty()
                val mixFile = if (wantMix) {
                    statusText = "Rendering mix…"
                    withContext(Dispatchers.IO) {
                        val f = File(context.cacheDir, "overdub-mix.wav")
                        Renderer.renderMix(
                            session.tracks.map { it.toMixInput() },
                            session.master.toChain(),
                            f,
                        )
                        f
                    }
                } else {
                    null
                }
                if (captureEpoch.get() != epoch) {
                    busy = false
                    return@launch
                }
                val barFile = if (metronomeOn) {
                    withContext(Dispatchers.IO) {
                        val f = File(context.cacheDir, "metro-bar.wav")
                        Metronome.clickTrackWav(f, bpm, 4, 1, 44100)
                        f
                    }
                } else {
                    null
                }
                if (captureEpoch.get() != epoch) {
                    busy = false
                    return@launch
                }
                val bars = countInBars
                if (metronomeOn && bars > 0) {
                    val countFile = withContext(Dispatchers.IO) {
                        val f = File(context.cacheDir, "count-in.wav")
                        Metronome.clickTrackWav(f, bpm, 4, bars, 44100)
                        f
                    }
                    if (captureEpoch.get() != epoch) {
                        busy = false
                        return@launch
                    }
                    val totalMs = Metronome.clickCount(bpm, 4, bars) * Metronome.beatIntervalMs(bpm)
                    val startedAt = SystemClock.elapsedRealtime()
                    val armed = AtomicBoolean(false)
                    fun arm() {
                        if (!armed.compareAndSet(false, true)) return
                        if (captureEpoch.get() != epoch) return
                        runCatching { engine.stopPlayback() }
                        beginCapture(epoch, mixFile, barFile)
                    }
                    countingIn = true
                    busy = false
                    countRemainingMs = totalMs
                    statusError = false
                    statusText = "Count-in… ${formatElapsedMs(totalMs)} left"
                    engine.play(countFile, foreground = false, onComplete = { mainHandler.post { arm() } })
                    while (captureEpoch.get() == epoch && !armed.get()) {
                        val left = totalMs - (SystemClock.elapsedRealtime() - startedAt)
                        if (left <= 0) break
                        countRemainingMs = left
                        statusText = "Count-in… ${formatElapsedMs(left)} left"
                        delay(50)
                    }
                    if (captureEpoch.get() == epoch) arm()
                } else {
                    beginCapture(epoch, mixFile, barFile)
                }
            } catch (t: Throwable) {
                if (captureEpoch.get() == epoch) abortStart(t)
            }
        }
    }

    fun stopAndSave() {
        val wasRecording = isRecording || engine.isRecording
        val wasCounting = countingIn
        if (!wasRecording && !wasCounting) return
        captureEpoch.incrementAndGet()
        countingIn = false
        countRemainingMs = 0L
        isRecording = false
        if (!wasRecording) {
            scope.launch(Dispatchers.IO) {
                runCatching { engine.stopPlayback() }
                runCatching { engine.stopClickLoop() }
            }
            statusError = false
            statusText = "Count-in cancelled"
            return
        }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { RecordingController.stopAndSave(context) }
            }
            result.onSuccess { file ->
                val name = file?.name ?: RecordingController.lastSavedName
                if (name != null) {
                    statusError = false
                    statusText = "Saved: $name"
                }
            }.onFailure { t ->
                if (!engine.isRecording) isRecording = false
                runCatching { engine.stopPlayback() }
                runCatching { engine.stopClickLoop() }
                statusError = true
                statusText = "Could not save recording: ${t.message ?: "unknown error"}"
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
        if (granted) {
            beginRecord()
        } else {
            statusError = true
            statusText = "Microphone permission denied"
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            busy = true
            statusError = false
            statusText = "Importing…"
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching { AudioImporter.importToWav(context, uri, context.filesDir) }
                }
                result.onSuccess { file ->
                    session.addTake(file, imported = true)
                    statusError = false
                    statusText = "Imported: ${file.name}"
                }.onFailure { t ->
                    statusError = true
                    statusText = "Import failed: ${t.message ?: "unknown error"}"
                }
                busy = false
            }
        }
    }

    // Notification Stop (screen off / backgrounded) shares RecordingController.
    // While this screen is visible, mirror engine.isRecording so we don't
    // double-save and so the take list shows the saved name.
    var seenSaveSeq by remember { mutableIntStateOf(RecordingController.savedSeq) }
    LaunchedEffect(Unit) {
        while (true) {
            val seq = RecordingController.savedSeq
            if (seq != seenSaveSeq) {
                seenSaveSeq = seq
                captureEpoch.incrementAndGet()
                countingIn = false
                countRemainingMs = 0L
                isRecording = false
                busy = false
                val name = RecordingController.lastSavedName
                if (name != null) {
                    statusError = false
                    statusText = "Saved: $name"
                }
            } else if (isRecording && !engine.isRecording) {
                isRecording = false
            }
            if (playingId != null && !engine.isPlaying && !countingIn && !isRecording) {
                playingId = null
            }
            delay(200)
        }
    }

    // Elapsed time + input level while recording (poll engine state).
    // levelHistory is a 60-bucket scrolling strip of recent peaks.
    LaunchedEffect(isRecording) {
        if (!isRecording) {
            level = 0f
            levelHistory.clear()
            return@LaunchedEffect
        }
        levelHistory.clear()
        val startedAt = SystemClock.elapsedRealtime()
        try {
            while (isRecording) {
                elapsedMs = SystemClock.elapsedRealtime() - startedAt
                val peak = engine.recordingPeak.coerceIn(0f, 1f)
                level = peak
                levelHistory.add(peak)
                if (levelHistory.size > 60) levelHistory.removeAt(0)
                delay(60)
            }
        } finally {
            level = 0f
            levelHistory.clear()
        }
    }

    // Stop stray playback when leaving the screen — but never an active recording.
    DisposableEffect(Unit) {
        onDispose {
            captureEpoch.incrementAndGet()
            engine.stopPlayback()
            engine.stopClickLoop()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Recorder", style = MaterialTheme.typography.headlineMedium)
        Text(
            "${session.tracks.size} takes",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(
                    onClick = {
                        if (isRecording || countingIn) {
                            stopAndSave()
                        } else if (hasMicPermission) {
                            beginRecord()
                        } else {
                            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().height(64.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isRecording || countingIn) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    ),
                ) {
                    Text(
                        when {
                            isRecording -> "■  Stop & Save"
                            countingIn -> "■  Stop"
                            else -> "●  Record"
                        },
                        style = MaterialTheme.typography.headlineSmall,
                    )
                }
                if (!isRecording && !countingIn) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("BPM", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        OutlinedButton(
                            onClick = { bpm = (bpm - 1).coerceIn(60, 200) },
                            enabled = bpm > 60,
                        ) { Text("−") }
                        Text(
                            bpm.toString(),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        OutlinedButton(
                            onClick = { bpm = (bpm + 1).coerceIn(60, 200) },
                            enabled = bpm < 200,
                        ) { Text("+") }
                    }
                    Text("Count-in", style = MaterialTheme.typography.titleSmall)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(0, 1, 2, 4).forEach { bars ->
                            FilterChip(
                                selected = countInBars == bars,
                                onClick = { countInBars = bars },
                                label = { Text(if (bars == 0) "Off" else "$bars") },
                            )
                        }
                        FilterChip(
                            selected = metronomeOn,
                            onClick = { metronomeOn = !metronomeOn },
                            label = { Text("Metronome") },
                        )
                        FilterChip(
                            selected = playMixOn && session.tracks.isNotEmpty(),
                            onClick = { if (session.tracks.isNotEmpty()) playMixOn = !playMixOn },
                            enabled = session.tracks.isNotEmpty(),
                            label = { Text("Play mix while recording") },
                        )
                    }
                }
                if (countingIn) {
                    Text(
                        "Count-in… ${formatElapsedMs(countRemainingMs)} left",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                if (isRecording) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                formatElapsedMs(elapsedMs),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                            LevelMeter(
                                level,
                                modifier = Modifier.weight(1f),
                                contentDescription = stringResource(R.string.cd_level_meter),
                            )
                        }
                        Waveform(
                            peaks = levelHistory.toFloatArray(),
                            modifier = Modifier.fillMaxWidth().height(36.dp),
                            contentDescription = stringResource(R.string.cd_recording_waveform),
                        )
                    }
                }
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("audio/*")) },
                    enabled = !busy && !isRecording,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Import audio file")
                }
                val emptyCount = session.tracks.count { StudioSession.isEmptyTake(File(it.sourceFile)) }
                if (emptyCount > 0) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val removed = withContext(Dispatchers.IO) { session.removeEmptyTakes() }
                                statusError = false
                                statusText = "Removed $removed empty take${if (removed == 1) "" else "s"}"
                            }
                        },
                        enabled = !busy && !isRecording,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Remove $emptyCount empty takes")
                    }
                }
                if (busy) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                val status = statusText
                if (status != null) {
                    StatusBanner(status, isError = statusError)
                }
            }
        }

        if (session.tracks.isEmpty()) {
            EmptyState(
                title = "No takes yet",
                subtitle = "Tap Record to capture your first take, or import an audio file.",
            )
        } else {
            session.tracks.forEach { track ->
                val file = File(track.sourceFile)
                val isPlaying = playingId == track.id
                val durationText by produceState<String>(
                    key1 = file.path,
                    key2 = file.lastModified(),
                    initialValue = "…",
                ) {
                    value = withContext(Dispatchers.IO) {
                        val ms = runCatching { Renderer.durationMs(file) }.getOrDefault(0L)
                        when {
                            ms > 0 -> formatDurationMs(ms)
                            StudioSession.isEmptyTake(file) -> "Empty"
                            else -> "—"
                        }
                    }
                }

                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ),
                    border = if (session.selectedId == track.id) {
                        BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                    } else {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    },
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                track.name,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (track.imported) {
                                Text(
                                    "Imported",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                )
                            }
                            Text(
                                durationText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Waveform(
                            peaks = rememberPeaks(file),
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            contentDescription = stringResource(R.string.cd_waveform),
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    if (isPlaying) {
                                        engine.stopPlayback()
                                        playingId = null
                                    } else {
                                        engine.play(file, onComplete = {
                                            mainHandler.post {
                                                if (playingId == track.id) playingId = null
                                            }
                                        })
                                        playingId = track.id
                                    }
                                },
                                enabled = !busy,
                            ) {
                                Text(if (isPlaying) "Stop" else "Play")
                            }
                            OutlinedButton(onClick = { session.select(track.id) }) {
                                Text(if (session.selectedId == track.id) "Selected" else "Select")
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