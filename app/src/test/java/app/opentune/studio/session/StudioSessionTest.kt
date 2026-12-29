package app.opentune.studio.session

import app.opentune.studio.audio.core.Effect
import app.opentune.studio.audio.core.EffectChain
import app.opentune.studio.project.MasterSettings
import app.opentune.studio.project.ProjectTrack
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File
import java.nio.file.Files

class StudioSessionTest {

    private fun tempDir(): File = Files.createTempDirectory("opentune-session").toFile()

    private fun wav(dir: File, name: String): File =
        File(dir, name).also { it.writeBytes(ByteArray(44)) }

    @Test
    fun `addTake selects and autosaves, restore recovers`() {
        val dir = tempDir()
        val take = wav(dir, "take-100.wav")
        val s = StudioSession(dir)
        val t = s.addTake(take)
        assertThat(s.tracks).hasSize(1)
        assertThat(s.selectedId).isEqualTo(t.id)
        assertThat(File(dir, "session.json").isFile).isTrue()

        val s2 = StudioSession(dir)
        s2.restore()
        assertThat(s2.tracks).hasSize(1)
        assertThat(s2.tracks[0].sourceFile).isEqualTo(take.absolutePath)
        assertThat(s2.selectedId).isEqualTo(s2.tracks[0].id)
        dir.deleteRecursively()
    }

    @Test
    fun `restore scans new take and import files but drops missing`() {
        val dir = tempDir()
        val kept = wav(dir, "take-1.wav")
        val gone = wav(dir, "take-2.wav")
        val imported = wav(dir, "import-3.wav")
        val s = StudioSession(dir)
        s.addTake(kept)
        s.addTake(gone)
        gone.delete()
        // addTake autosaved; clear autosave to test pure scan path? keep it: autosave still lists gone.
        val s2 = StudioSession(dir)
        s2.restore()
        assertThat(s2.tracks.map { File(it.sourceFile).name }).containsExactly("take-1.wav", "import-3.wav")
        assertThat(s2.tracks.first { it.name == "import-3" }.imported).isTrue()
        dir.deleteRecursively()
    }

    @Test
    fun `removeTrack deletes only files inside filesDir`() {
        val dir = tempDir()
        val take = wav(dir, "take-1.wav")
        val outsideDir = tempDir()
        val outside = wav(outsideDir, "outside.wav")
        val s = StudioSession(dir)
        val t1 = s.addTake(take)
        val t2 = s.addTake(outside)
        assertThat(s.removeTrack(t1.id, deleteFile = true)).isTrue()
        assertThat(take.exists()).isFalse()
        assertThat(s.removeTrack(t2.id, deleteFile = true)).isTrue()
        assertThat(outside.exists()).isTrue()
        assertThat(s.tracks).isEmpty()
        assertThat(s.selectedId).isNull()
        outside.delete()
        outsideDir.delete()
        dir.deleteRecursively()
    }

    @Test
    fun `renameTrack renames file and updates metadata`() {
        val dir = tempDir()
        val take = wav(dir, "take-1.wav")
        val s = StudioSession(dir)
        val t = s.addTake(take)
        assertThat(s.renameTrack(t.id, "My Guitar")).isTrue()
        val updated = s.selectedTrack!!
        assertThat(updated.name).isEqualTo("My Guitar")
        assertThat(File(updated.sourceFile).name).isEqualTo("My Guitar.wav")
        assertThat(File(updated.sourceFile).isFile).isTrue()
        assertThat(take.exists()).isFalse()
        // empty name rejected
        assertThat(s.renameTrack(t.id, "   ")).isFalse()
        // collision rejected
        val other = wav(dir, "Occupied.wav")
        assertThat(s.renameTrack(t.id, "Occupied")).isFalse()
        assertThat(File(updated.sourceFile).isFile).isTrue()
        other.delete()
        dir.deleteRecursively()
    }

