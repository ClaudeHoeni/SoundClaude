package de.soundclaude

import java.io.Closeable
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Aufnahmen: rohes PCM, 16 Bit, mono, RATE Hz. */
fun audioFile(dir: File, t: Track) = File(dir, t.file)

fun toPcm16(f: Float): Short = (f.coerceIn(-1f, 1f) * 32767).toInt().toShort()

const val ALL = -1
const val NONE = -2

/** Mischt alle Spuren blockweise; liest Aufnahmen direkt aus den Dateien (12 Spuren passen nicht in den RAM).
 *  countIn > 0: Vorzähler-Klicks im Bereich [-countIn, 0). */
class Mixer(private val song: Song, private val dir: File, skip: Int = -1, private val countIn: Long = 0, private val only: Int = ALL,
            private val live: Boolean = false) : Closeable {
    private val files = song.tracks.mapIndexed { i, t ->
        val f = audioFile(dir, t)
        if (i != skip && t.kind == Kind.AUDIO && t.file.isNotEmpty() && f.exists()) RandomAccessFile(f, "r") else null
    }
    private val clipFiles = song.tracks.mapIndexed { i, t -> // Zusatz-Clips (null = Datei fehlt)
        if (i != skip && t.kind == Kind.AUDIO) t.clips.map { c -> File(dir, c.file).takeIf { it.exists() }?.let { RandomAccessFile(it, "r") } } else emptyList()
    }
    private fun clipLen(i: Int, k: Int): Long { val c = song.tracks[i].clips[k]; return clipFiles[i][k]?.let { max(0L, it.length() / 2 - c.cutStart - c.cutEnd) } ?: 0L }
    /** Anfang und Ende jedes Clips (in Frames ab Songanfang). */
    fun clipRanges(i: Int) = song.tracks[i].clips.indices.map { k -> val c = song.tracks[i].clips[k]; c.start to c.start + clipLen(i, k) * max(1, c.repeat) }

    private val fx = song.tracks.map { lazy { TrackFx(song.stepFrames()) } } // nur anlegen, wenn Effekt an
    private var buf = ByteArray(0)
    private var tmp = FloatArray(0)

    private fun loopLen(i: Int): Long {
        val t = song.tracks[i]
        return files[i]?.let { max(0L, it.length() / 2 - t.cutStart - t.cutEnd) } ?: 0L
    }

    /** Gesamtlänge; bei Loops (repeat > 1) wird der Clip so oft hintereinander gespielt. */
    private fun audioLen(i: Int) = loopLen(i) * max(1, song.tracks[i].repeat)

    fun drumStart(t: Track) = (t.startBar * STEPS * song.stepFrames()).toLong()

    var master = 1f      // Gesamtlautstärke (Export: Lautstärke-Ausgleich)
    var limit = false    // weicher Begrenzer, damit nichts übersteuert

    /** Bereich, in dem die Spur klingt (ohne Nachhall) – für Ein-/Ausblenden. */
    fun span(i: Int): Pair<Long, Long> {
        val t = song.tracks[i]
        if (t.kind == Kind.AUDIO) {
            val r = (if (files[i] != null) listOf(t.start to t.start + audioLen(i)) else emptyList()) + clipRanges(i)
            return if (r.isEmpty()) 0L to 0L else r.minOf { it.first } to r.maxOf { it.second }
        }
        return drumStart(t) to drumStart(t) + (t.bars * STEPS * song.stepFrames()).toLong()
    }

    fun end(i: Int): Long {
        val t = song.tracks[i]
        val e = when {
            t.kind == Kind.AUDIO && (files[i] != null || t.clips.isNotEmpty()) -> span(i).second
            t.kind == Kind.DRUMS || t.kind == Kind.MELODY -> drumStart(t) + (t.bars * STEPS * song.stepFrames()).toLong()
            else -> return 0L
        }
        return if (t.echo > 0f || t.hall > 0f) e + 2 * RATE else e // Nachklang der Effekte
    }

    fun length(): Long = song.tracks.indices.maxOf { end(it) }

    /** Schreibt `frames` Stereo-Frames ab `pos` nach out (L,R,L,R…), Werte etwa -1..1. */
    fun render(pos: Long, out: FloatArray, frames: Int) {
        out.fill(0f, 0, frames * 2)
        if (tmp.size < frames * 2) tmp = FloatArray(frames * 2)
        song.tracks.forEachIndexed { i, t ->
            if (t.kind == Kind.EMPTY || (only != ALL && i != only) || (t.mute && only == ALL)) return@forEachIndexed
            tmp.fill(0f, 0, frames * 2)
            if (t.kind == Kind.AUDIO) audio(i, t, pos, tmp, frames) else pattern(t, pos, tmp, frames)
            for (h in t.holes) { // vor den Effekten: Echo/Hall von davor klingt natürlich aus
                val a = max(pos, h[0]); val b = min(pos + frames, h[1])
                if (a < b) tmp.fill(0f, ((a - pos) * 2).toInt(), ((b - pos) * 2).toInt())
            }
            for (g in t.gains) { // Bereich lauter/leiser; mit 4. Wert: Verlauf (Ein-/Ausblenden)
                val a = max(pos, g[0].toLong()); val b = min(pos + frames, g[1].toLong())
                for (x in a until b) {
                    val f = (if (g.size < 4) g[2] else g[2] + (g[3] - g[2]) * (x - g[0]) / max(1.0, g[1] - g[0])).toFloat()
                    tmp[((x - pos) * 2).toInt()] *= f; tmp[((x - pos) * 2).toInt() + 1] *= f
                }
            }
            t.eqs.forEachIndexed { n, q -> eq(i, n, q, pos, frames) } // Höhen/Tiefen im Bereich
            t.fxr.forEachIndexed { n, q -> rangeFx(i, n, q, pos, frames) } // Effekt nur im Bereich
            if (t.fadeIn > 0 || t.fadeOut > 0) fade(i, t, pos, frames)
            if (t.echo > 0f || t.hall > 0f) fx[i].value.process(t, tmp, frames)
            val l = t.vol * min(1f, 1 - t.pan)
            val r = t.vol * min(1f, 1 + t.pan)
            for (k in 0 until frames) { out[2 * k] += tmp[2 * k] * l; out[2 * k + 1] += tmp[2 * k + 1] * r }
        }
        val metro = live && Live.metronome // Metronom nur beim Hören, nie im Export
        if (pos < 0 || metro) clicks(pos, out, frames, metro)
        if (master != 1f || limit) for (k in 0 until frames * 2) out[k] = if (limit) softLimit(out[k] * master) else out[k] * master
    }

    private class EqState { var at = -1L; val lo = DoubleArray(2); val hi = DoubleArray(2) }
    private val eqState = HashMap<String, EqState>()

    /** Höhen/Tiefen für [a, b, Tiefen dB, Höhen dB]: Bänder per einpoligem Filter, 10 ms Übergang, Filter läuft 2048 Samples vorher an (wie engine.js). */
    private fun eq(i: Int, n: Int, q: DoubleArray, pos: Long, frames: Int) {
        val a0 = q[0].toLong(); val b0 = q[1].toLong()
        val from = max(pos, a0 - 2048); val to = min(pos + frames, b0 + 441); if (from >= to) return
        var s = eqState["$i|$n"]; if (s == null || s.at != from) s = EqState() // nach einem Sprung neu anlaufen
        val kL = 1 - kotlin.math.exp(-2 * Math.PI * 200 / RATE); val kH = 1 - kotlin.math.exp(-2 * Math.PI * 3000 / RATE)
        val gB = Math.pow(10.0, q[2] / 20) - 1; val gT = Math.pow(10.0, q[3] / 20) - 1
        for (x in from until to) {
            val w = when { x < a0 -> 0.0; x < a0 + 441 -> (x - a0) / 441.0; x < b0 -> 1.0; else -> max(0.0, 1 - (x - b0) / 441.0) }
            for (c in 0..1) {
                val k = (2 * (x - pos)).toInt() + c; val v = tmp[k].toDouble()
                s.lo[c] += (v - s.lo[c]) * kL; s.hi[c] += (v - s.hi[c]) * kH
                if (w > 0) tmp[k] = (v + w * (gB * s.lo[c] + gT * (v - s.hi[c]))).toFloat()
            }
        }
        s.at = to; eqState["$i|$n"] = s
    }

    private class FxState(d: Int) {
        var at = -1L; val buf = FloatArray(2 * d); var p = 0
        val combs = intArrayOf(1116, 1188, 1277, 1356).map { FloatArray(it) }; val ci = IntArray(4)
        val aps = intArrayOf(556, 441).map { FloatArray(it) }; val ai = IntArray(2)
        val lp = DoubleArray(2); val hp = DoubleArray(2); val hold = FloatArray(2)
    }
    private val fxState = HashMap<String, FxState>()

    /** Effekt nur im Bereich [a, b, Art, Stärke]: 1 Echo, 2 Hall, 3 Telefon, 4 Verzerrung, 5 Roboter, 6 Tremolo (wie engine.js). */
    private fun rangeFx(i: Int, n: Int, q: DoubleArray, pos: Long, frames: Int) {
        val d = max(2, (3 * song.stepFrames()).toInt()); val a0 = q[0].toLong(); val b0 = q[1].toLong(); val type = q[2].toInt(); val amt = q[3]
        val tail = when (type) { 1 -> 14L * d; 2 -> 2L * RATE; else -> 0L }; val pre = if (type == 3) 2048 else 0
        val from = max(pos, a0 - pre); val to = min(pos + frames, b0 + tail + 441); if (from >= to) return
        var s = fxState["$i|$n"]; if (s == null || s.at != from) s = FxState(d) // nach einem Sprung neu
        val kLp = 1 - kotlin.math.exp(-2 * Math.PI * 3400 / RATE); val kHp = 1 - kotlin.math.exp(-2 * Math.PI * 300 / RATE)
        val drive = 1 + amt * 12; val step = 1 + Math.round(amt * 10).toInt(); val levels = Math.pow(2.0, Math.round(8 - amt * 5).toDouble())
        for (x in from until to) {
            val w = if (x < a0 || x >= b0) 0.0 else minOf(1.0, (x - a0) / 441.0, (b0 - x) / 441.0) // weicher Rand
            val k0 = (2 * (x - pos)).toInt()
            when (type) {
                1 -> { for (c in 0..1) { val k = k0 + c; val e = s.buf[s.p + c]; s.buf[s.p + c] = (tmp[k] * w + e * 0.45).toFloat(); tmp[k] += (e * amt).toFloat() }
                    s.p = (s.p + 2) % s.buf.size }
                2 -> { val xin = (tmp[k0] + tmp[k0 + 1]) * 0.5f * w.toFloat(); var y = 0f
                    for (c in 0..3) { val b = s.combs[c]; val v = b[s.ci[c]]; b[s.ci[c]] = xin + v * 0.84f; s.ci[c] = (s.ci[c] + 1) % b.size; y += v }
                    y *= 0.25f
                    for (a in 0..1) { val b = s.aps[a]; val v = b[s.ai[a]]; b[s.ai[a]] = y + v * 0.5f; s.ai[a] = (s.ai[a] + 1) % b.size; y = v - y }
                    tmp[k0] += (y * amt * 1.5).toFloat(); tmp[k0 + 1] += (y * amt * 1.5).toFloat() }
                else -> for (c in 0..1) {
                    val k = k0 + c; val v = tmp[k].toDouble()
                    val y = when (type) {
                        3 -> { s.lp[c] += (v - s.lp[c]) * kLp; s.hp[c] += (s.lp[c] - s.hp[c]) * kHp; (s.lp[c] - s.hp[c]) * (1 + amt * 1.5) } // Telefon: nur Mitten
                        4 -> kotlin.math.tanh(v * drive) / kotlin.math.tanh(0.3 * drive) * 0.3 // Verzerrung
                        5 -> { if ((x - a0) % step == 0L) s.hold[c] = (Math.round(v * levels) / levels).toFloat(); s.hold[c].toDouble() } // Roboter
                        6 -> v * (1 - amt * 0.5 * (1 + kotlin.math.sin(2 * Math.PI * 6 * x / RATE))) // Tremolo 6 Hz
                        else -> v
                    }
                    if (w > 0) tmp[k] = (v + (y - v) * w).toFloat()
                }
            }
        }
        s.at = to; fxState["$i|$n"] = s
    }

    private fun fade(i: Int, t: Track, pos: Long, frames: Int) {
        val (s, e) = span(i)
        for (k in 0 until frames) {
            val x = pos + k
            var g = 1f
            if (t.fadeIn > 0 && x < s + t.fadeIn) g = ((x - s).toFloat() / t.fadeIn).coerceIn(0f, 1f)
            if (t.fadeOut > 0 && x > e - t.fadeOut) g = min(g, ((e - x).toFloat() / t.fadeOut).coerceIn(0f, 1f))
            tmp[2 * k] *= g; tmp[2 * k + 1] *= g
        }
    }

    /** Für den Export: Verstärkung, damit der Song etwa gleich laut klingt (Ziel-Effektivwert, höchstens +12 dB). */
    fun normalize() {
        val len = length(); if (len <= 0) return
        master = 1f; limit = false
        val n = 8192; val f = FloatArray(n * 2); var sum = 0.0; var peak = 0f; var p = 0L
        while (p < len) {
            val c = min(n.toLong(), len - p).toInt(); render(p, f, c)
            for (k in 0 until c * 2) { sum += f[k] * f[k]; peak = max(peak, abs(f[k])) }
            p += c
        }
        val rms = sqrt(sum / (len * 2)).toFloat()
        if (rms < 1e-5f) return
        master = min(TARGET_RMS / rms, 4f); limit = true
    }

    /** Klicks auf jedem Schlag: im Vorzähler (< 0) immer, danach nur mit Metronom. */
    private fun clicks(pos: Long, out: FloatArray, frames: Int, metro: Boolean) {
        val beat = 4 * song.stepFrames()
        var b = max(0L, floor((pos - Drums.CLICK_HI.size) / beat).toLong()) // Schlag-Nr. ab Songbeginn
        if (pos < 0) b = -(countIn / beat).toLong().coerceAtLeast(0)
        while (true) {
            val at = (b * beat).toLong()
            if (at >= pos + frames || (!metro && at >= 0)) break
            if (at >= -countIn) add(if (Math.floorMod(b, 4L) == 0L) Drums.CLICK_HI else Drums.CLICK_LO, at, pos, out, frames)
            b++
        }
    }

    /** Klang s ab Frame `at` mono in out einmischen, soweit er in den Block fällt. */
    private fun add(s: FloatArray, at: Long, pos: Long, out: FloatArray, frames: Int) {
        val a = max(pos, at)
        val b = min(pos + frames, at + s.size)
        for (x in a until b) {
            val v = s[(x - at).toInt()]
            val o = (x - pos).toInt()
            out[2 * o] += v
            out[2 * o + 1] += v
        }
    }

    private fun audio(i: Int, t: Track, pos: Long, out: FloatArray, frames: Int) {
        files[i]?.let { read(it, t.start, t.cutStart, loopLen(i), t.repeat, pos, out, frames) }
        t.clips.forEachIndexed { k, c -> clipFiles[i][k]?.let { read(it, c.start, c.cutStart, clipLen(i, k), c.repeat, pos, out, frames) } }
    }

    /** Einen Clip (ggf. als Loop) in den Block [pos, pos+frames) mischen. */
    private fun read(f: RandomAccessFile, start: Long, cutStart: Long, loop: Long, repeat: Int, pos: Long, out: FloatArray, frames: Int) {
        if (loop <= 0) return
        val to = min(pos + frames, start + loop * max(1, repeat))
        var x = max(pos, start)
        while (x < to) { // stückweise je Loop-Durchlauf lesen
            val inLoop = (x - start) % loop
            val n = min(to - x, loop - inLoop).toInt()
            if (buf.size < n * 2) buf = ByteArray(n * 2)
            f.seek((cutStart + inLoop) * 2)
            f.readFully(buf, 0, n * 2)
            val o = (x - pos).toInt()
            for (k in 0 until n) {
                val s = ((buf[2 * k].toInt() and 0xFF) or (buf[2 * k + 1].toInt() shl 8)) / 32768f
                out[2 * (o + k)] += s
                out[2 * (o + k) + 1] += s
            }
            x += n
        }
    }

    private fun pattern(t: Track, pos: Long, out: FloatArray, frames: Int) {
        val sf = song.stepFrames()
        val st = drumStart(t)
        val sounds = t.sounds(dir)
        val maxLen = sounds.maxOf { it.size }
        val k0 = max(0, floor((pos - st - maxLen) / sf).toInt())
        val k1 = min(t.bars * STEPS - 1, floor((pos + frames - 1 - st) / sf).toInt())
        for (k in k0..k1) {
            val at = st + (k * sf).toLong()
            for (d in 0 until t.rows()) if (t.steps[d][k % t.steps[d].size]) add(sounds[d], at, pos, out, frames)
        }
    }

    override fun close() { files.forEach { it?.close() }; clipFiles.forEach { l -> l.forEach { it?.close() } } }
}

