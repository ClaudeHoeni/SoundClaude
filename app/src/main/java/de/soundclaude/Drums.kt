package de.soundclaude

import java.util.Random
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Schlagzeugklänge werden im Code erzeugt, keine Sample-Dateien nötig. */
object Drums {
    val NAMES = listOf("Bassdrum", "Snare", "Hi-Hat zu", "Hi-Hat auf", "Klatschen", "Tom")

    val SOUNDS: List<FloatArray> by lazy { listOf(kick(), snare(), hat(0.06), hat(0.35), clap(), tom()) }

    // Vorzähler: erster Schlag höher
    val CLICK_HI by lazy { buf(0.03) { t -> sin(2 * PI * 1500 * t) * 0.6 * exp(-t * 100) } }
    val CLICK_LO by lazy { buf(0.03) { t -> sin(2 * PI * 1000 * t) * 0.5 * exp(-t * 100) } }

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
        val rows = (if (t.kind == Kind.MELODY) Synth.PRESETS else PRESETS)[name] ?: return
        for (r in t.steps.indices) for (k in 0 until STEPS) t.steps[r][k] = rows.getOrNull(r)?.getOrNull(k) == 'x'
    }
}

/** Melodie-Töne ohne Notenkenntnis: nur Töne der Pentatonik, die passen immer zusammen. */
object Synth {
    val INSTR = listOf("Klavier", "Bass", "Synthesizer", "Glocke")
    private val SCALE = intArrayOf(0, 2, 4, 7, 9) // C D E G A
    private val BASE = doubleArrayOf(261.63, 65.41, 261.63, 523.25)
    private val cache = HashMap<Int, List<FloatArray>>()

    /** Zeile 0 = höchster Ton. */
    fun notes(instr: Int): List<FloatArray> = synchronized(cache) {
        cache.getOrPut(instr) {
            (0 until ROWS).map { r ->
                val idx = ROWS - 1 - r
                tone(instr, BASE[instr] * 2.0.pow((SCALE[idx % 5] + 12 * (idx / 5)) / 12.0))
            }
        }
    }

    private fun tone(instr: Int, f: Double): FloatArray {
        val len = 1.0
        return FloatArray((len * RATE).toInt()) { i ->
            val t = i.toDouble() / RATE
            val w = 2 * PI * f * t
            val v = when (instr) {
                0 -> (sin(w) + 0.5 * sin(2 * w) + 0.25 * sin(3 * w)) * exp(-t * 5) * 0.4
                1 -> (sin(w) + 0.3 * sin(2 * w)) * exp(-t * 4) * 0.8
                2 -> (if (sin(w) >= 0) 1.0 else -1.0) * 0.2 * exp(-t * 3)
                else -> (sin(w) + 0.4 * sin(4.1 * w)) * exp(-t * 6) * 0.4
            }
            // weich ein- und ausblenden, sonst knackt es
            (v * min(1.0, t * 200) * min(1.0, (len - t) * 20)).toFloat()
        }
    }

    val PRESETS = linkedMapOf(
        "Treppe hoch" to listOf("", "", "", "", "", "", "............x...", "........x.......", "....x...........", "x..............."),
        "Bass-Linie" to listOf("", "", "", "", "", "", "", "......x.....x...", "", "x.x.....x.x....."),
        "Kleine Melodie" to listOf("", "", "", "", "....x...........", "..x...x.....x...", "x.......x.......", "..........x.....", "", "..............x."),
        "Leer" to listOf<String>(),
    )
}
