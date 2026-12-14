package de.soundclaude

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

class DspTest {
    private val rnd = java.util.Random(1)

    private fun click(bpm: Int): ShortArray {
        val a = IntArray(20 * RATE) { ((rnd.nextDouble() - .5) * 400).toInt() }
        val p = RATE * 60.0 / bpm
        var b = 0
        while (b * p < a.size) { for (k in 0 until 2000) { val i = (b * p).toInt() + k; if (i < a.size) a[i] += (12000 * exp(-k / 300.0) * sin(k * 0.3)).toInt() }; b++ }
        return ShortArray(a.size) { a[it].coerceIn(-32768, 32767).toShort() }
    }

    private fun freq(a: ShortArray): Double { var z = 0; for (i in 1 until a.size) if ((a[i - 1] < 0) != (a[i] < 0)) z++; return z / 2.0 / (a.size.toDouble() / RATE) }

    private val sine = ShortArray(2 * RATE) { (10000 * sin(2 * PI * 440 * it / RATE)).toInt().toShort() }

    @Test fun detectsTempo() {
        for (bpm in listOf(75, 96, 140)) { val d = Dsp.detectBpm(click(bpm)); assertTrue("$bpm -> $d", d != null && abs(d - bpm) <= 1) }
        assertNull(Dsp.detectBpm(ShortArray(10 * RATE) { ((rnd.nextDouble() - .5) * 8000).toInt().toShort() }))
    }

    @Test fun stretchKeepsPitch() {
        val st = Dsp.stretch(sine, 1.5)
        assertEquals(3 * RATE, st.size)
        assertEquals(440.0, freq(st), 5.0)
        assertEquals(Dsp.rms(sine), Dsp.rms(st), Dsp.rms(sine) * 0.1)
    }

    @Test fun pitchAndTempo() {
        val up = Dsp.tempoPitch(sine, 1.0, 12)
        assertEquals(sine.size.toDouble(), up.size.toDouble(), 10.0)
        assertEquals(880.0, freq(up), 10.0)
        val tp = Dsp.tempoPitch(sine, 1.25, -3)
        assertEquals(sine.size / 1.25, tp.size.toDouble(), 10.0)
    }
}
