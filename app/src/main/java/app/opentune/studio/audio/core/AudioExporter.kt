package app.opentune.studio.audio.core

/**
 * WAV/MP3/M4A encoder interface. Pure Kotlin (WAV) + platform encoders (MP3/M4A)
 * live in the export package; this is the boundary the UI codes against.
 */
interface AudioExporter {
    val format: ExportFormat
    fun export(input: java.io.File, output: java.io.File)
}

enum class ExportFormat { WAV, MP3, M4A }