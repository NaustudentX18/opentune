package app.opentune.studio.export

import app.opentune.studio.audio.core.AudioExporter
import app.opentune.studio.audio.core.ExportFormat
import app.opentune.studio.audio.tarsos.TarsosEngine
import java.io.File

/** WAV export: direct PCM-to-WAV passthrough (our own encoder). */
class WavExporter : AudioExporter {
    override val format = ExportFormat.WAV
    override fun export(input: File, output: File) {
        // WAV in, WAV out: copy or transcode as needed. For v1, direct copy.
        if (input.absolutePath != output.absolutePath) input.copyTo(output, overwrite = true)
    }
}