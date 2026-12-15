package de.soundclaude

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToLong

/** KI-Arrangement: aus den aktiven Spuren einen Song mit Intro, Strophen, Refrains, Zwischenteil und Schluss bauen (wie engine.js). */
object Arrange {
    class Section(val name: String, val from: Int, val to: Int, val roles: Set<String>)

    private val SECTIONS = listOf(
        Triple("Intro", 4, setOf("harmony", "texture")),
        Triple("Strophe", 8, setOf("drums", "bass", "lead", "texture")),
        Triple("Refrain", 8, setOf("drums", "bass", "lead", "harmony", "texture")),
        Triple("Strophe", 8, setOf("drums", "bass", "lead", "texture")),
        Triple("Refrain", 8, setOf("drums", "bass", "lead", "harmony", "texture")),
        Triple("Zwischenteil", 4, setOf("bass", "harmony")),
        Triple("Refrain", 8, setOf("drums", "bass", "lead", "harmony", "texture")),
        Triple("Schluss", 4, setOf("drums", "harmony", "bass")),
    )

    fun roleOf(t: Track): String {
        val n = t.name.lowercase()
        return when {
            t.kind == Kind.DRUMS || Regex("schlagzeug|drum|beat|perc").containsMatchIn(n) -> "drums"
            (t.kind == Kind.MELODY && t.instr == 1) || "bass" in n -> "bass"
            Regex("gesang|vocal|stimme|gesummt|melodie|lead|voice").containsMatchIn(n) -> "lead"
            t.kind == Kind.MELODY -> "harmony"
            else -> "texture"
        }
    }

    /** loopLen(i) = Länge der Aufnahme von Spur i in Frames. Original bleibt unverändert; Rückgabe: neuer Song + Ablauf. */
    fun arrange(song: Song, loopLen: (Int) -> Long): Pair<Song, List<Section>> {
        val out = Song.fromJson(song.toJson()); out.name = song.name + " – Arrangement"
        val bar = STEPS * song.stepFrames()
        var at = 0
        val plan = SECTIONS.map { (n, b, r) -> Section(n, at, at + b, r).also { at += b } }
        val total = at
        fun f(b: Int) = (b * bar).roundToLong()
        val active = out.tracks.indices.filter { out.tracks[it].kind != Kind.EMPTY && !out.tracks[it].mute }
        val roles = active.map { roleOf(out.tracks[it]) }.toSet()
        for (i in active) {
            val t = out.tracks[i]
            var role = roleOf(t)
            if (role == "harmony" && "lead" !in roles && "texture" !in roles) role = "lead" // nur Melodien: eine davon führt
            fun plays(s: Section) = role in s.roles || (s.name == "Intro" && roles.size == 1)
            t.holes.clear(); t.gains.clear(); t.eqs.clear(); t.echoes.clear(); t.fadeIn = 0; t.fadeOut = 0
            if (t.kind == Kind.AUDIO && t.clips.isNotEmpty()) { // Spur mit Clips: so lassen, wie sie gebaut ist, nur hinter das Intro
                val d = f(4) - minOf(t.start, t.clips.minOf { it.start })
                t.start += d; t.clips.forEach { it.start += d }; continue
            }
            if (t.kind == Kind.AUDIO) {
                val l = loopLen(i)
                if (l > f(8)) { t.start = f(4); t.repeat = 1; continue } // lange Aufnahme: am Stück ab Strophe 1
                t.start = 0; t.repeat = max(1, ceil(f(total).toDouble() / max(1L, l)).toInt())
            } else { t.startBar = 0; t.bars = total }
            for (s in plan) if (!plays(s)) t.holes += longArrayOf(f(s.from), f(s.to))
            if (role == "lead" || role == "harmony") for (s in plan) if (s.name == "Refrain") t.gains += doubleArrayOf(f(s.from).toDouble(), f(s.to).toDouble(), 1.26)
            if (plays(plan.first())) t.fadeIn = f(2)
            if (plays(plan.last())) t.fadeOut = f(4)
            if (t.kind == Kind.AUDIO) {
                val over = t.repeat * max(1L, loopLen(i)) - f(total)
                if (over > 0) t.holes += longArrayOf(f(total), f(total) + over)
                if (t.fadeOut > 0) t.fadeOut += max(0L, over)
            }
        }
        return out to plan
    }
}