/** Echo (im Takt: 3 Sechzehntel) und Hall (einfacher Schroeder-Hall) einer Spur; hält Zustand zwischen Blöcken. */
private class TrackFx(stepFrames: Double) {
    private val echo = FloatArray(max(2, (3 * stepFrames).toInt() * 2))
    private var ep = 0
    private val combs = intArrayOf(1116, 1188, 1277, 1356).map { FloatArray(it) }
    private val ci = IntArray(4)
    private val aps = intArrayOf(556, 441).map { FloatArray(it) }
    private val ai = IntArray(2)

    fun process(t: Track, b: FloatArray, n: Int) {
        if (t.echo > 0f) for (k in 0 until n) {
            for (c in 0..1) {
                val d = echo[ep + c]
                echo[ep + c] = b[2 * k + c] + d * 0.45f
                b[2 * k + c] += d * t.echo
            }
            ep = (ep + 2) % echo.size
        }
        if (t.hall > 0f) for (k in 0 until n) {
            val x = (b[2 * k] + b[2 * k + 1]) * 0.5f
            var s = 0f
            for (c in 0..3) {
                val d = combs[c]; val y = d[ci[c]]
                d[ci[c]] = x + y * 0.82f
                ci[c] = (ci[c] + 1) % d.size
                s += y
            }
            s *= 0.25f
            for (a in 0..1) {
                val d = aps[a]; val y = d[ai[a]]
                d[ai[a]] = s + y * 0.5f
                ai[a] = (ai[a] + 1) % d.size
                s = y - s
            }
            b[2 * k] += s * t.hall
            b[2 * k + 1] += s * t.hall
        }
    }
}

