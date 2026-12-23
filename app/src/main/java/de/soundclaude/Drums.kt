package de.soundclaude

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.exp
import kotlin.math.ln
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
        t.steps = Array(ROWS) { r -> BooleanArray(STEPS) { k -> rows.getOrNull(r)?.getOrNull(k) == 'x' } }
    }
}

/** Melodie-Töne ohne Notenkenntnis: nur Töne der Pentatonik, die passen immer zusammen. */
object Synth {
    // 0–3 wie bisher, dazu neue; gleiche Rechnung wie engine.js (Zupf-Saiten-Modell, FM, Teiltöne, Filter-Hüllkurven)
    val INSTR = listOf("Klavier", "Bass", "Synthesizer", "Glocke", "Gitarre", "E-Piano", "Orgel", "Streicher", "Flöte", "Marimba", "Harfe", "Trompete")
    private val BASE = doubleArrayOf(261.63, 65.41, 261.63, 523.25, 130.81, 261.63, 261.63, 261.63, 523.25, 261.63, 261.63, 261.63)
    val SCALES = linkedMapOf("Dur-Pentatonik" to intArrayOf(0, 2, 4, 7, 9), "Moll-Pentatonik" to intArrayOf(0, 3, 5, 7, 10),
        "Dur" to intArrayOf(0, 2, 4, 5, 7, 9, 11), "Moll" to intArrayOf(0, 2, 3, 5, 7, 8, 10), "Blues" to intArrayOf(0, 3, 5, 6, 7, 10))
    private val cache = HashMap<String, List<FloatArray>>()
    private const val TWO_PI = 2 * PI

    /** Die 10 Töne, Zeile 0 = höchster; mit den Klang-Einstellungen der Spur. */
    fun notes(instr: Int, c: ToneCfg = ToneCfg()): List<FloatArray> = synchronized(cache) {
        cache.getOrPut("$instr|${c.key()}") {
            val sc = SCALES[c.scale] ?: SCALES.values.first()
            (0 until ROWS).map { r ->
                val idx = ROWS - 1 - r
                val a = tone(instr, BASE[instr.coerceIn(0, BASE.size - 1)] * 2.0.pow(c.oct + (sc[idx % sc.size] + 12 * (idx / sc.size)) / 12.0), max(0.1, c.len / 10.0))
                if (c.attack > 0) { val n = (c.attack / 1000.0 * RATE).toInt(); for (i in 0 until min(n, a.size)) a[i] *= i.toFloat() / n }
                if (c.bright < 100) { // einpoliger Tiefpass: 0 → ca. 300 Hz, 99 → fast offen
                    val fc = 300 * 2.0.pow(c.bright / 100.0 * 6); val k = 1 - exp(-TWO_PI * fc / RATE)
                    var y = 0.0; var pin = 0.0; var pout = 1e-9
                    for (i in a.indices) { pin = max(pin, abs(a[i].toDouble())); y += (a[i] - y) * k; a[i] = y.toFloat(); pout = max(pout, abs(y)) }
                    val g = min(3.0, pin / pout).toFloat(); for (i in a.indices) a[i] *= g // Lautstärke ungefähr halten
                }
                a
            }
        }
    }

    private val sampleCache = HashMap<String, List<FloatArray>>()

    /** Echtes Instrument: aufgenommener Einzelton (Grundton root Hz) für jede Zeile höher/tiefer abgespielt (wie engine.js). */
    fun sampled(file: java.io.File, root: Double, c: ToneCfg): List<FloatArray> = sampledMulti(listOf(file to root), c)

