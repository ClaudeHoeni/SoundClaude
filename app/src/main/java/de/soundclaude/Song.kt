package de.soundclaude

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max

const val RATE = 44100
const val STEPS = 16 // Kästchen pro Takt (Sechzehntel)
const val TRACKS = 12
const val ROWS = 10  // Raster-Zeilen: Melodie nutzt alle, Schlagzeug die ersten 6
const val MAX_PAT = 8 // Muster höchstens 8 Takte lang

enum class Kind { EMPTY, AUDIO, DRUMS, MELODY }

/** Zusatz-Clip einer Aufnahme-Spur: eigene Datei an eigener Stelle (Hauptaufnahme bleibt file/start/…). */
/** Ein Einzelton eines eigenen Instruments: Datei im Song-Ordner, Grundton in Hz, Anzeigename. */
class Smp(var file: String, var root: Double, var name: String) {
    fun toJson(): JSONObject = JSONObject().put("file", file).put("root", root).put("name", name)
}

class Clip(var file: String, var start: Long, var cutStart: Long = 0, var cutEnd: Long = 0, var repeat: Int = 1) {
    fun toJson(): JSONObject = JSONObject().put("file", file).put("start", start).put("cutStart", cutStart).put("cutEnd", cutEnd).put("repeat", repeat)
    companion object {
        fun fromJson(j: JSONObject) = Clip(j.getString("file"), j.optLong("start"), j.optLong("cutStart"), j.optLong("cutEnd"), max(1, j.optInt("repeat", 1)))
    }
}

/** Klang-Einstellungen einer Melodie-Spur: Oktave −2…+2, Tonleiter, Tonlänge (Zehntelsekunden), weicher Anschlag (ms), Helligkeit (100 = unverändert). */
data class ToneCfg(var oct: Int = 0, var scale: String = "Dur-Pentatonik", var len: Int = 10, var attack: Int = 0, var bright: Int = 100) {
    fun key() = "$oct|$scale|$len|$attack|$bright"
    fun isDefault() = this == ToneCfg()
    fun toJson(): JSONObject = JSONObject().put("oct", oct).put("scale", scale).put("len", len).put("attack", attack).put("bright", bright)
    companion object {
        fun fromJson(j: JSONObject?) = if (j == null) ToneCfg() else
            ToneCfg(j.optInt("oct"), j.optString("scale", "Dur-Pentatonik"), j.optInt("len", 10), j.optInt("attack"), j.optInt("bright", 100))
    }
}

class Track(var name: String) {
    var tone = ToneCfg()
    var sample = ""      // Melodie mit echtem Instrument: Datei (Einzelton aus der Bibliothek) im Song-Ordner
    var sampleName = ""  // Anzeigename
    var sampleRoot = 0.0 // Grundton dieser Aufnahme in Hz
    val samples = ArrayList<Smp>() // eigenes Instrument aus mehreren Einzeltönen (leer = einzelner Ton bzw. erzeugtes Instrument)
    val clips = ArrayList<Clip>() // weitere Stücke in derselben Spur
    /** Alle Dateien dieser Spur (Hauptaufnahme, Instrument-Töne, Clips). */
    fun files() = (listOf(file, sample) + samples.map { it.file } + clips.map { it.file }).filter { it.isNotEmpty() }
    var kind = Kind.EMPTY
    var vol = 0.8f
    var pan = 0f          // -1 links … +1 rechts
    var mute = false
    var start = 0L        // Audio: Beginn in Frames ab Songanfang
    var cutStart = 0L     // Audio: vorne abgeschnitten (Frames)
    var cutEnd = 0L       // Audio: hinten abgeschnitten (Frames)
    var startBar = 0      // Schlagzeug: Beginn in Takten
    var bars = 8          // Schlagzeug: Wiederholungen des Musters
    var file = ""         // Audio: Datei im Songordner (neue Aufnahme = neue Datei, damit Rückgängig geht)
    var instr = 0         // Melodie: Instrument
    var echo = 0f         // 0..1
    var hall = 0f         // 0..1
    val holes = ArrayList<LongArray>() // gelöschte (still gemachte) Bereiche [von, bis) in Song-Frames
    val gains = ArrayList<DoubleArray>() // Bereiche lauter/leiser: [von, bis, Faktor] oder [von, bis, Faktor am Anfang, Faktor am Ende] (Verlauf)
    val eqs = ArrayList<DoubleArray>()   // Bereiche Klang: [von, bis, Tiefen dB, Höhen dB]
    val fxr = ArrayList<DoubleArray>()   // Effekt nur im Bereich: [von, bis, Art (FX_NAMES), Stärke 0–1]
    var repeat = 1        // Audio: Loop – Clip so oft hintereinander
    var collapsed = false // in der Liste eingeklappt
    var fadeIn = 0L       // Einblenden am Anfang, in Frames
    var fadeOut = 0L      // Ausblenden am Ende, in Frames
    var note = ""         // Beschriftung
    var steps = Array(ROWS) { BooleanArray(STEPS) }