    @Test
    fun `updateTrack stores non-destructive chain and master`() {
        val dir = tempDir()
        val take = wav(dir, "take-1.wav")
        val s = StudioSession(dir)
        val t = s.addTake(take)
        val chain = EffectChain(listOf(Effect.PitchShift(0.0), Effect.Limiter(-2.0)))
        s.updateTrack(t.id) { it.copy(gainDb = -3.0, pan = 0.5, muted = true, chain = chain) }
        val updated = s.selectedTrack!!
        assertThat(updated.gainDb).isEqualTo(-3.0)
        assertThat(updated.pan).isEqualTo(0.5)
        assertThat(updated.muted).isTrue()
        assertThat(updated.chain).isEqualTo(chain)
        s.updateMaster(MasterSettings(compRatio = 4.0, eqBassDb = 2.0))
        assertThat(s.master.compRatio).isEqualTo(4.0)
        // file untouched (non-destructive)
        assertThat(take.length()).isEqualTo(44L)
        dir.deleteRecursively()
    }

    @Test
    fun `saveProject overwrites current file and loadProject reports missing`() {
        val dir = tempDir()
        val projects = File(dir, "projects")
        val take = wav(dir, "take-1.wav")
        val take2 = wav(dir, "take-2.wav")
        val s = StudioSession(dir)
        val t1 = s.addTake(take)
        val t2 = s.addTake(take2)
        s.renameTrack(t1.id, "Lead")
        s.updateTrack(t1.id) { it.copy(gainDb = -2.0, chain = EffectChain(listOf(Effect.Limiter(-1.5)))) }
        s.projectName = "My Song"
        val f1 = s.saveProject(projects)
        assertThat(f1.isFile).isTrue()
        assertThat(s.currentProjectFile).isEqualTo(f1)
        val f2 = s.saveProject(projects)
        assertThat(f2).isEqualTo(f1)
        assertThat(projects.listFiles()!!.size).isEqualTo(1)

        // remove one source file then load
        assertThat(File(t2.sourceFile).delete()).isTrue()
        s.clearSession()
        assertThat(s.tracks).isEmpty()
        assertThat(s.projectName).isEqualTo("Untitled")
        val result = s.loadProject(f1)
        assertThat(result.loaded).isEqualTo(1)
        assertThat(result.missing).isEqualTo(1)
        assertThat(s.tracks).hasSize(1)
        assertThat(s.tracks[0].name).isEqualTo("Lead")
        assertThat(s.tracks[0].gainDb).isEqualTo(-2.0)
        assertThat(s.tracks[0].chain).isEqualTo(EffectChain(listOf(Effect.Limiter(-1.5))))
        assertThat(s.projectName).isEqualTo("My Song")
        assertThat(s.selectedId).isEqualTo(s.tracks[0].id)
        dir.deleteRecursively()
    }

    @Test
    fun `select rejects unknown id and clearSession resets`() {
        val dir = tempDir()
        val s = StudioSession(dir)
        val take = wav(dir, "take-1.wav")
        val t = s.addTake(take)
        s.select("nope")
        assertThat(s.selectedId).isNull()
        s.select(t.id)
        assertThat(s.selectedId).isEqualTo(t.id)
        s.updateMaster(MasterSettings(enabled = false))
        s.projectName = "X"
        s.clearSession()
        assertThat(s.tracks).isEmpty()
        assertThat(s.selectedId).isNull()
        assertThat(s.master).isEqualTo(MasterSettings())
        assertThat(s.projectName).isEqualTo("Untitled")
        assertThat(s.currentProjectFile).isNull()
        dir.deleteRecursively()
    }

    @Test
    fun `toProject preserves order and settings`() {
        val dir = tempDir()
        val s = StudioSession(dir)
        s.addTake(wav(dir, "take-2.wav"))
        s.addTake(wav(dir, "take-1.wav"))
        s.projectName = "Ordered"
        val p = s.toProject()
        assertThat(p.name).isEqualTo("Ordered")
        assertThat(p.tracks.map { it.name }).containsExactly("take-2", "take-1").inOrder()
        assertThat(p.tracks).containsExactlyElementsIn(s.tracks).inOrder()
        dir.deleteRecursively()
    }

