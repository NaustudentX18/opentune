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
}
