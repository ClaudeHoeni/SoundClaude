package de.soundclaude

import java.io.Closeable
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Aufnahme von Spur i: rohes PCM, 16 Bit, mono, RATE Hz. */
fun audioFile(dir: File, i: Int) = File(dir, "spur$i.pcm")

fun toPcm16(f: Float): Short = (f.coerceIn(-1f, 1f) * 32767).toInt().toShort()

/** Mischt alle Spuren blockweise; liest Aufnahmen direkt aus den Dateien (12 Spuren passen nicht in den RAM). */
class Mixer(private val song: Song, dir: File, skip: Int = -1) : Closeable {
    private val files = song.tracks.indices.map { i ->
        val f = audioFile(dir, i)
        if (i != skip && song.tracks[i].kind == Kind.AUDIO && f.exists()) RandomAccessFile(f, "r") else null
    }
    private var buf = ByteArray(0)

    private fun audioLen(i: Int): Long {
        val t = song.tracks[i]
        return files[i]?.let { max(0L, it.length() / 2 - t.cutStart - t.cutEnd) } ?: 0L
    }

    private fun drumStart(t: Track) = (t.startBar * STEPS * song.stepFrames()).toLong()

    fun end(i: Int): Long {
        val t = song.tracks[i]
        return when {
            t.kind == Kind.AUDIO && files[i] != null -> t.start + audioLen(i)
            t.kind == Kind.DRUMS -> drumStart(t) + (t.bars * STEPS * song.stepFrames()).toLong()
            else -> 0L
        }
    }

    fun length(): Long = song.tracks.indices.maxOf { end(it) }

    /** Schreibt `frames` Stereo-Frames ab `pos` nach out (L,R,L,R…), Werte etwa -1..1. */
    fun render(pos: Long, out: FloatArray, frames: Int) {
        out.fill(0f, 0, frames * 2)
        song.tracks.forEachIndexed { i, t ->
            if (t.mute) return@forEachIndexed
            val l = t.vol * min(1f, 1 - t.pan)
            val r = t.vol * min(1f, 1 + t.pan)
            when (t.kind) {
                Kind.AUDIO -> audio(i, t, pos, out, frames, l, r)
                Kind.DRUMS -> drums(t, pos, out, frames, l, r)
                Kind.EMPTY -> {}
            }
        }
    }

    private fun audio(i: Int, t: Track, pos: Long, out: FloatArray, frames: Int, l: Float, r: Float) {
        val f = files[i] ?: return
        val from = max(pos, t.start)
        val to = min(pos + frames, t.start + audioLen(i))
        if (to <= from) return
        val n = (to - from).toInt()
        if (buf.size < n * 2) buf = ByteArray(n * 2)
        f.seek((t.cutStart + from - t.start) * 2)
        f.readFully(buf, 0, n * 2)
        val o = (from - pos).toInt()
        for (k in 0 until n) {
            val s = ((buf[2 * k].toInt() and 0xFF) or (buf[2 * k + 1].toInt() shl 8)) / 32768f
            out[2 * (o + k)] += s * l
            out[2 * (o + k) + 1] += s * r
        }
    }

    private fun drums(t: Track, pos: Long, out: FloatArray, frames: Int, l: Float, r: Float) {
        val sf = song.stepFrames()
        val st = drumStart(t)
        val maxLen = Drums.SOUNDS.maxOf { it.size }
        val k0 = max(0, floor((pos - st - maxLen) / sf).toInt())
        val k1 = min(t.bars * STEPS - 1, floor((pos + frames - 1 - st) / sf).toInt())
        for (k in k0..k1) {
            val at = st + (k * sf).toLong()
            for (d in Drums.SOUNDS.indices) {
                if (!t.steps[d][k % STEPS]) continue
                val s = Drums.SOUNDS[d]
                val a = max(pos, at)
                val b = min(pos + frames, at + s.size)
                for (x in a until b) {
                    val v = s[(x - at).toInt()]
                    val o = (x - pos).toInt()
                    out[2 * o] += v * l
                    out[2 * o + 1] += v * r
                }
            }
        }
    }

    override fun close() = files.forEach { it?.close() }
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
fun exportWav(song: Song, dir: File, out: OutputStream) = Mixer(song, dir).use { m ->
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

/** Lautstärke-Umriss der Aufnahme für die Anzeige (Werte 0..1). */
fun peaks(file: File, buckets: Int): FloatArray {
    val res = FloatArray(buckets)
    val frames = file.length() / 2
    if (frames == 0L) return res
    val b = ByteArray(8192)
    var idx = 0L
    file.inputStream().buffered().use { inp ->
        while (true) {
            val n = inp.read(b)
            if (n <= 0) break
            for (k in 0 until n / 2) {
                val s = abs(((b[2 * k].toInt() and 0xFF) or (b[2 * k + 1].toInt() shl 8)) / 32768f)
                val bi = (idx * buckets / frames).toInt().coerceAtMost(buckets - 1)
                if (s > res[bi]) res[bi] = s
                idx++
            }
        }
    }
    return res
}