    /** Länge des Musters in Takten (1–8); es wiederholt sich, bis „bars“ Takte gespielt sind. */
    fun patBars() = steps[0].size / STEPS
    /** Leeren Takt hinter Takt `at` einfügen (höchstens MAX_PAT). */
    fun addBar(at: Int): Boolean {
        if (patBars() >= MAX_PAT) return false
        val p = (at + 1) * STEPS
        steps = Array(ROWS) { r -> BooleanArray(steps[r].size + STEPS) { k -> if (k < p) steps[r][k] else if (k < p + STEPS) false else steps[r][k - STEPS] } }
        return true
    }

    /** Takt `at` entfernen (mindestens einer bleibt). */
    fun removeBar(at: Int): Boolean {
        if (patBars() <= 1) return false
        steps = Array(ROWS) { r -> BooleanArray(steps[r].size - STEPS) { k -> if (k < at * STEPS) steps[r][k] else steps[r][k + STEPS] } }
        return true
    }

    fun setPatBars(n: Int) { // längeres Muster: vorhandenes wird wiederholt
        val len = n.coerceIn(1, MAX_PAT) * STEPS
        steps = Array(ROWS) { r -> BooleanArray(len) { k -> steps[r][k % steps[r].size] } }
    }

    fun rows() = if (kind == Kind.MELODY) ROWS else Drums.NAMES.size
    /** Klänge der Zeilen; dir = Song-Ordner (für echte Instrumente). */
    fun sounds(dir: java.io.File? = null): List<FloatArray> = when {
        kind != Kind.MELODY -> Drums.SOUNDS
        dir != null && samples.any { java.io.File(dir, it.file).exists() } ->
            Synth.sampledMulti(samples.map { java.io.File(dir, it.file) to it.root }.filter { it.first.exists() }, tone)
        sample.isNotEmpty() && dir != null && java.io.File(dir, sample).exists() -> Synth.sampled(java.io.File(dir, sample), sampleRoot, tone)
        else -> Synth.notes(instr, tone)
    }
    fun instrName() = if (sample.isNotEmpty()) "🎻 $sampleName" else Synth.INSTR.getOrElse(instr) { "?" }

    fun clear() {
        kind = Kind.EMPTY; vol = 0.8f; pan = 0f; mute = false
        start = 0; cutStart = 0; cutEnd = 0; startBar = 0; bars = 8
        file = ""; instr = 0; echo = 0f; hall = 0f
        holes.clear(); gains.clear(); eqs.clear(); fxr.clear(); collapsed = false; note = ""; repeat = 1; fadeIn = 0; fadeOut = 0; clips.clear(); tone = ToneCfg(); sample = ""; sampleName = ""; sampleRoot = 0.0; samples.clear()
        steps = Array(ROWS) { BooleanArray(STEPS) }
    }
}

class Song(var name: String) {
    var bpm = 100
    var rev = 0L // Zeitpunkt der letzten Änderung (ms), für den Abgleich
    val tracks = MutableList(TRACKS) { Track("Spur ${it + 1}") }

    fun stepFrames() = RATE * 60.0 / bpm / 4

