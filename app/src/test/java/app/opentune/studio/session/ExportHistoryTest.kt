package app.opentune.studio.session

import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File

class ExportHistoryTest {

    @Before
    fun setUp() = ExportHistory.clear()

    @After
    fun tearDown() = ExportHistory.clear()

    @Test
    fun `add puts newest first and caps at MAX_ENTRIES`() {
        for (i in 0 until ExportHistory.MAX_ENTRIES + 5) {
            ExportHistory.add(File("/tmp/export-$i.m4a"), "audio/mp4")
        }
        assertThat(ExportHistory.entries).hasSize(ExportHistory.MAX_ENTRIES)
        assertThat(ExportHistory.entries.first().file.name).isEqualTo("export-${ExportHistory.MAX_ENTRIES + 4}.m4a")
    }

    @Test
    fun `addAll keeps input order from the front`() {
        ExportHistory.add(File("/tmp/old.wav"), "audio/wav")
        ExportHistory.addAll(
            listOf(
                File("/tmp/a.wav") to "audio/wav",
                File("/tmp/b.wav") to "audio/wav",
            )
        )
        assertThat(ExportHistory.entries.map { it.file.name }).containsExactly("a.wav", "b.wav", "old.wav").inOrder()
    }
}