    @Test
    fun `restore keeps current project file and second save overwrites it`() {
        val dir = tempDir()
        val projects = File(dir, "projects")
        val s = StudioSession(dir)
        s.addTake(wav(dir, "take-1.wav"))
        s.projectName = "Persisted"
        val saved = s.saveProject(projects)
        assertThat(s.currentProjectFile).isEqualTo(saved)

        val s2 = StudioSession(dir)
        s2.restore()
        assertThat(s2.projectName).isEqualTo("Persisted")
        assertThat(s2.currentProjectFile).isEqualTo(saved)
        assertThat(s2.saveProject(projects)).isEqualTo(saved)
        assertThat(projects.listFiles()!!.count { it.name.endsWith(".json") }).isEqualTo(1)
        dir.deleteRecursively()
    }

    @Test
    fun `restore drops current project file when it was deleted`() {
        val dir = tempDir()
        val projects = File(dir, "projects")
        val s = StudioSession(dir)
        s.addTake(wav(dir, "take-1.wav"))
        val saved = s.saveProject(projects)
        assertThat(saved.delete()).isTrue()
        val s2 = StudioSession(dir)
        s2.restore()
        assertThat(s2.currentProjectFile).isNull()
        dir.deleteRecursively()
    }

    @Test
    fun `renameTrack updates saved projects referencing the take`() {
        val dir = tempDir()
        val projects = File(dir, "projects")
        val take = wav(dir, "take-1.wav")
        val s = StudioSession(dir)
        val t = s.addTake(take)
        val p1 = s.saveProject(projects)
        val p2 = File(projects, "copy.json")
        app.opentune.studio.project.ProjectStore.save(
            app.opentune.studio.project.ProjectStore.load(p1).copy(name = "Copy"),
            p2,
        )
        assertThat(s.renameTrack(t.id, "Lead")).isTrue()
        val newPath = s.selectedTrack!!.sourceFile
        assertThat(app.opentune.studio.project.ProjectStore.load(p1).tracks.single().sourceFile).isEqualTo(newPath)
        assertThat(app.opentune.studio.project.ProjectStore.load(p2).tracks.single().sourceFile).isEqualTo(newPath)
        dir.deleteRecursively()
    }

    @Test
    fun `empty takes are detected and removed`() {
        val dir = tempDir()
        val empty = wav(dir, "take-empty.wav") // 44 bytes, no PCM
        val good = File(dir, "take-good.wav")
        app.opentune.studio.audio.core.Dsp.writeWav(good, ShortArray(100) { 1000 }, 44100, 1)
        val s = StudioSession(dir)
        val e = s.addTake(empty)
        val g = s.addTake(good)
        assertThat(StudioSession.isEmptyTake(empty)).isTrue()
        assertThat(StudioSession.isEmptyTake(good)).isFalse()
        assertThat(s.emptyTakeIds()).containsExactly(e.id)
        assertThat(s.removeEmptyTakes()).isEqualTo(1)
        assertThat(s.tracks.map { it.id }).containsExactly(g.id)
        assertThat(empty.exists()).isFalse()
        assertThat(good.exists()).isTrue()
        dir.deleteRecursively()
    }

    @Test
    fun `undo restores gain chain and muted`() {
        val dir = tempDir()
        val s = StudioSession(dir)
        val t = s.addTake(wav(dir, "take-1.wav"))
        val chain = EffectChain(listOf(Effect.Limiter(-2.0)))
        s.updateTrack(t.id) { it.copy(gainDb = -6.0, muted = true, chain = chain) }
        assertThat(s.canUndo).isTrue()
        assertThat(s.undo()).isTrue()
        val restored = s.selectedTrack!!
        assertThat(restored.gainDb).isEqualTo(0.0)
        assertThat(restored.muted).isFalse()
        assertThat(restored.chain).isEqualTo(EffectChain.EMPTY)
        assertThat(s.canRedo).isTrue()
        dir.deleteRecursively()
    }