/** Linear auf RATE umrechnen (für importierte Dateien mit 48 kHz usw.). */
fun writePcm(f: File, s: ShortArray) = f.outputStream().buffered().use { o -> for (v in s) { o.write(v.toInt()); o.write(v.toInt() shr 8) } }

/** (a + sign·b) / 2: sign 1 = Mitte (meist Gesang), -1 = Seiten (Begleitung, Raum). */
fun half(a: ShortArray, b: ShortArray, sign: Int) = ShortArray(min(a.size, b.size)) { ((a[it] + sign * b[it]) / 2).toShort() }

fun resample(src: ShortArray, from: Int): ShortArray {
    if (from == RATE || src.isEmpty()) return src
    val n = (src.size.toLong() * RATE / from).toInt()
    return ShortArray(n) { j ->
        val x = j.toDouble() * from / RATE
        val k = x.toInt()
        val f = x - k
        if (k + 1 < src.size) (src[k] * (1 - f) + src[k + 1] * f).toInt().toShort() else src[min(k, src.size - 1)]
    }
}

fun wavHeader(frames: Long, channels: Int = 2): ByteArray {
    val data = frames * channels * 2
    val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    b.put("RIFF".toByteArray()).putInt((36 + data).toInt()).put("WAVE".toByteArray())
    b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(channels.toShort()).putInt(RATE)
        .putInt(RATE * channels * 2).putShort((channels * 2).toShort()).putShort(16)
    b.put("data".toByteArray()).putInt(data.toInt())
    return b.array()
}

