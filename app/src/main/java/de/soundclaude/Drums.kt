package de.soundclaude

import java.util.Random
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Schlagzeugklänge werden im Code erzeugt, keine Sample-Dateien nötig. */
object Drums {
    val NAMES = listOf("Bassdrum", "Snare", "Hi-Hat zu", "Hi-Hat auf", "Klatschen", "Tom")

    val SOUNDS: List<FloatArray> by lazy { listOf(kick(), snare(), hat(0.06), hat(0.35), clap(), tom()) }

    private val rnd = Random(1) // fester Seed: gleicher Klang bei jedem Start
    private fun noise() = rnd.nextDouble() * 2 - 1
    private fun buf(sec: Double, f: (Double) -> Double) = FloatArray((sec * RATE).toInt()) { f(it.toDouble() / RATE).toFloat() }

    private fun kick(): FloatArray {
        var ph = 0.0
        return buf(0.5) { t -> ph += 2 * PI * (50 + 100 * exp(-t * 30)) / RATE; sin(ph) * exp(-t * 8) }
    }

    private fun snare() = buf(0.25) { t -> (noise() * 0.6 + sin(2 * PI * 185 * t) * 0.4) * exp(-t * 18) }

    private fun hat(len: Double): FloatArray {
        var prev = 0.0
        return buf(len) { t -> val n = noise(); val hp = n - prev; prev = n; hp * 0.3 * exp(-t * 4 / len) }
    }

    // drei schnelle Rauschstöße, dann Ausklang
    private fun clap() = buf(0.3) { t -> noise() * 0.6 * (if (t < 0.03) exp(-(t % 0.01) * 300) else exp(-(t - 0.03) * 25)) }

    private fun tom(): FloatArray {
        var ph = 0.0
        return buf(0.4) { t -> ph += 2 * PI * (90 + 60 * exp(-t * 20)) / RATE; sin(ph) * 0.8 * exp(-t * 9) }
    }

    /** Vorlagen: je Zeile ein Instrument (Reihenfolge wie NAMES), x = Schlag. */
    val PRESETS = linkedMapOf(
        "Rock" to listOf("x.......x.x.....", "....x.......x...", "x.x.x.x.x.x.x.x."),
        "Pop / Disco" to listOf("x...x...x...x...", "", "", "..x...x...x...x.", "....x.......x..."),
        "Hip-Hop" to listOf("x......x..x.....", "....x.......x...", "x.x.x.x.x.x.x.x."),
        "Reggae" to listOf("........x.......", "........x.......", "x.x.x.x.x.x.x.x."),
        "Ballade (langsam)" to listOf("x.........x.....", "........x.......", "x...x...x...x..."),
        "Leer" to listOf<String>(),
    )

    fun preset(t: Track, name: String) {
        val rows = PRESETS[name] ?: return
        for (r in t.steps.indices) for (k in 0 until STEPS) t.steps[r][k] = rows.getOrNull(r)?.getOrNull(k) == 'x'
    }
}
