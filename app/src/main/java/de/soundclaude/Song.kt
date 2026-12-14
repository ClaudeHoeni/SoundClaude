package de.soundclaude

import org.json.JSONArray
import org.json.JSONObject

const val RATE = 44100
const val STEPS = 16 // Kästchen pro Takt (Sechzehntel)
const val TRACKS = 12

enum class Kind { EMPTY, AUDIO, DRUMS }

class Track(var name: String) {
    var kind = Kind.EMPTY
    var vol = 0.8f
    var pan = 0f          // -1 links … +1 rechts
    var mute = false
    var start = 0L        // Audio: Beginn in Frames ab Songanfang
    var cutStart = 0L     // Audio: vorne abgeschnitten (Frames)
    var cutEnd = 0L       // Audio: hinten abgeschnitten (Frames)
    var startBar = 0      // Schlagzeug: Beginn in Takten
    var bars = 8          // Schlagzeug: Wiederholungen des Musters
    var steps = Array(Drums.NAMES.size) { BooleanArray(STEPS) }

    fun clear() {
        kind = Kind.EMPTY; vol = 0.8f; pan = 0f; mute = false
        start = 0; cutStart = 0; cutEnd = 0; startBar = 0; bars = 8
        steps = Array(Drums.NAMES.size) { BooleanArray(STEPS) }
    }
}

class Song(var name: String) {
    var bpm = 100
    val tracks = List(TRACKS) { Track("Spur ${it + 1}") }

    fun stepFrames() = RATE * 60.0 / bpm / 4

    fun toJson(): JSONObject = JSONObject().put("name", name).put("bpm", bpm).put("tracks", JSONArray(tracks.map { t ->
        JSONObject().put("name", t.name).put("kind", t.kind.name).put("vol", t.vol.toDouble()).put("pan", t.pan.toDouble())
            .put("mute", t.mute).put("start", t.start).put("cutStart", t.cutStart).put("cutEnd", t.cutEnd)
            .put("startBar", t.startBar).put("bars", t.bars)
            .put("steps", JSONArray(t.steps.map { r -> r.joinToString("") { if (it) "x" else "." } }))
    }))

    companion object {
        fun fromJson(o: JSONObject) = Song(o.optString("name", "Song")).apply {
            bpm = o.optInt("bpm", 100)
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
                    val s = j.optJSONArray("steps")
                    if (s != null) for (r in 0 until minOf(s.length(), steps.size))
                        s.getString(r).forEachIndexed { k, c -> if (k < STEPS) steps[r][k] = c == 'x' }
                }
            }
        }
    }
}