/** Ganzen Song als Stereo-WAV (16 Bit) schreiben. */
fun exportWav(song: Song, dir: File, out: OutputStream, normalize: Boolean = false) = Mixer(song, dir).use { m ->
    if (normalize) m.normalize()
    val len = m.length()
    out.write(wavHeader(len))
    val n = 4096
    val f = FloatArray(n * 2)
    val bb = ByteArray(n * 4)
    var p = 0L
    while (p < len) {
        val c = min(n.toLong(), len - p).toInt()
        m.render(p, f, c)
        for (k in 0 until c * 2) {
            val v = toPcm16(f[k]).toInt()
            bb[2 * k] = v.toByte(); bb[2 * k + 1] = (v shr 8).toByte()
        }
        out.write(bb, 0, c * 4)
        p += c
    }
}

/** Wellenform von Spur i auf der Zeitachse des ganzen Songs (0..len), Werte 0..1; auch stumme Spuren. */
fun trackPeaks(song: Song, dir: File, i: Int, from: Long, len: Long, buckets: Int): FloatArray {
    val res = FloatArray(buckets)
    if (len <= 0) return res
    Mixer(song, dir, only = i).use { m ->
        val n = 4096
        val f = FloatArray(n * 2)
        var p = 0L
        while (p < len) {
            val c = min(n.toLong(), len - p).toInt()
            m.render(from + p, f, c)
            for (k in 0 until c) {
                val v = max(abs(f[2 * k]), abs(f[2 * k + 1]))
                val b = ((p + k) * buckets / len).toInt().coerceAtMost(buckets - 1)
                if (v > res[b]) res[b] = v
            }
            p += c
        }
    }
    return res
}

