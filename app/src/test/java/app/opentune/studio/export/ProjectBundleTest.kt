package app.opentune.studio.export

import app.opentune.studio.audio.core.EffectChain
import app.opentune.studio.project.MasterSettings
import app.opentune.studio.project.Project
import app.opentune.studio.project.ProjectTrack
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class ProjectBundleTest {

    @Test
    fun `exportZip contains project json and track files`() {
        val root = tempDir()
        try {
            val take = File(root, "vocal.wav").apply { writeText("pcm-vocal") }
            val project = project("Demo", listOf(track("v", "Vocal", take, gainDb = -3.0)))
            val zip = File(root, "out.zip")
            val result = ProjectBundle.exportZip(project, zip)
            assertThat(result.tracksIncluded).isEqualTo(1)
            assertThat(result.missing).isEqualTo(0)
            ZipFile(zip).use { z ->
                assertThat(z.getEntry("project.json")).isNotNull()
                assertThat(z.getEntry("tracks/vocal.wav")).isNotNull()
                assertThat(z.getInputStream(z.getEntry("tracks/vocal.wav")).readBytes())
                    .isEqualTo("pcm-vocal".toByteArray())
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `round trip restores files rewritten paths name master and edits`() {
        val root = tempDir()
        try {
            val take = File(root, "src").apply { mkdirs(); File(this, "guitar.wav").writeBytes(byteArrayOf(1, 2, 3)) }
            val source = File(take, "guitar.wav")
            val master = MasterSettings(compThresholdDb = -18.0, outputGainDb = 1.5, enabled = false)
            val original = project(
                "Night Take",
                listOf(track("g1", "Guitar", source, gainDb = 2.5, pan = -0.4, trimStartMs = 120, fadeInMs = 40)),
                master = master,
                sampleRate = 48000,
            )
            val zip = File(root, "bundle.zip")
            ProjectBundle.exportZip(original, zip)
            val dest = File(root, "imported")
            val result = ProjectBundle.importZip(zip, dest)
            assertThat(result.tracksRestored).isEqualTo(1)
            assertThat(result.missing).isEqualTo(0)
            assertThat(result.project.name).isEqualTo("Night Take")
            assertThat(result.project.sampleRate).isEqualTo(48000)
            assertThat(result.project.master).isEqualTo(master)
            val restored = result.project.tracks.single()
            assertThat(restored.gainDb).isEqualTo(2.5)
            assertThat(restored.pan).isEqualTo(-0.4)
            assertThat(restored.trimStartMs).isEqualTo(120)
            assertThat(restored.fadeInMs).isEqualTo(40)
            assertThat(restored.sourceFile).isEqualTo(File(dest, "guitar.wav").absolutePath)
            assertThat(File(restored.sourceFile).readBytes()).isEqualTo(byteArrayOf(1, 2, 3))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `missing source is counted on export and dropped on import`() {
        val root = tempDir()
        try {
            val present = File(root, "here.wav").apply { writeText("ok") }
            val gone = File(root, "missing.wav")
            val project = project(
                "Partial",
                listOf(
                    track("a", "A", present),
                    track("b", "B", gone),
                ),
            )
            val zip = File(root, "partial.zip")
            val exported = ProjectBundle.exportZip(project, zip)
            assertThat(exported.tracksIncluded).isEqualTo(1)
            assertThat(exported.missing).isEqualTo(1)
            ZipFile(zip).use { z ->
                assertThat(z.getEntry("tracks/here.wav")).isNotNull()
                assertThat(z.getEntry("tracks/missing.wav")).isNull()
                val json = z.getInputStream(z.getEntry("project.json")).reader().readText()
                assertThat(json).contains("missing.wav")
            }
            val dest = File(root, "in")
            val imported = ProjectBundle.importZip(zip, dest)
            assertThat(imported.tracksRestored).isEqualTo(1)
            assertThat(imported.missing).isEqualTo(1)
            assertThat(imported.project.tracks.map { it.id }).containsExactly("a")
            assertThat(File(dest, "here.wav").isFile).isTrue()
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `shared source file is stored once`() {
        val root = tempDir()
        try {
            val shared = File(root, "loop.wav").apply { writeText("loop") }
            val project = project(
                "Dupe",
                listOf(
                    track("t1", "One", shared, gainDb = 1.0),
                    track("t2", "Two", shared, gainDb = -1.0),
                ),
            )
            val zip = File(root, "dupe.zip")
            val exported = ProjectBundle.exportZip(project, zip)
            assertThat(exported.tracksIncluded).isEqualTo(1)
            assertThat(exported.missing).isEqualTo(0)
            ZipFile(zip).use { z ->
                val names = buildList {
                    val entries = z.entries()
                    while (entries.hasMoreElements()) add(entries.nextElement().name)
                }
                assertThat(names.filter { it.startsWith("tracks/") }).containsExactly("tracks/loop.wav")
            }
            val imported = ProjectBundle.importZip(zip, File(root, "out"))
            assertThat(imported.tracksRestored).isEqualTo(2)
            assertThat(imported.project.tracks.map { it.sourceFile }.distinct()).hasSize(1)
            assertThat(imported.project.tracks.map { it.gainDb }).containsExactly(1.0, -1.0).inOrder()
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `zip slip entries are ignored`() {
        val root = tempDir()
        try {
            val take = File(root, "safe.wav").apply { writeText("safe") }
            val legit = File(root, "legit.zip")
            ProjectBundle.exportZip(project("Safe", listOf(track("s", "Safe", take))), legit)
            val evil = File(root, "evil.zip")
            ZipOutputStream(evil.outputStream()).use { zos ->
                ZipFile(legit).use { src ->
                    val entry = src.getEntry("project.json")
                    zos.putNextEntry(ZipEntry("project.json"))
                    src.getInputStream(entry).use { it.copyTo(zos) }
                    zos.closeEntry()
                    val track = src.getEntry("tracks/safe.wav")
                    zos.putNextEntry(ZipEntry("tracks/safe.wav"))
                    src.getInputStream(track).use { it.copyTo(zos) }
                    zos.closeEntry()
                }
                zos.putNextEntry(ZipEntry("../escaped.txt"))
                zos.write("nope".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("tracks/../../outside.txt"))
                zos.write("nope".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("/tmp/absolute.txt"))
                zos.write("nope".toByteArray())
                zos.closeEntry()
            }
            assertThat(ProjectBundle.trackBasename("../escaped.txt")).isNull()
            assertThat(ProjectBundle.trackBasename("tracks/../../outside.txt")).isNull()
            assertThat(ProjectBundle.trackBasename("/tmp/absolute.txt")).isNull()
            val dest = File(root, "dest")
            val imported = ProjectBundle.importZip(evil, dest)
            assertThat(imported.tracksRestored).isEqualTo(1)
            assertThat(File(root, "escaped.txt").exists()).isFalse()
            assertThat(File(root, "outside.txt").exists()).isFalse()
            assertThat(File(dest, "safe.wav").readText()).isEqualTo("safe")
            assertThat(dest.walk().map { it.name }.toList()).containsNoneOf("escaped.txt", "outside.txt", "absolute.txt")
        } finally {
            root.deleteRecursively()
        }
    }

    private fun tempDir(): File = File.createTempFile("bundle-", "").apply {
        delete()
        mkdirs()
    }

    private fun project(
        name: String,
        tracks: List<ProjectTrack>,
        master: MasterSettings = MasterSettings(),
        sampleRate: Int = 44100,
    ) = Project(name, tracks, master, sampleRate)

    private fun track(
        id: String,
        name: String,
        file: File,
        gainDb: Double = 0.0,
        pan: Double = 0.0,
        trimStartMs: Long = 0,
        fadeInMs: Int = 0,
    ) = ProjectTrack(
        id = id,
        name = name,
        sourceFile = file.absolutePath,
        gainDb = gainDb,
        pan = pan,
        chain = EffectChain(emptyList()),
        trimStartMs = trimStartMs,
        fadeInMs = fadeInMs,
    )
}
