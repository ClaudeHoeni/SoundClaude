package de.soundclaude

import android.annotation.SuppressLint
import android.content.Context
import android.media.MediaExtractor
import android.net.Uri
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import java.io.File
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min

private fun track(channels: Int, bytes: Int, mode: Int) = AudioTrack.Builder()
    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
    .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
        .setChannelMask(if (channels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO).build())
    .setBufferSizeInBytes(bytes).setTransferMode(mode).build()

/** Spielt den Mix ab; Spur `skip` bleibt stumm (die wird gerade neu aufgenommen). */
/** Live-Schalter, die laufende Wiedergabe sofort beachtet. */
object Live { @Volatile var metronome = false }

/** silent: Spuren nicht abspielen (nur Vorzähler/Metronom), z. B. bei reiner Mikrofon-Aufnahme. */
class Player(private val song: Song, private val dir: File, private val skip: Int = -1, private val countIn: Long = 0,
             private val silent: Boolean = false, private val only: Int = ALL) {
    @Volatile var pos = 0L
        private set
    @Volatile private var lag = 0L // Frames, die im Puffer liegen und noch nicht zu hören sind
    @Volatile private var stopped = false
    private var th: Thread? = null

    /** Position, die gerade aus dem Lautsprecher kommt (kann bei Schleife kurz negativ sein). */
    fun heard() = pos - lag

    fun start(from: Long, loop: Boolean = false, onEnd: () -> Unit) {
        pos = from
        th = thread {
            val mixer = Mixer(song, dir, skip, countIn, only = if (silent) NONE else only, live = true)
            val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            val bytes = max(min, 16384)
            lag = bytes / 4L
            val at = track(2, bytes, AudioTrack.MODE_STREAM)
            val n = 2048
            val f = FloatArray(n * 2)
            val s = ShortArray(n * 2)
            var p = from
            try {
                at.play()
                while (!stopped) {
                    // Länge jedes Mal neu: Schlagzeug-Raster kann sich beim Anhören ändern
                    val len = mixer.length()
                    if (p >= len) { if (loop && len > 0) p = 0 else break }
                    val c = min(n.toLong(), len - p).toInt()
                    mixer.render(p, f, c)
                    for (k in 0 until c * 2) s[k] = toPcm16(f[k])
                    at.write(s, 0, c * 2)
                    p += c
                    pos = p
                }
            } finally {
                at.release(); mixer.close()
            }
            if (!stopped) onEnd()
        }
    }

    fun stop() { stopped = true; th?.join(2000) }
}

/** Nimmt Mikrofon als rohes PCM (mono, 16 Bit) in `out` auf. */
@SuppressLint("MissingPermission") // Berechtigung prüft MainActivity vorher
/** Nimmt mono auf: vom Mikrofon oder (capture != null, Android 10+) den Ton, den andere Apps gerade abspielen. */
class Recorder(private val out: File, private val capture: android.media.projection.MediaProjection? = null) {
    val fromPhone get() = capture != null
    @Volatile var frames = 0L
        private set
    @Volatile private var stopped = false
    private var th: Thread? = null
    // shortcut: Quelle MIC hat je nach Handy Rauschfilter; bei dumpfem Klang UNPROCESSED testen
    private val size = max(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), 16384)
    private val rec = if (capture != null && android.os.Build.VERSION.SDK_INT >= 29)
        AudioRecord.Builder()
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
            .setBufferSizeInBytes(size)
            .setAudioPlaybackCaptureConfig(android.media.AudioPlaybackCaptureConfiguration.Builder(capture)
                .addMatchingUsage(android.media.AudioAttributes.USAGE_MEDIA).addMatchingUsage(android.media.AudioAttributes.USAGE_GAME)
                .addMatchingUsage(android.media.AudioAttributes.USAGE_UNKNOWN)
                .excludeUid(android.os.Process.myUid()) // eigenes Mitspielen/Vorzählen nicht mit aufnehmen
                .build())
            .build()
    else AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)

    init {
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); capture?.stop(); error(if (capture != null) "Handy-Ton-Aufnahme nicht verfügbar" else "Mikrofon nicht verfügbar") }
    }

    fun start() {
        rec.startRecording()
        th = thread {
            val b = ByteArray(4096)
            try {
                out.outputStream().buffered().use { o ->
                    while (!stopped) {
                        val n = rec.read(b, 0, b.size)
                        if (n > 0) { o.write(b, 0, n); frames += n / 2 }
                    }
                }
            } finally { rec.stop(); rec.release(); capture?.stop() }
        }
    }

    fun stop() { stopped = true; th?.join() }
}

/** Einzelnen Klang kurz anspielen (Schlagzeug-Vorschau). */
/** Mono abspielen ohne automatisches Freigeben (für „▶ Probe“ mit Stopp und Fortschritt). */
fun startOnce(s: FloatArray): AudioTrack {
    val pcm = ShortArray(s.size) { toPcm16(s[it]) }
    return track(1, pcm.size * 2, AudioTrack.MODE_STATIC).apply { write(pcm, 0, pcm.size); play() }
}

