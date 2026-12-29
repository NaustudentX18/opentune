package app.opentune.studio.export

import app.opentune.studio.audio.core.AudioExporter
import app.opentune.studio.audio.core.ExportFormat
import java.io.File

/** WAV export: direct PCM-to-WAV passthrough (our own encoder). */
class WavExporter : AudioExporter {
    override val format = ExportFormat.WAV

    override fun export(input: File, output: File) {
        require(input.isFile) { "Input file does not exist: ${input.name}" }
        output.parentFile?.mkdirs()
        // Same file selected as source and destination: nothing to do.
        if (input.canonicalFile == output.canonicalFile) return
        input.copyTo(output, overwrite = true)
    }
}