fun readPcm(f: File): ShortArray {
    val b = f.readBytes()
    return ShortArray(b.size / 2) { ((b[2 * it].toInt() and 0xFF) or (b[2 * it + 1].toInt() shl 8)).toShort() }
}

/** Wie web/engine.js rippleEdit: "cut" entfernt [a,b) (Rest rückt vor), "gap" fügt b-a Stille bei a ein (Rest rückt nach hinten).
 *  old = ganze Datei der Spur; Ergebnis: neue Datei ohne Schnitte, neuer Start, verschobene Löschbereiche. */
fun rippleEdit(old: ShortArray, t: Track, a: Long, b: Long, cut: Boolean): Triple<ShortArray, Long, List<LongArray>> {
    val s = t.start; val l = max(0L, old.size - t.cutStart - t.cutEnd); val d = b - a
    val aud = old.copyOfRange(t.cutStart.toInt(), (t.cutStart + l).toInt())
    val holes = ArrayList<LongArray>()
    if (cut) {
        val keep = (a - s).coerceIn(0, l).toInt(); val from = (b - s).coerceIn(0, l).toInt()
        val pcm = aud.copyOfRange(0, keep) + aud.copyOfRange(from, l.toInt())
        val start = if (s >= b) s - d else if (s > a) a else s
        for (h in t.holes) when {
            h[1] <= a -> holes += h.clone()
            h[0] >= b -> holes += longArrayOf(h[0] - d, h[1] - d)
            else -> { if (h[0] < a) holes += longArrayOf(h[0], a); if (h[1] > b) holes += longArrayOf(a, h[1] - d) }
        }
        return Triple(pcm, start, holes)
    }
    val (pcm, start) = when {
        a <= s -> aud to s + d
        a >= s + l -> aud to s
        else -> (aud.copyOfRange(0, (a - s).toInt()) + ShortArray(d.toInt()) + aud.copyOfRange((a - s).toInt(), l.toInt())) to s
    }
    for (h in t.holes) when {
        h[1] <= a -> holes += h.clone()
        h[0] >= a -> holes += longArrayOf(h[0] + d, h[1] + d)
        else -> { holes += longArrayOf(h[0], a); holes += longArrayOf(a + d, h[1] + d) }
    }
    return Triple(pcm, start, holes)
}