    @Test
    fun `coalesced slider updates are one undo step`() {
        var now = 1_000L
        val dir = tempDir()
        val s = StudioSession(dir) { now }
        val t = s.addTake(wav(dir, "take-1.wav"))
        s.updateTrack(t.id, coalesceKey = "gain-${t.id}") { it.copy(gainDb = -1.0) }
        now += 100
        s.updateTrack(t.id, coalesceKey = "gain-${t.id}") { it.copy(gainDb = -2.0) }
        now += 299
        s.updateTrack(t.id, coalesceKey = "gain-${t.id}") { it.copy(gainDb = -3.5) }
        assertThat(s.tracks.single().gainDb).isEqualTo(-3.5)
        assertThat(s.undo()).isTrue()
        assertThat(s.tracks.single().gainDb).isEqualTo(0.0)
        assertThat(s.undo()).isTrue()
        assertThat(s.tracks).isEmpty()
        assertThat(s.canUndo).isFalse()

        now = 5_000L
        val again = s.addTake(wav(dir, "take-2.wav"))
        s.updateTrack(again.id, coalesceKey = "gain") { it.copy(gainDb = -1.0) }
        now += 400
        s.updateTrack(again.id, coalesceKey = "gain") { it.copy(gainDb = -8.0) }
        now += 50
        s.updateTrack(again.id, coalesceKey = "gain") { it.copy(gainDb = -9.0) }
        assertThat(s.undo()).isTrue()
        assertThat(s.tracks.single().gainDb).isEqualTo(-1.0)
        assertThat(s.undo()).isTrue()
        assertThat(s.tracks.single().gainDb).isEqualTo(0.0)
        dir.deleteRecursively()
    }

    @Test
    fun `undo and redo master settings`() {
        val dir = tempDir()
        val s = StudioSession(dir)
        s.updateMaster(MasterSettings(compRatio = 4.0, eqBassDb = 2.0))
        var now = 0L
        val coalesced = StudioSession(dir) { now }
        coalesced.updateMaster(MasterSettings(compRatio = 2.0), coalesceKey = "ratio")
        now += 200
        coalesced.updateMaster(MasterSettings(compRatio = 3.0, eqBassDb = 1.0), coalesceKey = "ratio")
        assertThat(coalesced.undo()).isTrue()
        assertThat(coalesced.master).isEqualTo(MasterSettings())
        assertThat(coalesced.canUndo).isFalse()

        s.updateMaster(MasterSettings(compRatio = 8.0))
        assertThat(s.undo()).isTrue()
        assertThat(s.master.compRatio).isEqualTo(4.0)
        assertThat(s.master.eqBassDb).isEqualTo(2.0)
        assertThat(s.canRedo).isTrue()
        assertThat(s.redo()).isTrue()
        assertThat(s.master.compRatio).isEqualTo(8.0)
        assertThat(s.canRedo).isFalse()
        dir.deleteRecursively()
    }

    @Test
    fun `undo delete restores track and file from trash`() {
        val dir = tempDir()
        val take = wav(dir, "take-1.wav")
        take.writeBytes(ByteArray(80) { 1 })
        val outsideDir = tempDir()
        val outside = wav(outsideDir, "outside.wav")
        val s = StudioSession(dir)
        val t = s.addTake(take)
        val outsider = s.addTake(outside)
        assertThat(s.removeTrack(t.id, deleteFile = true)).isTrue()
        assertThat(take.exists()).isFalse()
        val trashed = File(dir, "trash").listFiles()!!.single { it.name.startsWith("${t.id}__") }
        assertThat(trashed.name).isEqualTo("${t.id}__take-1.wav")
        assertThat(trashed.length()).isEqualTo(80L)
        assertThat(s.removeTrack(outsider.id, deleteFile = true)).isTrue()
        assertThat(outside.exists()).isTrue()
        assertThat(s.undo()).isTrue()
        assertThat(s.tracks.map { it.id }).containsExactly(outsider.id)
        assertThat(outside.exists()).isTrue()
        assertThat(s.undo()).isTrue()
        assertThat(s.tracks.map { it.id }).containsExactly(t.id, outsider.id).inOrder()
        assertThat(File(s.tracks[0].sourceFile).absolutePath).isEqualTo(take.absolutePath)
        assertThat(take.isFile).isTrue()
        assertThat(take.readBytes()).isEqualTo(ByteArray(80) { 1 })
        assertThat(File(dir, "trash").listFiles().orEmpty().none { it.isFile }).isTrue()
        assertThat(s.redo()).isTrue()
        assertThat(s.tracks.map { it.id }).containsExactly(outsider.id)
        assertThat(take.exists()).isFalse()
        assertThat(File(dir, "trash").listFiles()!!.any { it.name.startsWith("${t.id}__") }).isTrue()
        outside.delete()
        outsideDir.delete()
        dir.deleteRecursively()
    }

