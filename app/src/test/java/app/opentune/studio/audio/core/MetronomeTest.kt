package app.opentune.studio.audio.core

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.math.sqrt

class MetronomeTest {

    @Test
    fun beatIntervalMs_roundsAndClamps() {
        assertThat(Metronome.beatIntervalMs(120)).isEqualTo(500L)
        assertThat(Metronome.beatIntervalMs(60)).isEqualTo(1000L)
        assertThat(Metronome.beatIntervalMs(90)).isEqualTo(667L)
        assertThat(Metronome.beatIntervalMs(10)).isEqualTo(Metronome.beatIntervalMs(20))
        assertThat(Metronome.beatIntervalMs(20)).isEqualTo(3000L)
        assertThat(Metronome.beatIntervalMs(1000)).isEqualTo(Metronome.beatIntervalMs(300))
        assertThat(Metronome.beatIntervalMs(300)).isEqualTo(200L)
    }

    @Test
    fun clickCount_barsAndBeats() {
        assertThat(Metronome.clickCount(120, 4, 2)).isEqualTo(8)
        assertThat(Metronome.clickCount(120, 4, 0)).isEqualTo(0)
        assertThat(Metronome.clickCount(120, 4, -3)).isEqualTo(0)
        assertThat(Metronome.clickCount(120, 0, 2)).isEqualTo(2)
        assertThat(Metronome.clickCount(120, 99, 1)).isEqualTo(16)
    }

    @Test
    fun clicks_lengthBeatSpacingAndSilence() {
        val rate = 44100
        val bpm = 120
        val bars = 2
        val beats = Metronome.clickCount(bpm, 4, bars)
        val hop = Metronome.hopSamples(bpm, rate)
        val clickLen = Metronome.clickLengthSamples(rate)
        val pcm = Metronome.clicks(bpm, 4, bars, rate)
        assertThat(pcm.size).isEqualTo((beats - 1) * hop + clickLen)
        assertThat(hop).isEqualTo(22050)
        for (beat in 0 until beats) {
            val onset = beat * hop
            assertThat(rms(pcm, onset, onset + clickLen)).isGreaterThan(1000.0)
            if (beat < beats - 1) {
                val gapStart = onset + clickLen
                val gapEnd = (beat + 1) * hop
                assertThat(rms(pcm, gapStart, gapEnd)).isEqualTo(0.0)
            }
        }
    }

    @Test
    fun accentFirstBeatLouderThanTheNext() {
        val pcm = Metronome.clicks(100, 4, 1, 44100, accentGain = 1f)
        val clickLen = Metronome.clickLengthSamples(44100)
        val hop = Metronome.hopSamples(100, 44100)
        assertThat(rms(pcm, 0, clickLen)).isGreaterThan(rms(pcm, hop, hop + clickLen))
    }

    @Test
    fun barsZeroIsEmpty() {
        assertThat(Metronome.clicks(120, 4, 0, 44100).size).isEqualTo(0)
        assertThat(Metronome.clicks(120, 4, -1, 48000).size).isEqualTo(0)
    }

    @Test
    fun clicksAreDeterministic() {
        val a = Metronome.clicks(128, 4, 2, 44100, accentGain = 0.8f)
        val b = Metronome.clicks(128, 4, 2, 44100, accentGain = 0.8f)
        assertThat(a).isEqualTo(b)
        assertThat(a.size).isGreaterThan(0)
    }

    private fun rms(s: ShortArray, from: Int, to: Int): Double {
        if (to <= from) return 0.0
        var sum = 0.0
        for (i in from until to) sum += s[i].toDouble() * s[i].toDouble()
        return sqrt(sum / (to - from))
    }
}