    /** Eigenes Instrument aus mehreren Einzeltönen: jede Zeile nimmt den Ton mit dem nächsten Grundton (wie engine.js). */
    fun sampledMulti(list: List<Pair<java.io.File, Double>>, c: ToneCfg): List<FloatArray> = synchronized(sampleCache) {
        sampleCache.getOrPut(list.joinToString(",") { "${it.first.name}@${it.second}" } + "|" + c.key()) {
            val srcs = list.map { readPcm(it.first) to (if (it.second > 0) it.second else 261.63) }; val sc = SCALES[c.scale] ?: SCALES.values.first()
            (0 until ROWS).map { r ->
                val idx = ROWS - 1 - r
                val f = 261.63 * 2.0.pow(c.oct + (sc[idx % sc.size] + 12 * (idx / sc.size)) / 12.0)
                val (src, root) = srcs.minBy { abs(ln(f / max(20.0, it.second))) }
                val ratio = f / max(20.0, root)
                val n = max(1, min(src.size / ratio, c.len / 10.0 * RATE).toInt())
                val a = FloatArray(n) { j -> val x = j * ratio; val i = x.toInt(); val fr = x - i
                    ((src.getOrElse(i) { 0 } * (1 - fr) + src.getOrElse(i + 1) { 0 } * fr) / 32768).toFloat() }
                if (c.attack > 0) { val m = (c.attack / 1000.0 * RATE).roundToInt(); for (i in 0 until min(m, n)) a[i] *= i.toFloat() / m }
                if (c.bright < 100) { val fc = 300 * 2.0.pow(c.bright / 100.0 * 6); val q = 1 - exp(-TWO_PI * fc / RATE); var y = 0.0; for (i in 0 until n) { y += (a[i] - y) * q; a[i] = y.toFloat() } }
                var peak = 1e-9; for (x in a) peak = max(peak, abs(x.toDouble()))
                val fade = min(n, (0.05 * RATE).roundToInt())
                for (i in 0 until n) a[i] = (a[i] / peak * 0.45 * min(1.0, i.toDouble() / RATE * 400) * min(1.0, (n - i).toDouble() / fade)).toFloat()
                a
            }
        }
    }

    /** Notenname zu einer Frequenz, z. B. 261.6 → „C4“ (international: B = H). */
    fun noteName(f: Double): String {
        val n = kotlin.math.round(12 * ln(max(20.0, f) / 440) / ln(2.0) + 69).toInt()
        return listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")[(n % 12 + 12) % 12] + (Math.floorDiv(n, 12) - 1)
    }

    /** Grundton aus dem Namen („Flügel Cis4“), sonst aus dem Klang; sonst C4 (wie engine.js). */
    fun rootOf(name: String, pcm: ShortArray): Double {
        val base = name.substringAfterLast('/').substringBeforeLast('.')
        Regex("(?:^|[^A-Za-z])([A-G])(is|es|#|b)?(\\d)(?!\\d)").find(base)?.let { m ->
            val semi = mapOf('C' to 0, 'D' to 2, 'E' to 4, 'F' to 5, 'G' to 7, 'A' to 9, 'B' to 11)[m.groupValues[1][0]]!! +
                when (m.groupValues[2]) { "is", "#" -> 1; "" -> 0; else -> -1 }
            return 440 * 2.0.pow((12 * (m.groupValues[3].toInt() + 1) + semi - 69) / 12.0)
        }
        for (at in doubleArrayOf(0.1, 0.25, 0.5)) Hum.pitchOf(pcm, (at * RATE).toInt(), 2048)?.let { return it }
        return 261.63
    }

    /** Zupfsaite (Karplus-Strong) mit Allpass für den Bruchteil der Länge – stimmt genau. */
    private fun pluck(f: Double, n: Int, decay: Double, soft: Double, rnd: () -> Double): DoubleArray {
        val p = RATE / f; val len = max(2, (p - 0.5).toInt()); val frac = p - 0.5 - len; val c = (1 - frac) / (1 + frac)
        val line = DoubleArray(len); var lp = 0.0
        for (k in 0 until len) { lp += (rnd() - lp) * soft; line[k] = lp }
        val out = DoubleArray(n); var k = 0; var prev = 0.0; var ax = 0.0; var ay = 0.0
        for (i in 0 until n) {
            val x = line[k]; out[i] = x
            val avg = decay * 0.5 * (x + prev); prev = x
            val ap = c * avg + ax - c * ay; ax = avg; ay = ap; line[k] = ap; k = (k + 1) % len
        }
        return out
    }