    @Test
    fun `undo rename restores name and renames file back`() {
        val dir = tempDir()
        val take = wav(dir, "take-1.wav")
        val s = StudioSession(dir)
        val t = s.addTake(take)
        assertThat(s.renameTrack(t.id, "Lead Vocal")).isTrue()
        val renamed = File(s.tracks.single().sourceFile)
        assertThat(renamed.name).isEqualTo("Lead Vocal.wav")
        assertThat(take.exists()).isFalse()
        assertThat(s.undo()).isTrue()
        assertThat(s.tracks.single().name).isEqualTo("take-1")
        assertThat(File(s.tracks.single().sourceFile).name).isEqualTo("take-1.wav")
        assertThat(take.exists()).isTrue()
        assertThat(renamed.exists()).isFalse()
        assertThat(s.redo()).isTrue()
        assertThat(s.tracks.single().name).isEqualTo("Lead Vocal")
        assertThat(File(dir, "Lead Vocal.wav").isFile).isTrue()
        assertThat(take.exists()).isFalse()
        dir.deleteRecursively()
    }

    @Test
    fun `redo reapplies undone edit`() {
        val dir = tempDir()
        val s = StudioSession(dir)
        val t = s.addTake(wav(dir, "take-1.wav"))
        s.updateTrack(t.id) { it.copy(pan = -0.4, solo = true) }
        assertThat(s.undo()).isTrue()
        assertThat(s.tracks.single().pan).isEqualTo(0.0)
        assertThat(s.tracks.single().solo).isFalse()
        assertThat(s.canRedo).isTrue()
        assertThat(s.redo()).isTrue()
        assertThat(s.tracks.single().pan).isEqualTo(-0.4)
        assertThat(s.tracks.single().solo).isTrue()
        assertThat(s.canRedo).isFalse()
        s.updateTrack(t.id) { it.copy(pan = 0.2) }
        assertThat(s.canRedo).isFalse()
        assertThat(s.redo()).isFalse()
        dir.deleteRecursively()
    }

    @Test
    fun `loadProject clears canUndo`() {
        val dir = tempDir()
        val projects = File(dir, "projects")
        val s = StudioSession(dir)
        val t = s.addTake(wav(dir, "take-1.wav"))
        s.projectName = "Saved"
        val file = s.saveProject(projects)
        s.updateTrack(t.id) { it.copy(gainDb = -4.0) }
        assertThat(s.canUndo).isTrue()
        val trash = File(dir, "trash")
        trash.mkdirs()
        File(trash, "stale__orphan.wav").writeBytes(byteArrayOf(9))
        s.loadProject(file)
        assertThat(s.canUndo).isFalse()
        assertThat(s.canRedo).isFalse()
        assertThat(s.undo()).isFalse()
        assertThat(s.redo()).isFalse()
        assertThat(!trash.exists() || trash.listFiles().orEmpty().isEmpty()).isTrue()
        assertThat(s.tracks).hasSize(1)
        assertThat(s.tracks[0].gainDb).isEqualTo(0.0)
        assertThat(s.projectName).isEqualTo("Saved")
        dir.deleteRecursively()
    }

    @Test
    fun `restore purges trash`() {
        val dir = tempDir()
        val take = wav(dir, "take-1.wav")
        val s = StudioSession(dir)
        val t = s.addTake(take)
        assertThat(s.removeTrack(t.id)).isTrue()
        assertThat(File(dir, "trash").listFiles()!!.isNotEmpty()).isTrue()
        assertThat(s.canUndo).isTrue()
        val s2 = StudioSession(dir)
        s2.restore()
        val trash = File(dir, "trash")
        assertThat(!trash.exists() || trash.listFiles().orEmpty().isEmpty()).isTrue()
        assertThat(s2.canUndo).isFalse()
        assertThat(s2.canRedo).isFalse()
        assertThat(take.exists()).isFalse()
        dir.deleteRecursively()
    }
}
