package de.soundclaude

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

class MixerTest {
    private val dir: File = Files.createTempDirectory("sc").toFile()

    /** PCM-Datei mit Werten 0,1,2,… (als 16-Bit-Samples) */
    private fun ramp(i: Int, n: Int) = audioFile(dir, i).outputStream().use { o ->
        for (k in 0 until n) { o.write(k and 0xFF); o.write(k shr 8) }
    }

    @Test fun drumHitsLandOnSteps() {
        val s = Song("t").apply { bpm = 120 }
        s.tracks[0].apply { kind = Kind.DRUMS; vol = 1f; bars = 1; steps[0][4] = true }
        val at = (4 * s.stepFrames()).toLong()
        val out = FloatArray(20)
        Mixer(s, dir).use { m ->
            m.render(at, out, 10)
            for (k in 0 until 10) {
                assertEquals(Drums.SOUNDS[0][k], out[2 * k], 1e-6f)
                assertEquals(Drums.SOUNDS[0][k], out[2 * k + 1], 1e-6f)
            }
            m.render(at - 10, out, 10) // davor: Stille
            assertTrue(out.all { it == 0f })
            assertEquals((STEPS * s.stepFrames()).toLong(), m.length())
        }
    }

    @Test fun audioStartCutPan() {
        ramp(1, 1000)
        val s = Song("t")
        s.tracks[1].apply { kind = Kind.AUDIO; vol = 1f; pan = 1f; start = 100; cutStart = 10; cutEnd = 90 }
        val out = FloatArray(20)
        Mixer(s, dir).use { m ->
            assertEquals(100 + 900L, m.length())
            m.render(100, out, 10)
            assertEquals(0f, out[0], 0f)               // ganz rechts: links stumm
            assertEquals(10 / 32768f, out[1], 1e-7f)   // erstes Sample nach dem Schnitt
            assertEquals(19 / 32768f, out[19], 1e-7f)
        }
    }

    @Test fun muteAndSkip() {
        ramp(0, 100)
        val s = Song("t")
        s.tracks[0].apply { kind = Kind.AUDIO; vol = 1f }
        val out = FloatArray(20)
        Mixer(s, dir, skip = 0).use { assertEquals(0L, it.length()) }
        s.tracks[0].mute = true
        Mixer(s, dir).use { it.render(10, out, 10); assertTrue(out.all { v -> v == 0f }) }
    }

    @Test fun wavHasRightSizes() {
        ramp(0, 500)
        val s = Song("t")
        s.tracks[0].kind = Kind.AUDIO
        val b = ByteArrayOutputStream().also { exportWav(s, dir, it) }.toByteArray()
        assertEquals(44 + 500 * 4, b.size)
        assertEquals("RIFF", String(b, 0, 4))
        assertEquals(500 * 4, java.nio.ByteBuffer.wrap(b, 40, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int)
    }

    @Test fun jsonRoundTrip() {
        val s = Song("Mein Lied").apply { bpm = 90 }
        s.tracks[3].apply { kind = Kind.DRUMS; name = "Beat"; bars = 4; pan = -0.5f }
        Drums.preset(s.tracks[3], "Rock")
        val back = Song.fromJson(JSONObject(s.toJson().toString()))
        assertEquals("Mein Lied", back.name)
        assertEquals(90, back.bpm)
        assertEquals(Kind.DRUMS, back.tracks[3].kind)
        assertEquals(-0.5f, back.tracks[3].pan, 1e-6f)
        assertTrue(back.tracks[3].steps[0][0] && !back.tracks[3].steps[0][1])
    }
}
