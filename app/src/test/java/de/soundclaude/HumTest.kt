package de.soundclaude

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

class HumTest {
    @Test fun hummedNotesBecomeRows() {
        val sf = RATE * 60.0 / 100 / 4
        val notes = listOf(Triple(0, 4, -12), Triple(4, 8, -10), Triple(8, 12, -8), Triple(12, 16, -5), Triple(20, 24, -3))
        val pcm = ShortArray(kotlin.math.ceil(32 * sf).toInt())
        for ((a, b, s) in notes) {
            val f = 261.63 * 2.0.pow(s / 12.0)
            for (i in (a * sf).toInt() until (b * sf).toInt() - 200) {
                val t = i.toDouble() / RATE
                pcm[i] = (6000 * (sin(2 * PI * f * t) + 0.5 * sin(4 * PI * f * t) + 0.3 * sin(6 * PI * f * t))).toInt().toShort()
            }
        }
        assertEquals(130.81, Hum.pitchOf(pcm, 1000, 2048)!!, 1.0)
        val rows = Hum.toSteps(pcm, 0, sf)!!
        assertEquals(2 * STEPS, rows[0].size)
        // C D E G A = unterste fünf Zeilen, je ein Anschlag
        assertTrue(rows[9][0]); assertTrue(rows[8][4]); assertTrue(rows[7][8]); assertTrue(rows[6][12]); assertTrue(rows[5][20])
        assertEquals(5, rows.sumOf { r -> r.count { it } })
        assertNull(Hum.toSteps(ShortArray(RATE), 0, sf))
    }
}
