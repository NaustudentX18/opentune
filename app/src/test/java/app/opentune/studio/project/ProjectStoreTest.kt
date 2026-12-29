package app.opentune.studio.project

import app.opentune.studio.audio.core.Effect
import app.opentune.studio.audio.core.EffectChain
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ProjectStoreTest {

    private fun tempDir(): File = Files.createTempDirectory("opentune-projtest").toFile()

    @Test
    fun `v3 round-trips every field and effect type`() {
        val dir = tempDir()
        val file = File(dir, "song.json")
        val project = Project(
            name = "Song A",
            sampleRate = 44100,
            master = MasterSettings(
                enabled = true, compThresholdDb = -15.5, compRatio = 3.0, limiterCeilingDb = -0.8,
                eqBassDb = 2.0, eqMidDb = -1.0, eqTrebleDb = 1.5, outputGainDb = 2.5,
            ),
            tracks = listOf(
                ProjectTrack(
                    id = "abc12345", name = "Guitar", sourceFile = "/x/take-1.wav",
                    gainDb = -3.5, pan = 0.4, muted = true, solo = false, imported = true,
                    trimStartMs = 250, trimEndMs = 4200, fadeInMs = 80, fadeOutMs = 140,
                    offsetMs = 500, normalize = true,
                    chain = EffectChain(
                        listOf(
                            Effect.PitchShift(2.0),
                            Effect.TimeStretch(1.25),
                            Effect.Reverb(0.3f, 1.7f),
                            Effect.Compressor(-18.0, 4.0, 8.0, 90.0),
                            Effect.Equalizer(listOf(1.0, 2.0, 3.0), listOf(120.0, 1000.0, 6000.0), listOf(0.7, 0.7, 0.7)),
                            Effect.Limiter(-1.0),
                            Effect.Gain(1.5),
                        )
                    ),
                ),
                ProjectTrack(
                    id = "def67890", name = "Vocal", sourceFile = "/x/import-2.wav",
                    gainDb = 1.0, pan = -0.5, muted = false, solo = true, imported = false,
                    chain = EffectChain(listOf(Effect.Gain(-2.0))),
                ),
            ),
        )
        ProjectStore.save(project, file)
        val loaded = ProjectStore.load(file)
        assertThat(loaded).isEqualTo(project)
        file.delete()
        dir.delete()
    }

    @Test
    fun `v1 legacy project loads with defaults`() {
        val dir = tempDir()
        val file = File(dir, "legacy.json")
        file.writeText(
            """
            {
              "name": "legacy",
              "tracks": [
                {
                  "name": "take1.wav",
                  "sourceFile": "/data/take1.wav",
                  "chain": { "effects": [ { "type": "pitchShift", "semitones": 3.0 }, { "type": "reverb", "wet": 0.2, "decaySeconds": 1.0 } ] }
                }
              ]
            }
            """.trimIndent()
        )
        val loaded = ProjectStore.load(file)
        assertThat(loaded.name).isEqualTo("legacy")
        assertThat(loaded.master).isEqualTo(MasterSettings())
        assertThat(loaded.sampleRate).isEqualTo(44100)
        assertThat(loaded.tracks).hasSize(1)
        val t = loaded.tracks[0]
        assertThat(t.id).isNotEmpty()
        assertThat(t.name).isEqualTo("take1.wav")
        assertThat(t.sourceFile).isEqualTo("/data/take1.wav")
        assertThat(t.gainDb).isEqualTo(0.0)
        assertThat(t.pan).isEqualTo(0.0)
        assertThat(t.muted).isFalse()
        assertThat(t.solo).isFalse()
        assertThat(t.imported).isFalse()
        assertThat(t.chain.effects).containsExactly(Effect.PitchShift(3.0), Effect.Reverb(0.2f, 1.0f)).inOrder()
        file.delete()
        dir.delete()
    }

    @Test
    fun `unknown effects and tracks without sourceFile are skipped`() {
        val dir = tempDir()
        val file = File(dir, "future.json")
        file.writeText(
            """
            {
              "version": 2,
              "name": "future",
              "tracks": [
                { "id": "a", "name": "ok", "sourceFile": "/a.wav", "chain": { "effects": [ { "type": "quantumFlux", "x": 1 }, { "type": "limiter", "ceilingDb": -1.0 } ] } },
                { "id": "b", "name": "nosource" }
              ]
            }
            """.trimIndent()
        )
        val loaded = ProjectStore.load(file)
        assertThat(loaded.tracks).hasSize(1)
        assertThat(loaded.tracks[0].chain.effects).containsExactly(Effect.Limiter(-1.0))
        file.delete()
        dir.delete()
    }

    @Test
    fun `save creates parent directories`() {
        val dir = tempDir()
        val file = File(dir, "nested/deep/song.json")
        ProjectStore.save(Project("x", emptyList()), file)
        assertThat(file.isFile).isTrue()
        assertThat(ProjectStore.load(file).name).isEqualTo("x")
        dir.deleteRecursively()
    }

    @Test
    fun `v2 project loads with v3 edit defaults`() {
        val dir = tempDir()
        val file = File(dir, "v2.json")
        file.writeText(
            """
            {
              "version": 2,
              "name": "old",
              "tracks": [
                { "id": "t1", "name": "Take", "sourceFile": "/a.wav", "gainDb": -1.0, "chain": { "effects": [] } }
              ]
            }
            """.trimIndent()
        )
        val t = ProjectStore.load(file).tracks.single()
        assertThat(t.gainDb).isEqualTo(-1.0)
        assertThat(t.trimStartMs).isEqualTo(0L)
        assertThat(t.trimEndMs).isEqualTo(0L)
        assertThat(t.fadeInMs).isEqualTo(0)
        assertThat(t.fadeOutMs).isEqualTo(0)
        assertThat(t.offsetMs).isEqualTo(0L)
        assertThat(t.normalize).isFalse()
        dir.deleteRecursively()
    }

    @Test
    fun `relinkSource rewrites matching tracks in all projects`() {
        val dir = tempDir()
        val f1 = File(dir, "p1.json")
        val f2 = File(dir, "p2.json")
        val f3 = File(dir, "p3.json")
        val t = ProjectTrack(id = "a", name = "Lead", sourceFile = "/takes/old.wav")
        ProjectStore.save(Project("One", listOf(t)), f1)
        ProjectStore.save(Project("Two", listOf(t, ProjectTrack(id = "b", name = "Bass", sourceFile = "/takes/bass.wav"))), f2)
        ProjectStore.save(Project("Three", listOf(ProjectTrack(id = "c", name = "Other", sourceFile = "/takes/other.wav"))), f3)
        val updated = ProjectStore.relinkSource(dir, "/takes/old.wav", "/takes/new.wav")
        assertThat(updated).isEqualTo(2)
        assertThat(ProjectStore.load(f1).tracks.single().sourceFile).isEqualTo("/takes/new.wav")
        val p2 = ProjectStore.load(f2)
        assertThat(p2.tracks.map { it.sourceFile }).containsExactly("/takes/new.wav", "/takes/bass.wav").inOrder()
        assertThat(ProjectStore.load(f3).tracks.single().sourceFile).isEqualTo("/takes/other.wav")
        dir.deleteRecursively()
    }
}