    fun toJson(): JSONObject = JSONObject().put("name", name).put("bpm", bpm).put("rev", rev).put("tracks", JSONArray(tracks.map { t ->
        JSONObject().put("name", t.name).put("kind", t.kind.name).put("vol", t.vol.toDouble()).put("pan", t.pan.toDouble())
            .put("mute", t.mute).put("start", t.start).put("cutStart", t.cutStart).put("cutEnd", t.cutEnd)
            .put("startBar", t.startBar).put("bars", t.bars)
            .put("file", t.file).put("instr", t.instr).put("echo", t.echo.toDouble()).put("hall", t.hall.toDouble())
            .put("holes", JSONArray(t.holes.map { JSONArray(listOf(it[0], it[1])) }))
            .put("collapsed", t.collapsed).put("note", t.note).put("repeat", t.repeat).put("fadeIn", t.fadeIn).put("fadeOut", t.fadeOut)
            .put("clips", JSONArray(t.clips.map { it.toJson() })).put("tone", t.tone.toJson())
            .put("sample", t.sample).put("sampleName", t.sampleName).put("sampleRoot", t.sampleRoot)
            .put("samples", JSONArray(t.samples.map { it.toJson() }))
            .put("gains", JSONArray(t.gains.map { JSONArray(listOf(it[0].toLong(), it[1].toLong()) + it.drop(2)) }))
            .put("eqs", JSONArray(t.eqs.map { JSONArray(listOf(it[0].toLong(), it[1].toLong(), it[2], it[3])) }))
            .put("fxr", JSONArray(t.fxr.map { JSONArray(listOf(it[0].toLong(), it[1].toLong(), it[2].toInt(), it[3])) }))
            .put("steps", JSONArray(t.steps.map { r -> r.joinToString("") { if (it) "x" else "." } }))
    }))

    companion object {
        fun fromJson(o: JSONObject) = Song(o.optString("name", "Song")).apply {
            bpm = o.optInt("bpm", 100)
            rev = o.optLong("rev")
            val a = o.optJSONArray("tracks") ?: JSONArray()
            for (i in 0 until minOf(a.length(), tracks.size)) {
                val j = a.getJSONObject(i)
                tracks[i].apply {
                    name = j.optString("name", name)
                    kind = Kind.valueOf(j.optString("kind", "EMPTY"))
                    vol = j.optDouble("vol", 0.8).toFloat()
                    pan = j.optDouble("pan", 0.0).toFloat()
                    mute = j.optBoolean("mute")
                    start = j.optLong("start"); cutStart = j.optLong("cutStart"); cutEnd = j.optLong("cutEnd")
                    startBar = j.optInt("startBar"); bars = j.optInt("bars", 8)
                    // Songs aus v1.0.2 hatten feste Dateinamen
                    file = j.optString("file", "").ifEmpty { if (kind == Kind.AUDIO) "spur$i.pcm" else "" }
                    j.optJSONArray("holes")?.let { h -> for (k in 0 until h.length()) holes += longArrayOf(h.getJSONArray(k).getLong(0), h.getJSONArray(k).getLong(1)) }
                    collapsed = j.optBoolean("collapsed"); note = j.optString("note"); repeat = max(1, j.optInt("repeat", 1)); fadeIn = j.optLong("fadeIn"); fadeOut = j.optLong("fadeOut")
                    tone = ToneCfg.fromJson(j.optJSONObject("tone"))
                    sample = j.optString("sample"); sampleName = j.optString("sampleName"); sampleRoot = j.optDouble("sampleRoot", 0.0)
                    j.optJSONArray("samples")?.let { a -> for (k in 0 until a.length()) a.getJSONObject(k).let { x -> samples += Smp(x.optString("file"), x.optDouble("root", 261.63), x.optString("name")) } }
                    j.optJSONArray("clips")?.let { c -> for (k in 0 until c.length()) clips += Clip.fromJson(c.getJSONObject(k)) }
                    j.optJSONArray("gains")?.let { g -> for (k in 0 until g.length()) g.getJSONArray(k).let { a -> gains += DoubleArray(a.length()) { a.getDouble(it) } } }
                    j.optJSONArray("fxr")?.let { g -> for (k in 0 until g.length()) g.getJSONArray(k).let { a -> if (a.length() >= 4) fxr += DoubleArray(4) { a.getDouble(it) } } }
                    j.optJSONArray("eqs")?.let { g -> for (k in 0 until g.length()) g.getJSONArray(k).let { a -> if (a.length() >= 4) eqs += DoubleArray(4) { a.getDouble(it) } } }
                    instr = j.optInt("instr"); echo = j.optDouble("echo", 0.0).toFloat(); hall = j.optDouble("hall", 0.0).toFloat()
                    val s = j.optJSONArray("steps")
                    if (s != null) {
                        val longest = (0 until s.length()).maxOfOrNull { s.getString(it).length } ?: STEPS
                        steps = Array(ROWS) { BooleanArray(((longest + STEPS - 1) / STEPS).coerceIn(1, MAX_PAT) * STEPS) }
                        for (r in 0 until minOf(s.length(), steps.size)) s.getString(r).forEachIndexed { k, c -> if (k < steps[r].size) steps[r][k] = c == 'x' }
                    }
                }
            }
        }
    }
}
