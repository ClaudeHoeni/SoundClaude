package de.soundclaude

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Summen → Melodie: Tonhöhe je Sechzehntel erkennen und auf die 10 Töne der Melodie-Zeilen legen (wie engine.js). */
object Hum {
    private val SCALE = intArrayOf(0, 2, 4, 7, 9)
    private val ROW_SEMI = IntArray(ROWS) { r -> val idx = ROWS - 1 - r; SCALE[idx % 5] + 12 * (idx / 5) }

    /** Grundton (YIN, 70–1000 Hz) ab from; null, wenn nicht klar tonal. */
    fun pitchOf(pcm: ShortArray, from: Int, n: Int): Double? {
        val w = min(n, 2048); val maxLag = RATE / 70; val minLag = RATE / 1000
        if (from < 0 || from + w + maxLag > pcm.size || w < maxLag) return null
        val d = DoubleArray(maxLag + 1)
        for (lag in minLag..maxLag) { var s = 0.0; var i = 0; while (i < w - maxLag) { val x = (pcm[from + i] - pcm[from + i + lag]).toDouble(); s += x * x; i += 2 }; d[lag] = s }
        var run = 0.0
        for (lag in 1..maxLag) { if (lag < minLag) { d[lag] = Double.MAX_VALUE; continue }; run += d[lag]; d[lag] = d[lag] * lag / (if (run == 0.0) 1.0 else run) }
        var best = -1
        for (lag in minLag + 1 until maxLag) if (d[lag] < 0.2 && d[lag] <= d[lag + 1]) { best = lag; break }
        if (best < 0) return null
        val a = d[best - 1]; val b = d[best]; val c = d[best + 1]
        val den = 2 * (a - 2 * b + c); val sh = if (den == 0.0) 0.0 else (a - c) / den
        return RATE / (best + if (abs(sh) < 1) sh else 0.0)
    }

    /** grid0 = Index in pcm, an dem Takt 1 beginnt (darf negativ sein); sf = Frames je Sechzehntel. null = nichts Tonales. */
    fun toSteps(pcm: ShortArray, grid0: Long, sf: Double): Array<BooleanArray>? {
        val nSteps = min(MAX_PAT * STEPS, ceil((pcm.size - grid0) / sf).toInt())
        if (nSteps <= 0) return null
        val semis = arrayOfNulls<Double>(nSteps); val energy = DoubleArray(nSteps)
        for (k in 0 until nSteps) {
            val a = floor(grid0 + k * sf).toInt(); val n = floor(sf).toInt()
            var e = 0.0; for (i in max(0, a) until min(pcm.size, a + n)) e += pcm[i] * pcm[i].toDouble()
            energy[k] = sqrt(e / max(1, n))
            semis[k] = pitchOf(pcm, a + n / 4, n)?.let { 12 * ln(it / 261.63) / ln(2.0) }
        }
        val loud = energy.maxOrNull() ?: 0.0
        val voiced = BooleanArray(nSteps) { semis[it] != null && energy[it] > 0.15 * loud }
        val sung = (0 until nSteps).filter { voiced[it] }.map { semis[it]!! }.sorted()
        if (sung.size < 2) return null
        val shift = 12 * ((sung[sung.size / 2] - 9) / 12).roundToInt() // Oktave: Mitte der Melodie in die Mitte des Rasters
        fun rowOf(s: Double) = ROW_SEMI.indices.minByOrNull { abs(ROW_SEMI[it] - (s - shift)) }!!
        val bars = max(1, min(MAX_PAT, 2.0.pow(ceil(ln(ceil(nSteps / STEPS.toDouble())) / ln(2.0))).toInt()))
        val rows = Array(ROWS) { BooleanArray(bars * STEPS) }
        var prev = -1
        for (k in 0 until nSteps) {
            if (!voiced[k]) { prev = -1; continue }
            val r = rowOf(semis[k]!!)
            if (r != prev) rows[r][k] = true // neuer Ton anschlagen; gleicher Ton klingt weiter
            prev = r
        }
        return rows
    }
}
