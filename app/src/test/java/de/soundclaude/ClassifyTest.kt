package de.soundclaude

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

class ClassifyTest {
    private val silent = ShortArray(RATE * 3)
    @Test fun byName() {
        assertEquals("Drums & Percussion", Classify.classify("Kick_Hard.wav", silent).first)
        assertEquals("Loops", Classify.classify("Acid line 124 BPM - Am.wav", silent).first)
        assertEquals("Nature", Classify.classify("Regen am Fenster.mp3", silent).first)
        assertEquals("SFX", Classify.classify("Tür knarrt.mp3", silent).first)
        assertEquals(listOf("124 BPM", "Am"), Classify.nameTags("Acid line 124 BPM - Am.wav"))
    }
    @Test fun bySound() {
        val r = java.util.Random(1)
        val hit = ShortArray(RATE / 2) { (30000 * (r.nextDouble() * 2 - 1) * exp(-it / 800.0)).toInt().toShort() }
        assertEquals("Drums & Percussion", Classify.classify("aufnahme17.wav", hit).first)
        val tone = ShortArray(RATE * 2) { (10000 * sin(2 * PI * 220 * it / RATE)).toInt().toShort() }
        assertEquals("Instruments", Classify.classify("aufnahme18.wav", tone).first)
        val noise = ShortArray(RATE * 3) { (3000 * (r.nextDouble() * 2 - 1)).toInt().toShort() }
        assertEquals("SFX", Classify.classify("aufnahme19.wav", noise).first)
        assertEquals("Ambient", Classify.classify("aufnahme20.wav", ShortArray(RATE * 10) { 1000 }).first)
    }
}
