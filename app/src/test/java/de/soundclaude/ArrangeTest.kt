package de.soundclaude

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToLong

class ArrangeTest {
    @Test fun buildsSectionsWithoutTouchingOriginal() {
        val s = Song("Test").apply { bpm = 100 }
        val bar = STEPS * s.stepFrames()
        s.tracks[0].apply { kind = Kind.DRUMS; bars = 1 }
        s.tracks[1].apply { kind = Kind.MELODY; name = "Bass"; instr = 1; bars = 2 }
        s.tracks[2].apply { kind = Kind.AUDIO; name = "Gesang"; file = "g"; start = 5000 }
        s.tracks[3].apply { kind = Kind.MELODY; name = "Akkorde" }
        s.tracks[4].apply { kind = Kind.AUDIO; name = "Loop"; file = "l" }
        val lens = mapOf(2 to (20 * bar).roundToLong(), 4 to (2 * bar).roundToLong())
        val (a, plan) = Arrange.arrange(s) { lens[it] ?: 0L }
        assertEquals(8, plan.size); assertEquals(52, plan.last().to)
        assertEquals(1, s.tracks[0].bars); assertEquals(5000L, s.tracks[2].start)
        assertEquals(52, a.tracks[0].bars); assertEquals(2, a.tracks[0].holes.size)
        assertEquals((4 * bar).roundToLong(), a.tracks[2].start); assertEquals(1, a.tracks[2].repeat)
        assertEquals(26, a.tracks[4].repeat)
        assertTrue(a.tracks[3].fadeIn > 0); assertEquals(3, a.tracks[3].gains.size)
        assertEquals(listOf("drums", "bass", "lead", "harmony", "texture"), (0..4).map { Arrange.roleOf(s.tracks[it]) })
    }
}
