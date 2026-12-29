package app.opentune.studio.ui

import android.os.Handler
import android.os.Looper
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.opentune.studio.App
import app.opentune.studio.audio.core.Renderer
import app.opentune.studio.export.M4aExporter
import app.opentune.studio.export.MediaStoreSaver
import app.opentune.studio.project.toMixInput
import app.opentune.studio.session.ExportHistory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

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
    var renderProgress by remember { mutableStateOf(0f) }
    val cancelRequested = remember { AtomicBoolean(false) }
    val renderGeneration = remember { AtomicInteger(0) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var bitrate by rememberSaveable { mutableIntStateOf(192_000) }
    val exports = ExportHistory.entries
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val exportsDir = File(context.filesDir, "exports")
    val rendersDir = File(context.filesDir, "renders")
    val stemsDir = File(context.filesDir, "stems")

    fun mimeFor(ext: String): String = if (ext == "m4a") "audio/mp4" else "audio/wav"

    fun slug(name: String): String =
        name.replace(Regex("[^A-Za-z0-9_-]"), "").ifEmpty { "track" }

    fun rememberExport(file: File, mime: String) {
        ExportHistory.add(file, mime)
    }

    fun postProgress(p: Float) {
        val gen = renderGeneration.get()
        val clamped = p.coerceIn(0f, 1f)
        mainHandler.post { if (renderGeneration.get() == gen) renderProgress = clamped }
    }

    fun discard(files: List<File>) {
        files.forEach { runCatching { if (it.exists()) it.delete() } }
    }

    fun <T> runExport(
        status: String,
        fallback: String,
        block: () -> T,
        onSuccess: (T) -> Unit,
    ) {
        scope.launch {
            cancelRequested.set(false)
            renderGeneration.incrementAndGet()
            renderProgress = 0f
            busy = true
            statusError = false
            statusText = status
            try {
                val result = withContext(Dispatchers.IO) { block() }
                onSuccess(result)
            } catch (e: Renderer.CancelledException) {
                statusText = "Cancelled"
                statusError = false
            } catch (e: Exception) {
                statusText = e.message ?: fallback
                statusError = true
            } finally {
                renderGeneration.incrementAndGet()
                renderProgress = 0f
                busy = false
                cancelRequested.set(false)
            }
        }
    }

    /** Mix render. [mapProgress] scales renderMix's 0..1 (M4A uses 0..0.5). */
    fun renderMixWav(mapProgress: (Float) -> Float = { it }): File {
        val ts = System.currentTimeMillis()
        val file = File(context.filesDir, "renders/mix-$ts.wav")
        file.parentFile?.mkdirs()
        val inputs = session.tracks.map { it.toMixInput() }
        Renderer.renderMix(
            inputs,
            session.master.toChain(),
            file,
            onProgress = { p -> postProgress(mapProgress(p)) },
            cancel = { cancelRequested.get() },
        )
        return file
    }

    fun encodeM4a(wav: File, out: File) {
        M4aExporter.exportStream(wav, out, bitrate)
    }

    val bitrateLabel = "${bitrate / 1000} kbps"

    fun exportMix(ext: String) {
        runExport("Rendering mix…", "Export failed", {
            val created = ArrayList<File>()
            try {
                val encode = ext == "m4a"
                val wav = renderMixWav(if (encode) { p -> p * 0.5f } else { p -> p })
                created += wav
                val ts = System.currentTimeMillis()
                exportsDir.mkdirs()
                if (encode) {
                    if (cancelRequested.get()) throw Renderer.CancelledException()
                    postProgress(0.5f)
                    val m4a = File(exportsDir, "mix-$ts.m4a")
                    created += m4a
                    encodeM4a(wav, m4a)
                    if (cancelRequested.get()) throw Renderer.CancelledException()
                    postProgress(1f)
                    m4a
                } else {
                    val dest = File(exportsDir, "mix-$ts.wav")
                    wav.copyTo(dest, overwrite = true)
                    created += dest
                    postProgress(1f)
                    dest
                }
            } catch (e: Renderer.CancelledException) {
                discard(created)
                throw e
            }
        }) { out ->
            val mime = mimeFor(ext)
            rememberExport(out, mime)
            runCatching { ShareUtils.shareFile(context, out, mime) }
            statusText = "Exported ${out.name} (%.1f KB)".format(out.length() / 1024.0)
            statusError = false
        }
    }

    fun exportSelected(ext: String) {
        val track = session.selectedTrack ?: return
        runExport("Rendering ${track.name}…", "Export failed", {
            val created = ArrayList<File>()
            try {
                val ts = System.currentTimeMillis()
                rendersDir.mkdirs()
                exportsDir.mkdirs()
                val encode = ext == "m4a"
                val rendered = File(rendersDir, "track-$ts.wav")
                created += rendered
                Renderer.renderTrack(
                    File(track.sourceFile),
                    rendered,
                    track.chain,
                    onProgress = { p -> postProgress(if (encode) p * 0.5f else p) },
                    cancel = { cancelRequested.get() },
                )
                val dest = File(exportsDir, "${slug(track.name)}-$ts.$ext")
                if (encode) {
                    if (cancelRequested.get()) throw Renderer.CancelledException()
                    postProgress(0.5f)
                    created += dest
                    encodeM4a(rendered, dest)
                    if (cancelRequested.get()) throw Renderer.CancelledException()
                    postProgress(1f)
                } else {
                    rendered.copyTo(dest, overwrite = true)
                    created += dest
                    postProgress(1f)
                }
                dest
            } catch (e: Renderer.CancelledException) {
                discard(created)
                throw e
            }
        }) { out ->
            val mime = mimeFor(ext)
            rememberExport(out, mime)
            runCatching { ShareUtils.shareFile(context, out, mime) }
            statusText = "Exported ${out.name} (%.1f KB)".format(out.length() / 1024.0)
            statusError = false
        }
    }

    fun exportStems(ext: String) {
        val tracks = session.tracks.toList()
        runExport("Rendering stems…", "Stem export failed", {
            val created = ArrayList<File>()
            try {
                stemsDir.mkdirs()
                val count = tracks.size.coerceAtLeast(1).toFloat()
                val encode = ext == "m4a"
                tracks.mapIndexed { i, track ->
                    if (cancelRequested.get()) throw Renderer.CancelledException()
                    val rendered = File(stemsDir, "stem-$i-${slug(track.name)}.wav")
                    created += rendered
                    Renderer.renderTrack(
                        File(track.sourceFile),
                        rendered,
                        track.chain,
                        onProgress = { p ->
                            val local = if (encode) p * 0.5f else p
                            postProgress((i + local) / count)
                        },
                        cancel = { cancelRequested.get() },
                    )
                    if (encode) {
                        if (cancelRequested.get()) throw Renderer.CancelledException()
                        postProgress((i + 0.5f) / count)
                        val m4a = File(stemsDir, "stem-$i-${slug(track.name)}.m4a")
                        created += m4a
                        encodeM4a(rendered, m4a)
                        if (cancelRequested.get()) throw Renderer.CancelledException()
                        postProgress((i + 1f) / count)
                        m4a
                    } else {
                        postProgress((i + 1f) / count)
                        rendered
                    }
                }
            } catch (e: Renderer.CancelledException) {
                discard(created)
                throw e
            }
        }) { outputs ->
            val mime = mimeFor(ext)
            ExportHistory.addAll(outputs.map { it to mime })
            runCatching { ShareUtils.shareFiles(context, outputs, mime) }
            statusText = "Exported ${outputs.size} stems ($ext)"
            statusError = false
        }
    }

    fun saveToMusic(displayName: String, mime: String, render: () -> File) {
        runExport("Saving to Music/OpenTune…", "Save to device failed", {
            val out = render()
            if (cancelRequested.get()) {
                out.delete()
                throw Renderer.CancelledException()
            }
            MediaStoreSaver.save(context, out, displayName, mime)
            displayName
        }) { savedName ->
            statusText = "Saved $savedName to Music/OpenTune"
            statusError = false
        }
    }

    fun saveMix(ext: String) {
        val ts = System.currentTimeMillis()
        val name = "mix-$ts.$ext"
        saveToMusic(name, mimeFor(ext)) {
            val encode = ext == "m4a"
            val wav = renderMixWav(if (encode) { p -> p * 0.5f } else { p -> p })
            if (cancelRequested.get()) {
                wav.delete()
                throw Renderer.CancelledException()
            }
            exportsDir.mkdirs()
            if (encode) {
                postProgress(0.5f)
                val m4a = File(exportsDir, name)
                encodeM4a(wav, m4a)
                if (cancelRequested.get()) {
                    m4a.delete()
                    wav.delete()
                    throw Renderer.CancelledException()
                }
                postProgress(1f)
                m4a
            } else {
                val dest = File(exportsDir, name)
                wav.copyTo(dest, overwrite = true)
                postProgress(1f)
                dest
            }
        }
    }

    fun saveSelectedM4a() {
        val track = session.selectedTrack ?: return
        val ts = System.currentTimeMillis()
        val name = "${slug(track.name)}-$ts.m4a"
        saveToMusic(name, "audio/mp4") {
            rendersDir.mkdirs()
            exportsDir.mkdirs()
            val rendered = File(rendersDir, "track-$ts.wav")
            Renderer.renderTrack(
                File(track.sourceFile),
                rendered,
                track.chain,
                onProgress = { p -> postProgress(p * 0.5f) },
                cancel = { cancelRequested.get() },
            )
            if (cancelRequested.get()) {
                rendered.delete()
                throw Renderer.CancelledException()
            }
            postProgress(0.5f)
            val dest = File(exportsDir, name)
            encodeM4a(rendered, dest)
            if (cancelRequested.get()) {
                dest.delete()
                rendered.delete()
                throw Renderer.CancelledException()
            }
            postProgress(1f)
            dest
        }
    }

    fun saveStems() {
        val tracks = session.tracks.toList()
        runExport("Saving stems to Music/OpenTune…", "Stem save failed", {
            val created = ArrayList<File>()
            try {
                stemsDir.mkdirs()
                val count = tracks.size.coerceAtLeast(1).toFloat()
                val rendered = tracks.mapIndexed { i, track ->
                    if (cancelRequested.get()) throw Renderer.CancelledException()
                    val file = File(stemsDir, "stem-$i-${slug(track.name)}.wav")
                    created += file
                    Renderer.renderTrack(
                        File(track.sourceFile),
                        file,
                        track.chain,
                        onProgress = { p -> postProgress((i + p) / count) },
                        cancel = { cancelRequested.get() },
                    )
                    file
                }
                if (cancelRequested.get()) throw Renderer.CancelledException()
                rendered.forEach { file ->
                    MediaStoreSaver.save(context, file, file.name, "audio/wav")
                }
                rendered.size
            } catch (e: Renderer.CancelledException) {
                discard(created)
                throw e
            }
        }) { count ->
            statusText = "Saved $count stems to Music/OpenTune"
            statusError = false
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

        LargeMixWarning(session.tracks.map { it.toMixInput() })
        if (busy) {
            Text("${(renderProgress * 100f).toInt()}%")
            LinearProgressIndicator(progress = { renderProgress }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { cancelRequested.set(true) }) { Text("Cancel") }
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
                ) { Text("Export Mix M4A ($bitrateLabel)") }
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
                ) { Text("Export Track M4A ($bitrateLabel)") }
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
                ) { Text("Export Stems M4A ($bitrateLabel)") }
            }
        }

        ExportSection(title = "M4A bitrate") {
            Text(
                "Used for every M4A export and device save. Current: $bitrateLabel.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(128_000, 192_000, 256_000).forEach { rate ->
                    FilterChip(
                        selected = bitrate == rate,
                        onClick = { bitrate = rate },
                        enabled = !busy,
                        label = { Text("${rate / 1000} kbps") },
                    )
                }
            }
        }

        ExportSection(title = "Save to Music/OpenTune") {
            Text(
                "Writes into the device Music library. M4A uses $bitrateLabel.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { saveMix("wav") },
                    enabled = session.tracks.isNotEmpty() && !busy,
                ) { Text("Save Mix WAV") }
                OutlinedButton(
                    onClick = { saveMix("m4a") },
                    enabled = session.tracks.isNotEmpty() && !busy,
                ) { Text("Save Mix M4A ($bitrateLabel)") }
                OutlinedButton(
                    onClick = { saveSelectedM4a() },
                    enabled = selected != null && !busy,
                ) { Text("Save Selected Track M4A") }
                OutlinedButton(
                    onClick = { saveStems() },
                    enabled = session.tracks.isNotEmpty() && !busy,
                ) { Text("Save Stems") }
            }
        }

        Text(
            "M4A (AAC) is the compressed format; MP3 needs a third-party encoder.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (exports.isNotEmpty()) {
            Text("Recent exports", style = MaterialTheme.typography.titleMedium)
            exports.forEach { entry ->
                val file = entry.file
                val mime = entry.mime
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