fun playOnce(s: FloatArray) {
    val pcm = ShortArray(s.size) { toPcm16(s[it]) }
    val at = track(1, pcm.size * 2, AudioTrack.MODE_STATIC)
    at.write(pcm, 0, pcm.size)
    at.play()
    thread { Thread.sleep(s.size * 1000L / RATE + 200); at.release() }
}

/** Ganzen Song als M4A (AAC 192 kbit/s) – spielt auf praktisch jedem Gerät. */
fun exportM4a(song: Song, dir: File, file: File, normalize: Boolean = false) = Mixer(song, dir).use { mx ->
    if (normalize) mx.normalize()
    val len = mx.length()
    require(len > 0) { "Song ist leer" }
    val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2).apply {
        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
    }
    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    codec.start()
    val mux = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    var tIdx = -1
    var p = 0L
    var inDone = false
    val info = MediaCodec.BufferInfo()
    val n = 1024
    val f = FloatArray(n * 2)
    try {
        while (true) {
            if (!inDone) {
                val ii = codec.dequeueInputBuffer(10_000)
                if (ii >= 0) {
                    val ib = codec.getInputBuffer(ii)!!
                    ib.clear(); ib.order(ByteOrder.LITTLE_ENDIAN)
                    val c = min(min(n.toLong(), len - p), (ib.remaining() / 4).toLong()).toInt()
                    if (c <= 0) {
                        codec.queueInputBuffer(ii, 0, 0, p * 1_000_000 / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inDone = true
                    } else {
                        mx.render(p, f, c)
                        for (k in 0 until c * 2) ib.putShort(toPcm16(f[k]))
                        codec.queueInputBuffer(ii, 0, c * 4, p * 1_000_000 / RATE, 0)
                        p += c
                    }
                }
            }
            val oi = codec.dequeueOutputBuffer(info, 10_000)
            if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                tIdx = mux.addTrack(codec.outputFormat); mux.start()
            } else if (oi >= 0) {
                val ob = codec.getOutputBuffer(oi)!!
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                if (info.size > 0 && tIdx >= 0) {
                    ob.position(info.offset); ob.limit(info.offset + info.size)
                    mux.writeSampleData(tIdx, ob, info)
                }
                codec.releaseOutputBuffer(oi, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        }
        mux.stop()
    } finally {
        codec.stop(); codec.release(); mux.release()
    }
}

/** Audio- oder Videodatei dekodieren -> linker und rechter Kanal mit RATE (Mono-Datei: beide gleich). */
fun decodeStereo(ctx: Context, uri: Uri): Pair<ShortArray, ShortArray> {
    val ex = MediaExtractor()
    ex.setDataSource(ctx, uri, null)
    val ti = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
        ?: run { ex.release(); error("Keine Tonspur in der Datei") }
    ex.selectTrack(ti)
    val fmt = ex.getTrackFormat(ti)
    var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    val dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
    dec.configure(fmt, null, null, 0)
    dec.start()
    // shortcut: ganze Datei im RAM (10 min Stereo ≈ 110 MB während des Imports); bei längeren Dateien auf Streaming umbauen
    val l = java.io.ByteArrayOutputStream()
    val r = java.io.ByteArrayOutputStream()
    val info = MediaCodec.BufferInfo()
    var inDone = false
    try {
        while (true) {
            if (!inDone) {
                val ii = dec.dequeueInputBuffer(10_000)
                if (ii >= 0) {
                    val n = ex.readSampleData(dec.getInputBuffer(ii)!!, 0)
                    if (n < 0) { dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                    else { dec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0); ex.advance() }
                }
            }
            val oi = dec.dequeueOutputBuffer(info, 10_000)
            if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                rate = dec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                ch = dec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else if (oi >= 0) {
                // Decoder liefert standardmäßig 16-Bit-PCM, Kanäle verschachtelt
                val ob = dec.getOutputBuffer(oi)!!
                ob.position(info.offset); ob.limit(info.offset + info.size)
                val sb = ob.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                while (sb.remaining() >= ch) {
                    val a = sb.get().toInt()
                    val b = if (ch > 1) sb.get().toInt() else a
                    repeat(ch - 2) { sb.get() } // mehr als 2 Kanäle: Rest ignorieren
                    l.write(a); l.write(a shr 8); r.write(b); r.write(b shr 8)
                }
                dec.releaseOutputBuffer(oi, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        }
    } finally { dec.stop(); dec.release(); ex.release() }
    fun shorts(bytes: ByteArray) = ShortArray(bytes.size / 2) { ((bytes[2 * it].toInt() and 0xFF) or (bytes[2 * it + 1].toInt() shl 8)).toShort() }
    val res = resample(shorts(l.toByteArray()), rate) to resample(shorts(r.toByteArray()), rate)
    require(res.first.isNotEmpty()) { "Datei enthält keinen Ton" }
    return res
}
