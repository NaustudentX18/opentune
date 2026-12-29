package app.opentune.studio.ui

import android.Manifest
import android.content.pm.PackageManager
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.opentune.studio.App
import app.opentune.studio.audio.android.AudioImporter
import app.opentune.studio.audio.core.Renderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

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
    var playingId by remember { mutableStateOf<String?>(null) }
    var renameTrackId by remember { mutableStateOf<String?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var deleteTrackId by remember { mutableStateOf<String?>(null) }

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    fun startRecording() {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { engine.startRecording(44100) }
            }
            result.onSuccess {
                isRecording = true
                elapsedMs = 0L
                statusError = false
                statusText = "Recording…"
            }.onFailure { t ->
                statusError = true
                statusText = "Could not start recording: ${t.message ?: "unknown error"}"
            }
        }
    }

    fun stopAndSave() {
        if (!isRecording) return
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { engine.stopRecording(context.filesDir) }
            }
            result.onSuccess { file ->
                // addTake selects the new take and autosaves the session.
                session.addTake(file, imported = false)
                isRecording = false
                statusError = false
                statusText = "Saved: ${file.name}"
            }.onFailure { t ->
                if (!engine.isRecording) isRecording = false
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
            startRecording()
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

    // Elapsed time + input level while recording (poll engine state).
    LaunchedEffect(isRecording) {
        if (isRecording) {
            val startedAt = SystemClock.elapsedRealtime()
            while (isRecording) {
                elapsedMs = SystemClock.elapsedRealtime() - startedAt
                level = engine.recordingPeak
                delay(60)
            }
            level = 0f
        }
    }

    // Stop stray playback when leaving the screen — but never an active recording.
    DisposableEffect(Unit) {
        onDispose { engine.stopPlayback() }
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
                        if (isRecording) {
                            stopAndSave()
                        } else if (hasMicPermission) {
                            startRecording()
                        } else {
                            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().height(64.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isRecording) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    ),
                ) {
                    Text(
                        if (isRecording) "■  Stop & Save" else "●  Record",
                        style = MaterialTheme.typography.headlineSmall,
                    )
                }
                if (isRecording) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            formatElapsedMs(elapsedMs),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        LevelMeter(level, modifier = Modifier.weight(1f))
                    }
                }
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("audio/*")) },
                    enabled = !busy && !isRecording,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Import audio file")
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
                        if (ms > 0) formatDurationMs(ms) else "—"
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