package de.soundclaude

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    @Test fun parse() {
        assertEquals(12, tagBuild("v1.0.12"))
        assertEquals(null, tagBuild("latest"))
        assertEquals(null, tagBuild("v1.0.x"))
    }

    @Test fun newer() {
        assertTrue(isNewer("v1.0.5", 4))
        assertFalse(isNewer("v1.0.4", 4))
        assertFalse(isNewer("kaputt", 4))
    }
}
