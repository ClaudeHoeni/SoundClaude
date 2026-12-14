package de.soundclaude

/** Begleitung auf Knopfdruck: Akkorde + Bass als 4-taktige Melodie-Muster, nur Töne der Tonleiter (wie engine.js). */
object Accomp {
    private val CHORDS = mapOf("C" to intArrayOf(0, 2, 3, 5), "Am" to intArrayOf(4, 5, 7), "G" to intArrayOf(3, 6, 8), "Em" to intArrayOf(2, 3, 7), "Dm" to intArrayOf(1, 4, 6))
    private val ROOT = mapOf("C" to 0, "Am" to 4, "G" to 3, "Em" to 2, "Dm" to 1)
    class Style(val prog: List<String>, val chord: IntArray, val bass: IntArray)
    val STYLES = linkedMapOf(
        "Fröhlich" to Style(listOf("C", "G", "Am", "Em"), intArrayOf(0, 6, 8, 14), intArrayOf(0, 8, 10)),
        "Traurig" to Style(listOf("Am", "Dm", "Em", "Am"), intArrayOf(0, 8), intArrayOf(0, 8)),
        "Ruhig / Ballade" to Style(listOf("C", "Am", "Dm", "G"), intArrayOf(0), intArrayOf(0, 12)),
        "Rockig" to Style(listOf("C", "C", "G", "Am"), intArrayOf(0, 4, 8, 12), intArrayOf(0, 2, 4, 6, 8, 10, 12, 14)),
    )

    /** (Akkorde, Bass) als Zeilen × 64 Kästchen. */
    fun make(style: String): Pair<Array<BooleanArray>, Array<BooleanArray>> {
        val s = STYLES.getValue(style); val len = 4 * STEPS
        val chords = Array(ROWS) { BooleanArray(len) }; val bass = Array(ROWS) { BooleanArray(len) }
        fun row(idx: Int) = ROWS - 1 - idx
        s.prog.forEachIndexed { bar, c ->
            for (k in s.chord) for (idx in CHORDS.getValue(c)) chords[row(idx)][bar * STEPS + k] = true
            for (k in s.bass) bass[row(ROOT.getValue(c) + if (k % 8 == 4) 5 else 0)][bar * STEPS + k] = true
        }
        return chords to bass
    }
}
