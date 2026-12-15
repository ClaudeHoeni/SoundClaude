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

    /** PCM-Datei mit Werten 0,1,2,… (als 16-Bit-Samples) an Spur t hängen */
    private fun ramp(t: Track, n: Int) {
        t.kind = Kind.AUDIO; t.file = "r${t.name}.pcm"
        File(dir, t.file).outputStream().use { o -> for (k in 0 until n) { o.write(k and 0xFF); o.write(k shr 8) } }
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
        val s = Song("t")
        ramp(s.tracks[1], 1000)
        s.tracks[1].apply { vol = 1f; pan = 1f; start = 100; cutStart = 10; cutEnd = 90 }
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
        val s = Song("t")
        ramp(s.tracks[0], 100)
        s.tracks[0].vol = 1f
        val out = FloatArray(20)
        Mixer(s, dir, skip = 0).use { assertEquals(0L, it.length()) }
        s.tracks[0].mute = true
        Mixer(s, dir).use { it.render(10, out, 10); assertTrue(out.all { v -> v == 0f }) }
    }

    @Test fun wavHasRightSizes() {
        val s = Song("t")
        ramp(s.tracks[0], 500)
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

    @Test fun melodyUsesSynthNotes() {
        val s = Song("t").apply { bpm = 120 }
        s.tracks[2].apply { kind = Kind.MELODY; vol = 1f; bars = 1; instr = 1; steps[9][0] = true }
        val out = FloatArray(200)
        Mixer(s, dir).use { it.render(0, out, 100) }
        assertEquals(Synth.notes(1)[9][50], out[100], 1e-6f)
    }

    @Test fun echoRepeatsAfterThreeSteps() {
        val s = Song("t").apply { bpm = 120 }
        s.tracks[0].apply { kind = Kind.DRUMS; vol = 1f; bars = 1; echo = 1f; steps[0][0] = true }
        val delay = (3 * s.stepFrames()).toInt()
        val out = FloatArray(2 * (delay + 10))
        Mixer(s, dir).use { m ->
            assertEquals((STEPS * s.stepFrames()).toLong() + 2 * RATE, m.length()) // Nachklang
            m.render(0, out, delay + 10)
        }
        // Bassdrum klingt nach 0,5 s fast aus; bei delay+5 kommt das Echo von Sample 5 dazu
        val direct = Drums.SOUNDS[0][delay + 5]
        assertEquals(direct + Drums.SOUNDS[0][5], out[2 * (delay + 5)], 1e-5f)
    }

    @Test fun countInClicksBeforeZero() {
        val s = Song("t").apply { bpm = 120 }
        val ci = (STEPS * s.stepFrames()).toLong()
        val out = FloatArray(20)
        Mixer(s, dir, countIn = ci).use { m ->
            m.render(-ci, out, 10)
            assertEquals(Drums.CLICK_HI[3], out[6], 1e-6f)
            m.render(0, out, 10) // ab 0 kein Klick mehr
            assertTrue(out.all { it == 0f })
        }
    }

    @Test fun resampleKeepsDuration() {
        val src = ShortArray(48000) { (it % 100).toShort() }
        assertEquals(RATE, resample(src, 48000).size)
        assertTrue(resample(src, RATE) === src)
    }

    @Test fun oldSongsKeepTheirRecordings() {
        val o = JSONObject("""{"name":"alt","tracks":[{"kind":"AUDIO"},{"kind":"EMPTY"}]}""")
        val s = Song.fromJson(o)
        assertEquals("spur0.pcm", s.tracks[0].file)
        assertEquals("", s.tracks[1].file)
    }

    @Test fun waveformSitsOnSongTimeline() {
        val s = Song("t")
        ramp(s.tracks[0], 1000)
        s.tracks[0].apply { vol = 1f; start = 1000; mute = true } // stumm: trotzdem sichtbar
        ramp(s.tracks[1], 2000)
        val p = trackPeaks(s, dir, 0, 0, 2000, 4)
        assertEquals(0f, p[0], 0f); assertEquals(0f, p[1], 0f) // erste Hälfte: Spur 0 noch still
        assertEquals(999 / 32768f, p[3], 1e-6f)
    }

    @Test fun deletedRangeIsSilentAndSaved() {
        val s = Song("t")
        ramp(s.tracks[0], 1000)
        s.tracks[0].apply { vol = 1f; holes += longArrayOf(100, 200) }
        val out = FloatArray(2000)
        Mixer(s, dir).use { it.render(0, out, 1000) }
        assertEquals(99 / 32768f, out[2 * 99], 1e-7f)
        assertEquals(0f, out[2 * 150], 0f)
        assertEquals(200 / 32768f, out[2 * 200], 1e-7f) // danach unverschoben
        val back = Song.fromJson(JSONObject(s.toJson().toString()))
        assertEquals(200L, back.tracks[0].holes[0][1])
    }

    @Test fun metronomeOnlyLive() {
        val s = Song("t").apply { bpm = 120 }
        val out = FloatArray(20)
        Live.metronome = true
        try {
            Mixer(s, dir, live = true).use { it.render(22050, out, 10) } // 2. Schlag
            assertEquals(Drums.CLICK_LO[0], out[0], 1e-6f)
            Mixer(s, dir).use { it.render(0, out, 10) }                 // Export: kein Klick
            assertTrue(out.all { it == 0f })
        } finally { Live.metronome = false }
    }

    @Test fun silentPlayerSkipsTracks() {
        val s = Song("t")
        ramp(s.tracks[0], 100)
        val out = FloatArray(20)
        Mixer(s, dir, only = NONE).use { it.render(10, out, 10) }
        assertTrue(out.all { it == 0f })
    }

    @Test fun midSideSplit() {
        val l = shortArrayOf(100, 0); val r = shortArrayOf(100, 50)
        assertEquals(100.toShort(), half(l, r, 1)[0]); assertEquals(0.toShort(), half(l, r, -1)[0])
        assertEquals((-25).toShort(), half(l, r, -1)[1])
    }

    @Test fun rippleCutAndGap() {
        val old = ShortArray(100) { (it + 1).toShort() }
        val t = Track("x").apply { start = 1000; holes += longArrayOf(1080, 1090) }
        val (pcm, start, holes) = rippleEdit(old, t, 1010, 1020, true)
        assertEquals(90, pcm.size); assertEquals(21.toShort(), pcm[10]); assertEquals(1000L, start); assertEquals(1070L, holes[0][0])
        val g = rippleEdit(old, t, 1010, 1015, false)
        assertEquals(105, g.first.size); assertEquals(0.toShort(), g.first[10]); assertEquals(11.toShort(), g.first[15]); assertEquals(1085L, g.third[0][0])
        assertEquals(1100L, rippleEdit(old, t, 500, 600, false).second)
    }

    @Test fun bounceMixesSelected() {
        val s = Song("b")
        ramp(s.tracks[0], 50); s.tracks[0].apply { vol = 1f; start = 10 }
        ramp(s.tracks[1], 50); s.tracks[1].apply { vol = 1f; start = 40; mute = true }
        val (pcm, start) = bounce(s, dir, listOf(0, 1))
        assertEquals(10L, start); assertEquals(80, pcm.size)
        assertTrue(kotlin.math.abs(pcm[35] - 40) <= 2) // Spur 0 Sample 35 + Spur 1 Sample 5
    }

    @Test fun gainInRange() {
        val s = Song("g")
        ramp(s.tracks[0], 100); s.tracks[0].apply { vol = 1f; gains += doubleArrayOf(10.0, 20.0, 2.0) }
        val out = FloatArray(60)
        Mixer(s, dir).use { it.render(0, out, 30) }
        assertEquals(2 * 15 / 32768f, out[30], 1e-6f)
        assertEquals(25 / 32768f, out[50], 1e-6f)
        assertEquals(2.0, Song.fromJson(JSONObject(s.toJson().toString())).tracks[0].gains[0][2], 1e-9)
    }

    @Test fun loopRepeats() {
        val s = Song("r")
        ramp(s.tracks[0], 10); s.tracks[0].apply { vol = 1f; start = 5; cutStart = 2; repeat = 3 }
        val out = FloatArray(80)
        Mixer(s, dir).use { m -> assertEquals(5L + 24, m.length()); m.render(0, out, 40) }
        assertEquals(2 / 32768f, out[2 * 5], 1e-7f)   // 1. Durchlauf
        assertEquals(2 / 32768f, out[2 * 13], 1e-7f)  // 2. Durchlauf beginnt wieder bei Sample 2
        assertEquals(9 / 32768f, out[2 * 28], 1e-7f)
        assertEquals(0f, out[2 * 29], 0f)
        assertEquals(24, expandRepeat(ShortArray(10) { it.toShort() }, s.tracks[0]).size)
    }

    /** Konstante Datei (alle Samples = v) an Spur t hängen */
    private fun flat(t: Track, n: Int, v: Int) {
        t.kind = Kind.AUDIO; t.file = "f${t.name}.pcm"
        File(dir, t.file).outputStream().use { o -> repeat(n) { o.write(v and 0xFF); o.write(v shr 8 and 0xFF) } }
    }

    @Test fun fadeInAndOut() {
        val s = Song("f")
        flat(s.tracks[0], 100, 16384); s.tracks[0].apply { vol = 1f; fadeIn = 50; fadeOut = 20 }
        val out = FloatArray(200)
        Mixer(s, dir).use { it.render(0, out, 100) }
        assertEquals(0f, out[0], 1e-6f)
        assertEquals(0.25f, out[2 * 25], 1e-3f)   // halb eingeblendet
        assertEquals(0.5f, out[2 * 60], 1e-3f)    // voll
        assertEquals(0.25f, out[2 * 90], 1e-3f)   // halb ausgeblendet (10 von 20 vor Ende)
    }

    @Test fun normalizeRaisesQuietSongAndLimits() {
        val s = Song("n")
        flat(s.tracks[0], 1000, 328); s.tracks[0].vol = 1f // ~0,01
        Mixer(s, dir).use { m ->
            m.normalize()
            assertEquals(4f, m.master, 1e-6f) // höchstens +12 dB
            val out = FloatArray(20); m.render(500, out, 10)
            assertEquals(0.04f, out[0], 1e-3f)
        }
        assertEquals(0.5f, softLimit(0.5f), 0f)
        assertTrue(softLimit(3f) <= 1f && softLimit(3f) > 0.95f)
        assertTrue(softLimit(-3f) >= -1f)
    }

    @Test fun extraClipsPlayAtTheirPlace() {
        val s = Song("c")
        flat(s.tracks[0], 10, 16384); s.tracks[0].apply { vol = 1f; start = 0 }
        File(dir, "clip.pcm").outputStream().use { o -> repeat(5) { o.write(0); o.write(0x20) } } // 0x2000 = 0,25
        s.tracks[0].clips += Clip("clip.pcm", 20, repeat = 2)
        val out = FloatArray(80)
        Mixer(s, dir).use { m ->
            assertEquals(30L, m.length())
            assertEquals(0L to 30L, m.span(0))
            m.render(0, out, 40)
        }
        assertEquals(0.5f, out[2 * 5], 1e-3f)
        assertEquals(0f, out[2 * 15], 0f)
        assertEquals(0.25f, out[2 * 22], 1e-3f)
        assertEquals(0.25f, out[2 * 28], 1e-3f) // zweiter Durchlauf
        assertEquals(0f, out[2 * 31], 0f)
        val j = Song.fromJson(s.toJson())
        assertEquals(listOf("f.pcm".let { s.tracks[0].file }, "clip.pcm"), j.tracks[0].files())
        assertEquals(2, j.tracks[0].clips[0].repeat)
    }

    @Test fun rangeEqAndFadeRamp() {
        fun run(f: Double, bass: Double, treb: Double): Pair<Double, Double> {
            val s = Song("q")
            s.tracks[0].apply { kind = Kind.AUDIO; file = "eq.pcm"; vol = 1f; eqs += doubleArrayOf(RATE.toDouble(), 3.0 * RATE, bass, treb) }
            writePcm(File(dir, "eq.pcm"), ShortArray(4 * RATE) { (8000 * kotlin.math.sin(2 * Math.PI * f * it / RATE)).toInt().toShort() })
            val out = FloatArray(8 * RATE)
            Mixer(s, dir).use { m -> var p = 0; while (p < 4 * RATE) { val n = minOf(4096, 4 * RATE - p); val b = FloatArray(2 * n); m.render(p.toLong(), b, n); System.arraycopy(b, 0, out, 2 * p, 2 * n); p += n } }
            fun rms(a: Int, b: Int) = kotlin.math.sqrt((a until b).sumOf { out[2 * it].toDouble() * out[2 * it] } / (b - a))
            val before = rms(RATE / 5, RATE * 4 / 5)
            return rms(RATE * 3 / 2, RATE * 5 / 2) / before to rms(RATE * 16 / 5, RATE * 19 / 5) / before
        }
        val (lowCut, after1) = run(80.0, -12.0, 0.0); assertTrue("$lowCut", lowCut < 0.5); assertEquals(1.0, after1, 0.03)
        val (hiCut, _) = run(8000.0, 0.0, -12.0); assertTrue("$hiCut", hiCut < 0.55)
        val (untouched, _) = run(80.0, 0.0, -12.0); assertEquals(1.0, untouched, 0.1)

        val s = Song("g")
        flat(s.tracks[0], 3000, 16384); s.tracks[0].apply { vol = 1f; gains += doubleArrayOf(1000.0, 2000.0, 0.0, 1.0) }
        val o = FloatArray(6000); Mixer(s, dir).use { it.render(0, o, 3000) }
        assertEquals(0f, o[2 * 1000], 1e-3f); assertEquals(0.25f, o[2 * 1500], 1e-3f); assertEquals(0.5f, o[2 * 2500], 1e-3f)
        assertEquals(4, Song.fromJson(s.toJson()).tracks[0].gains[0].size)
    }

    @Test fun echoOnlyInRange() {
        val s = Song("e").apply { bpm = 100 }
        val d = (3 * s.stepFrames()).toInt()
        File(dir, "klick.pcm").outputStream().use { o -> for (k in 0 until 4 * RATE) { val v = if (k in RATE until RATE + 100) 16384 else 0; o.write(v and 0xFF); o.write(v shr 8 and 0xFF) } }
        s.tracks[0].apply { kind = Kind.AUDIO; file = "klick.pcm"; vol = 1f; fxr += doubleArrayOf(RATE - 1000.0, RATE + 2000.0, 1.0, 0.5) }
        val n = RATE + 50 + 2 * d + 10; val out = FloatArray(2 * n)
        Mixer(s, dir).use { m -> var p = 0; while (p < n) { val c = minOf(4096, n - p); val b = FloatArray(2 * c); m.render(p.toLong(), b, c); System.arraycopy(b, 0, out, 2 * p, 2 * c); p += c } }
        assertEquals(0.25f, out[2 * (RATE + 50 + d)], 0.01f)
        assertEquals(0.1125f, out[2 * (RATE + 50 + 2 * d)], 0.01f)
        assertEquals(1, Song.fromJson(s.toJson()).tracks[0].fxr.size)
        // alle Effekte: wirken im Bereich, davor nichts, keine ungültigen Werte
        for (type in 2..6) {
            val t = Song("f").apply { bpm = 100 }; t.tracks[0].apply { kind = Kind.AUDIO; file = "klick.pcm"; vol = 1f; fxr += doubleArrayOf(0.5 * RATE, 2.0 * RATE, type.toDouble(), 0.8) }
            val o = FloatArray(2 * 3 * RATE); Mixer(t, dir).use { m -> var p = 0; while (p < 3 * RATE) { val c = minOf(4096, 3 * RATE - p); val b = FloatArray(2 * c); m.render(p.toLong(), b, c); System.arraycopy(b, 0, o, 2 * p, 2 * c); p += c } }
            assertTrue("$type", o.none { it.isNaN() })
            assertEquals(0f, o[2 * (RATE / 4)], 0f)
        }
    }
}