/** Spuren idx zu einer Mono-Aufnahme mischen (Lautstärke, Effekte, Löschbereiche eingerechnet). Rückgabe (pcm, start). */
fun bounce(song: Song, dir: File, idx: List<Int>): Pair<ShortArray, Long> {
    val tmp = Song.fromJson(song.toJson())
    tmp.tracks.forEachIndexed { i, t -> if (i !in idx) t.kind = Kind.EMPTY else t.mute = false }
    return Mixer(tmp, dir).use { m ->
        val a = max(0L, idx.minOf { i -> tmp.tracks[i].let { t -> if (t.kind == Kind.AUDIO) t.start else m.drumStart(t) } })
        val n = max(0L, idx.maxOf { m.end(it) } - a).toInt()
        val out = ShortArray(n); val f = FloatArray(8192 * 2); var p = 0
        while (p < n) {
            val c = min(8192, n - p); m.render(a + p, f, c)
            for (k in 0 until c) out[p + k] = toPcm16((f[2 * k] + f[2 * k + 1]) / 2)
            p += c
        }
        out to a
    }
}

/** Loop zu einer Datei ausrollen (für Schnitte): hörbarer Teil repeat-mal hintereinander. */
fun expandRepeat(old: ShortArray, t: Track): ShortArray {
    val l = max(0L, old.size - t.cutStart - t.cutEnd).toInt(); val n = max(1, t.repeat)
    val out = ShortArray(l * n)
    for (r in 0 until n) System.arraycopy(old, t.cutStart.toInt(), out, r * l, l)
    return out
}

const val TARGET_RMS = 0.15f // etwa -16 dBFS – laut wie übliche Musik, mit Luft für Spitzen

/** Weicher Begrenzer: bis 0,8 unverändert, darüber sanft gegen 1 – nie Übersteuern. */
fun softLimit(x: Float): Float { val a = abs(x); return if (a <= 0.8f) x else Math.copySign(0.8f + 0.2f * kotlin.math.tanh((a - 0.8f) / 0.2f), x) }

/** Effekte für „Effekt nur in diesem Bereich“ (Index = Art), wie engine.js. */
val FX_NAMES = listOf("", "🔁 Echo", "🏛 Hall (Raumklang)", "📞 Telefon / altes Radio", "🎸 Verzerrung", "🤖 Roboter", "〰 Tremolo (Wabern)")
