package app.opentune.studio.export

import app.opentune.studio.project.Project
import app.opentune.studio.project.ProjectStore
import app.opentune.studio.project.ProjectTrack
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Portable project archive: `project.json` plus `tracks/<basename>` for each
 * source file that still exists. Shared sources are stored once. Import
 * rewrites `sourceFile` to the extracted copy and drops tracks the zip lacks.
 */
object ProjectBundle {
    data class ExportResult(val zip: File, val tracksIncluded: Int, val missing: Int)
    data class ImportResult(val project: Project, val tracksRestored: Int, val missing: Int, val destDir: File)

    fun exportZip(project: Project, outZip: File): ExportResult {
        outZip.parentFile?.mkdirs()
        val json = File.createTempFile("opentune-project-", ".json")
        try {
            ProjectStore.save(project, json)
            var included = 0
            var missing = 0
            val seen = HashSet<String>()
            ZipOutputStream(BufferedOutputStream(FileOutputStream(outZip))).use { zos ->
                zos.putNextEntry(ZipEntry("project.json"))
                json.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
                for (track in project.tracks) {
                    val source = File(track.sourceFile)
                    if (!source.isFile) {
                        missing++
                        continue
                    }
                    val key = runCatching { source.canonicalPath }.getOrDefault(source.absolutePath)
                    if (!seen.add(key)) continue
                    val base = safeBasename(source.name)
                    zos.putNextEntry(ZipEntry("tracks/$base"))
                    source.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                    included++
                }
            }
            return ExportResult(outZip, included, missing)
        } finally {
            json.delete()
        }
    }

    fun importZip(zipFile: File, destDir: File): ImportResult {
        if (!zipFile.isFile) throw IOException("Bundle not found: ${zipFile.name}")
        destDir.mkdirs()
        val json = File.createTempFile("opentune-import-", ".json")
        var sawProject = false
        val extracted = HashSet<String>()
        try {
            ZipFile(zipFile).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    val name = entry.name.replace('\\', '/')
                    if (name == "project.json") {
                        zip.getInputStream(entry).use { input ->
                            json.outputStream().use { input.copyTo(it) }
                        }
                        sawProject = true
                        continue
                    }
                    val base = trackBasename(name) ?: continue
                    val out = File(destDir, base)
                    if (!isInside(destDir, out)) continue
                    zip.getInputStream(entry).use { input ->
                        out.outputStream().use { input.copyTo(it) }
                    }
                    extracted.add(base)
                }
            }
            if (!sawProject) throw IOException("Bundle missing project.json")
            val loaded = ProjectStore.load(json)
            val restored = ArrayList<ProjectTrack>(loaded.tracks.size)
            var missing = 0
            for (track in loaded.tracks) {
                val base = safeBasename(File(track.sourceFile).name)
                val extractedFile = File(destDir, base)
                if (base in extracted && extractedFile.isFile) {
                    restored.add(track.copy(sourceFile = extractedFile.absolutePath))
                } else {
                    missing++
                }
            }
            return ImportResult(
                project = loaded.copy(tracks = restored, projectFile = null),
                tracksRestored = restored.size,
                missing = missing,
                destDir = destDir,
            )
        } finally {
            json.delete()
        }
    }

    /** `tracks/<basename>` only. Rejects absolute paths, `..`, and nested names. */
    internal fun trackBasename(entryName: String): String? {
        val name = entryName.replace('\\', '/')
        if (name.startsWith("/") || name.contains("..")) return null
        if (!name.startsWith("tracks/")) return null
        val base = name.removePrefix("tracks/")
        if (base.isEmpty() || base.contains('/') || base.contains(':')) return null
        return safeBasename(base)
    }

    private fun safeBasename(name: String): String {
        val base = File(name).name
        if (base.isEmpty() || base == "." || base == ".." || base.contains('/') || base.contains('\\')) {
            return "track"
        }
        return base
    }

    private fun isInside(dir: File, file: File): Boolean {
        val root = dir.canonicalFile
        val target = file.canonicalFile
        val prefix = root.path + File.separator
        return target.path == root.path || target.path.startsWith(prefix)
    }
}
