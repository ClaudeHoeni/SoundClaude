package de.soundclaude

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Klangbearbeitung ohne Bibliotheken: Tempo erkennen, Länge ändern ohne Tonhöhe, Tonhöhe ändern. Gleiche Rechnung wie engine.js. */
object Dsp {
    /** Tempo in BPM (70–180) aus den ersten 60 s schätzen; null, wenn kein klarer Takt. */
    fun detectBpm(pcm: ShortArray): Int? {
        val hop = 512
        val n = min(pcm.size, 60 * RATE) / hop
        if (n < 200) return null
        // Lautstärke-Anstiege je Block (Einsätze von Schlägen)
        val env = DoubleArray(n)
        var prev = 0.0
        for (b in 0 until n) {
            var e = 0.0
            for (k in b * hop until (b + 1) * hop) e += pcm[k] * pcm[k].toDouble()
            val l = ln(1e-9 + e / hop)
            env[b] = max(0.0, l - prev); prev = l
        }
        val mean = env.average()
        for (b in 0 until n) env[b] -= mean
        val c0 = env.sumOf { it * it } / n
        val fps = RATE.toDouble() / hop
        var best = 0.0; var bestBpm = 0.0; var bestC = 0.0
        for (bpm10 in 700..1800) {
            val lag = fps * 60 / (bpm10 / 10.0)
            val l0 = lag.toInt(); val fr = lag - l0
            var c = 0.0
            for (b in 0 until n - l0 - 1) c += env[b] * (env[b + l0] * (1 - fr) + env[b + l0 + 1] * fr)
            c /= (n - l0)
            val w = c * kotlin.math.exp(-0.5 * (kotlin.math.log2(bpm10 / 1200.0) / 0.9).pow(2)) // leichte Vorliebe um 120
            if (w > best) { best = w; bestBpm = bpm10 / 10.0; bestC = c }
        }
        if (bestC < 0.15 * c0) return null // Ähnlichkeit nach einem Schlag zu schwach: kein klarer Takt
        return bestBpm.roundToInt()
    }

    /** Länge auf factor × verändern, Tonhöhe bleibt (WSOLA: Stücke überlappend neu aneinanderlegen). */
    fun stretch(src: ShortArray, factor: Double): ShortArray {
        if (abs(factor - 1) < 1e-3) return src.copyOf()
        if (src.size < 4096) return resampleTo(src, (src.size * factor).toInt()) // zu kurz für Stücke: einfach umrechnen
        val N = 2048; val hs = N / 2; val ha = hs / factor; val tol = 256
        val outLen = (src.size * factor).toInt()
        val out = FloatArray(outLen + N); val norm = FloatArray(outLen + N)
        val win = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
        fun at(i: Int) = if (i in src.indices) src[i].toFloat() else 0f
        var prevEnd = 0 // Stelle in src, die natürlich auf das letzte Stück folgen würde
        var o = 0; var k = 0
        while (o < outLen) {
            val nominal = (k * ha).toInt()
            var pos = nominal
            if (k > 0) { // Versatz suchen, der am besten an das vorige Stück anschließt
                var bestC = -Double.MAX_VALUE
                for (d in -tol..tol step 2) {
                    val p = nominal + d; if (p < 0) continue
                    var c = 0.0
                    for (j in 0 until hs step 4) c += at(p + j) * at(prevEnd + j)
                    if (c > bestC) { bestC = c; pos = p }
                }
            }
            for (j in 0 until N) { out[o + j] += at(pos + j) * win[j]; norm[o + j] += win[j] }
            prevEnd = pos + hs; o += hs; k++
        }
        return ShortArray(outLen) { (out[it] / max(norm[it], 1e-3f)).roundToInt().coerceIn(-32768, 32767).toShort() }
    }

    /** Linear auf genau n Samples umrechnen (schneller = höher). */
    fun resampleTo(src: ShortArray, n: Int): ShortArray {
        if (n <= 0 || src.isEmpty()) return ShortArray(0)
        val r = src.size.toDouble() / n
        return ShortArray(n) { j ->
            val x = j * r; val i = x.toInt(); val f = x - i
            val a = src[min(i, src.size - 1)]; val b = src[min(i + 1, src.size - 1)]
            (a + (b - a) * f).roundToInt().toShort()
        }
    }

    /** Tempo um tempo (1.0 = gleich, 1.25 = 25 % schneller) und Tonhöhe um semis Halbtöne ändern. */
    fun tempoPitch(src: ShortArray, tempo: Double, semis: Int): ShortArray {
        val q = 2.0.pow(semis / 12.0)
        val shifted = if (semis == 0) src else resampleTo(src, (src.size / q).toInt()) // höher + kürzer
        val target = (src.size / tempo).toInt()
        return stretch(shifted, target.toDouble() / max(1, shifted.size))
    }

    /** Effektivwert (für Tests). */
    fun rms(a: ShortArray) = sqrt(a.sumOf { it * it.toDouble() } / max(1, a.size))
}