    private fun tone(instr: Int, f: Double, len: Double): FloatArray {
        val n = (len * RATE).roundToInt(); var v = DoubleArray(n)
        var seed = 12345 + (f * 10).roundToInt()
        val rnd = { seed = (seed * 1103515245 + 12345) and 0x7fffffff; seed / 0x7fffffff.toDouble() * 2 - 1 }
        fun harm(ph: Double, maxN: Int, amp: (Int) -> Double): Double { var s = 0.0; var h = 1; while (h <= maxN && h * f < 16000) { s += sin(h * ph) * amp(h); h++ }; return s }
        var ph = 0.0; var gain = 0.45
        when (instr) {
            1 -> { v = pluck(f, n, 0.998, 0.25, rnd); gain = 0.6 } // Bass: weich gezupft
            4 -> v = pluck(f, n, 0.996, 0.7, rnd)                 // Gitarre
            10 -> v = pluck(f, n, 0.999, 0.45, rnd)               // Harfe
            else -> for (i in 0 until n) {
                val t = i.toDouble() / RATE
                v[i] = when (instr) {
                    0 -> { var s = 0.0; for (h in 1..8) { val fh = f * h * sqrt(1 + 0.0004 * h * h); if (fh > 16000) break; s += sin(TWO_PI * fh * t) * exp(-t * (2 + h * 1.3)) / h.toDouble().pow(1.1) }
                        s + if (i < 220) rnd() * 0.25 * (1 - i / 220.0) else 0.0 }
                    2 -> { ph += TWO_PI * f / RATE; val fc = 500 + 5000 * exp(-t * 7); harm(ph, 40) { h -> 1.0 / h / (1 + (h * f / fc).pow(2)) } * exp(-t * 1.5) }
                    3 -> { val w = TWO_PI * f * t; sin(w + 2 * exp(-t * 3) * sin(3.5 * w)) * exp(-t * 2.5) }
                    5 -> { val w = TWO_PI * f * t; (sin(w + (1.4 * exp(-t * 8) + 0.25) * sin(w)) + 0.15 * sin(14 * w) * exp(-t * 30)) * exp(-t * 2.2) }
                    6 -> { ph += TWO_PI * f * (1 + 0.003 * sin(TWO_PI * 6 * t)) / RATE
                        (sin(ph) + 0.7 * sin(2 * ph) + 0.5 * sin(3 * ph) + 0.35 * sin(4 * ph) + 0.22 * sin(6 * ph) + 0.18 * sin(8 * ph)) * min(1.0, t * 80) }
                    7 -> { val vib = 1 + 0.004 * sin(TWO_PI * 5.5 * t) * min(1.0, t * 4); var s = 0.0
                        for (d in doubleArrayOf(-0.0035, 0.0, 0.0035)) { val p = TWO_PI * f * (1 + d) * t * vib; var h = 1; while (h <= 14 && h * f < 12000) { s += sin(h * p) / h / (1 + (h * f / 2500).pow(2)); h++ } }
                        s * min(1.0, t / 0.18) }
                    8 -> { ph += TWO_PI * f * (1 + 0.005 * sin(TWO_PI * 5 * t) * min(1.0, t * 3)) / RATE
                        (sin(ph) + 0.25 * sin(2 * ph) + 0.08 * sin(3 * ph) + rnd() * 0.06) * min(1.0, t / 0.07) }
                    9 -> { val w = TWO_PI * f * t
                        sin(w) * exp(-t * 3.5) + 0.35 * sin(3.93 * w) * exp(-t * 10) + 0.12 * sin(9.2 * w) * exp(-t * 25) + if (i < 90) rnd() * 0.2 * (1 - i / 90.0) else 0.0 }
                    else -> { ph += TWO_PI * f * (1 + 0.003 * sin(TWO_PI * 5.5 * t) * min(1.0, t * 2)) / RATE // 11 Trompete
                        val env = min(1.0, t / 0.04); val fc = 600 + 3500 * env
                        harm(ph, 30) { h -> 1.0 / h.toDouble().pow(0.8) / (1 + (h * f / fc).pow(2)) } * env }
                }
            }
        }
        var peak = 1e-9; for (x in v) peak = max(peak, abs(x))
        return FloatArray(n) { i -> (v[i] / peak * gain * min(1.0, i.toDouble() / RATE * 200) * min(1.0, (n - i).toDouble() / RATE * 20)).toFloat() }
    }

    val PRESETS = linkedMapOf(
        "Treppe hoch" to listOf("", "", "", "", "", "", "............x...", "........x.......", "....x...........", "x..............."),
        "Bass-Linie" to listOf("", "", "", "", "", "", "", "......x.....x...", "", "x.x.....x.x....."),
        "Kleine Melodie" to listOf("", "", "", "", "....x...........", "..x...x.....x...", "x.......x.......", "..........x.....", "", "..............x."),
        "Leer" to listOf<String>(),
    )
}
