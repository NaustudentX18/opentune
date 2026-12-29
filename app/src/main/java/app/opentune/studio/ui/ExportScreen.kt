package app.opentune.studio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.opentune.studio.App
import app.opentune.studio.audio.core.MixInput
import app.opentune.studio.audio.core.Renderer
import app.opentune.studio.export.M4aExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Export mixdown, the selected track, or per-track stems as WAV or M4A,
 * then hand the files to the system share sheet.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExportScreen() {
    val context = LocalContext.current
    val session = App.session(context)
    val scope = rememberCoroutineScope()

    var busy by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    val exports = remember { mutableStateListOf<Pair<File, String>>() }

    val exportsDir = File(context.filesDir, "exports")
    val rendersDir = File(context.filesDir, "renders")
    val stemsDir = File(context.filesDir, "stems")

    fun mimeFor(ext: String): String = if (ext == "m4a") "audio/mp4" else "audio/wav"

    fun slug(name: String): String =
        name.replace(Regex("[^A-Za-z0-9_-]"), "").ifEmpty { "track" }

    fun rememberExport(file: File, mime: String) {
        exports.add(0, file to mime)
        while (exports.size > 10) exports.removeAt(exports.lastIndex)
    }

    fun renderMix(): File {
        val ts = System.currentTimeMillis()
        val file = File(context.filesDir, "renders/mix-$ts.wav")
        file.parentFile?.mkdirs()
        val inputs = session.tracks.map {
            MixInput(File(it.sourceFile), it.gainDb, it.pan, it.muted, it.solo, it.chain)
        }
        Renderer.renderMix(inputs, session.master.toChain(), file)
        return file
    }

    fun encodeM4a(wav: File, out: File) {
        M4aExporter().export(wav, out)
    }

    fun exportMix(ext: String) {
        scope.launch {
            busy = true
            statusError = false
            statusText = "Rendering mix…"
            try {
                val out = withContext(Dispatchers.IO) {
                    val wav = renderMix()
                    val ts = System.currentTimeMillis()
                    exportsDir.mkdirs()
                    if (ext == "m4a") {
                        val m4a = File(exportsDir, "mix-$ts.m4a")
                        encodeM4a(wav, m4a)
                        m4a
                    } else {
                        val dest = File(exportsDir, "mix-$ts.wav")
                        wav.copyTo(dest, overwrite = true)
                    }
                }
                val mime = mimeFor(ext)
                rememberExport(out, mime)
                runCatching { ShareUtils.shareFile(context, out, mime) }
                statusText = "Exported ${out.name} (%.1f KB)".format(out.length() / 1024.0)
                statusError = false
            } catch (e: Exception) {
                statusText = e.message ?: "Export failed"
                statusError = true
            } finally {
                busy = false
            }
        }
    }

    fun exportSelected(ext: String) {
        val track = session.selectedTrack ?: return
        scope.launch {
            busy = true
            statusError = false
            statusText = "Rendering ${track.name}…"
            try {
                val out = withContext(Dispatchers.IO) {
                    val ts = System.currentTimeMillis()
                    rendersDir.mkdirs()
                    exportsDir.mkdirs()
                    val rendered = File(rendersDir, "track-$ts.wav")
                    Renderer.renderTrack(File(track.sourceFile), rendered, track.chain)
                    val dest = File(exportsDir, "${slug(track.name)}-$ts.$ext")
                    if (ext == "m4a") encodeM4a(rendered, dest) else rendered.copyTo(dest, overwrite = true)
                    dest
                }
                val mime = mimeFor(ext)
                rememberExport(out, mime)
                runCatching { ShareUtils.shareFile(context, out, mime) }
                statusText = "Exported ${out.name} (%.1f KB)".format(out.length() / 1024.0)
                statusError = false
            } catch (e: Exception) {
                statusText = e.message ?: "Export failed"
                statusError = true
            } finally {
                busy = false
            }
        }
    }

    fun exportStems(ext: String) {
        val tracks = session.tracks.toList()
        scope.launch {
            busy = true
            statusError = false
            statusText = "Rendering stems…"
            try {
                val outputs = withContext(Dispatchers.IO) {
                    stemsDir.mkdirs()
                    tracks.mapIndexed { i, track ->
                        val rendered = File(stemsDir, "stem-$i-${slug(track.name)}.wav")
                        Renderer.renderTrack(File(track.sourceFile), rendered, track.chain)
                        if (ext == "m4a") {
                            val m4a = File(stemsDir, "stem-$i-${slug(track.name)}.m4a")
                            encodeM4a(rendered, m4a)
                            m4a
                        } else {
                            rendered
                        }
                    }
                }
                val mime = mimeFor(ext)
                exports.addAll(0, outputs.map { it to mime })
                while (exports.size > 10) exports.removeAt(exports.lastIndex)
                runCatching { ShareUtils.shareFiles(context, outputs, mime) }
                statusText = "Exported ${outputs.size} stems ($ext)"
                statusError = false
            } catch (e: Exception) {
                statusText = e.message ?: "Stem export failed"
                statusError = true
            } finally {
                busy = false
            }
        }
    }

    val selected = session.selectedTrack
    val masterLabel = if (session.master.enabled) "Master on" else "Master off"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Export", style = MaterialTheme.typography.headlineSmall)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            Text(
                "${session.tracks.size} tracks · $masterLabel · Selected: ${selected?.name ?: "none"}",
                modifier = Modifier.padding(12.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        if (busy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        statusText?.let { StatusBanner(it, isError = statusError) }

        ExportSection(title = "Mixdown") {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { exportMix("wav") },
                    enabled = session.tracks.isNotEmpty() && !busy,
                ) { Text("Export Mix WAV") }
                OutlinedButton(
                    onClick = { exportMix("m4a") },
                    enabled = session.tracks.isNotEmpty() && !busy,
                ) { Text("Export Mix M4A") }
            }
        }

        ExportSection(title = "Selected track") {
            Text(
                selected?.name ?: "Select a track in the Mixer first.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { exportSelected("wav") },
                    enabled = selected != null && !busy,
                ) { Text("Export Track WAV") }
                OutlinedButton(
                    onClick = { exportSelected("m4a") },
                    enabled = selected != null && !busy,
                ) { Text("Export Track M4A") }
            }
        }

        ExportSection(title = "Stems") {
            Text(
                "Each track with its own effects chain, as a separate playable file.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { exportStems("wav") },
                    enabled = session.tracks.size > 1 && !busy,
                ) { Text("Export Stems WAV") }
                OutlinedButton(
                    onClick = { exportStems("m4a") },
                    enabled = session.tracks.size > 1 && !busy,
                ) { Text("Export Stems M4A") }
            }
        }

        Text(
            "M4A (AAC) is the compressed format; MP3 needs a third-party encoder.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (exports.isNotEmpty()) {
            Text("Recent exports", style = MaterialTheme.typography.titleMedium)
            exports.forEach { (file, mime) ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            file.name,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "%.1f KB".format(file.length() / 1024.0),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = {
                                runCatching { ShareUtils.shareFile(context, file, mime) }
                                    .onFailure {
                                        statusText = it.message ?: "Share failed"
                                        statusError = true
                                    }
                            },
                            enabled = !busy,
                        ) { Text("Share") }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportSection(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}
