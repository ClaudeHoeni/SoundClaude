package de.soundclaude

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SynthTest {
    private fun i16(a: FloatArray) = ShortArray(a.size) { (a[it] * 32767).toInt().toShort() }

    @Test fun allInstrumentsSoundAndAreInTune() {
        for (k in Synth.INSTR.indices) {
            val ns = Synth.notes(k)
            assertEquals(ROWS, ns.size)
            for (a in ns) { assertFalse(Synth.INSTR[k], a.any { it.isNaN() }); assertTrue(Synth.INSTR[k], a.maxOf { kotlin.math.abs(it) } in 0.3f..0.65f) }
        }
        assertEquals(130.81, Hum.pitchOf(i16(Synth.notes(4)[9]), 3000, 2048)!!, 1.0)   // Gitarre (Zupfsaite) stimmt
        assertEquals(261.63, Hum.pitchOf(i16(Synth.notes(5)[9]), 3000, 2048)!!, 1.0)   // E-Piano
    }

    @Test fun toneSettingsChangeSound() {
        val c = ToneCfg(oct = 1, scale = "Moll", len = 20, attack = 100, bright = 30)
        val a = Synth.notes(0, c)[9]
        assertEquals(2 * RATE, a.size)
        assertEquals(523.25, Hum.pitchOf(i16(a), 20000, 2048)!!, 3.0) // eine Oktave höher
        assertTrue(kotlin.math.abs(a[10]) < 0.01f)                    // weicher Anschlag
        val t = Song.fromJson(Song("x").also { it.tracks[0].tone = c }.toJson()).tracks[0]
        assertEquals(c, t.tone)
    }

    @Test fun addAndRemoveBars() {
        val t = Track("m"); t.steps[0][0] = true; t.steps[1][5] = true
        assertTrue(t.addBar(0)); assertEquals(2, t.patBars()); assertTrue(t.steps[0][0]); assertFalse(t.steps[0][16])
        assertTrue(t.removeBar(0)); assertEquals(1, t.patBars()); assertFalse(t.steps[0][0])
        assertFalse(t.removeBar(0))
    }

    @Test fun realInstrumentFromLibrarySample() {
        val dir = java.nio.file.Files.createTempDirectory("smp").toFile()
        val src = ShortArray(RATE) { (9000 * kotlin.math.sin(2 * Math.PI * 220 * it / RATE) * kotlin.math.exp(-it.toDouble() / RATE * 2)).toInt().toShort() }
        writePcm(java.io.File(dir, "smp.pcm"), src)
        assertEquals(277.18, Synth.rootOf("Instruments/Flügel Cis4.mp3", src), 0.01)
        assertEquals(220.0, Synth.rootOf("Instruments/Xylophon 3.mp3", src), 1.0)
        val t = Track("m").apply { kind = Kind.MELODY; sample = "smp.pcm"; sampleRoot = 220.0 }
        val ns = t.sounds(dir)
        assertEquals(261.63, Hum.pitchOf(i16(ns[9]), 3000, 2048)!!, 1.0)
        assertEquals(listOf("smp.pcm"), t.files())
        val j = Song.fromJson(Song("x").also { it.tracks[0].apply { kind = Kind.MELODY; sample = "smp.pcm"; sampleName = "Flügel"; sampleRoot = 220.0 } }.toJson()).tracks[0]
        assertEquals("🎻 Flügel", j.instrName())
    }
}
