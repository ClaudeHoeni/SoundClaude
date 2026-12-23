package de.soundclaude

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Automatisch einsortieren: gleiche Regeln wie web/engine.js (classify). */
object Classify {
    val CATS = listOf("Instruments", "Drums & Percussion", "Loops", "Nature", "Ambient", "Cinematic", "SFX", "Electronic", "Eigene", "Instrumente")

    private val WORDS = listOf(
        "Loops" to listOf("loop", "bpm", "groove", "beat"),
        "Drums & Percussion" to listOf("kick", "snare", "hihat", "hi-hat", "hat", "clap", "tom", "cymbal", "crash", "ride", "perc", "drum", "conga", "bongo", "shaker", "rim", "cowbell", "tamb", "cajon", "schlagzeug", "trommel", "becken", "klatsch"),
        "Nature" to listOf("rain", "regen", "wind", "water", "wasser", "sea", "meer", "ocean", "wave", "welle", "bird", "vogel", "forest", "wald", "thunder", "donner", "storm", "sturm", "river", "fluss", "bach", "insect", "insekt", "animal", "tier", "dog", "hund", "cat", "katze", "frog", "frosch", "cow", "kuh", "horse", "pferd", "nature", "natur"),
        "Cinematic" to listOf("riser", "impact", "whoosh", "swoosh", "boom", "braam", "trailer", "cinematic", "tension", "spannung", "transition", "übergang", "sweep", "downlifter", "stinger", "hit"),
        "SFX" to listOf("door", "tür", "step", "schritt", "foot", "click", "klick", "machine", "maschine", "glass", "glas", "break", "notification", "alarm", "phone", "telefon", "car", "auto", "engine", "motor", "gun", "explosion", "coin", "laser", "sfx", "fx", "foley", "beep", "piep"),
        "Ambient" to listOf("ambient", "ambience", "atmo", "atmosphere", "pad", "drone", "texture", "textur", "space", "weltraum", "city", "stadt", "roomtone", "soundscape", "murmur"),
        "Electronic" to listOf("synth", "808", "909", "303", "acid", "lead", "arp", "fm", "chip", "8bit", "wobble", "techno", "edm", "house", "bass"),
        "Instruments" to listOf("piano", "klavier", "flügel", "guitar", "gitarre", "violin", "geige", "cello", "string", "streicher", "flute", "flöte", "sax", "trumpet", "trompete", "brass", "bläser", "organ", "orgel", "harp", "harfe", "marimba", "vibra", "bell", "glocke", "choir", "chor", "voice", "stimme", "ukulele", "banjo", "kalimba", "note"),
    )

    /** Kategorie und Begründung aus Dateiname, sonst aus dem Klang (Mono, RATE). */
    fun classify(name: String, pcm: ShortArray): Pair<String, String> {
        val n = name.lowercase().substringBeforeLast('.').replace(Regex("[_\\-.]+"), " ")
        if (Regex("\\b\\d{2,3}\\s?bpm\\b").containsMatchIn(n)) return "Loops" to "Tempo im Namen"
        val words = n.split(Regex("[^\\p{L}\\p{N}]+"))
        for ((cat, keys) in WORDS) for (k in keys) if (k in words || (k.length > 3 && k in n)) return cat to "Stichwort „$k“"
        val dur = pcm.size.toDouble() / RATE
        var peak = 0; var sum = 0.0
        for (i in pcm.indices) { val a = abs(pcm[i].toInt()); sum += a.toDouble() * a; if (i < RATE * 0.05) peak = max(peak, a) }
        val rms = sqrt(sum / max(1, pcm.size))
        if (dur < 2 && peak > 4 * rms) return "Drums & Percussion" to "kurz mit hartem Anschlag"
        if (dur >= 8) return "Ambient" to "lang"
        if (tonal(pcm)) return "Instruments" to "gestimmter Ton"
        return "SFX" to "Geräusch"
    }

    /** Klar gestimmter Ton? Autokorrelation nach dem Anschlag, 60–1000 Hz. */
    fun tonal(pcm: ShortArray): Boolean {
        val start = min(pcm.size, (RATE * 0.08).toInt()); val n = min(4096, pcm.size - start)
        if (n < 2048) return false
        val x = DoubleArray(n) { pcm[start + it].toDouble() }
        val e = x.sumOf { it * it }
        if (e == 0.0) return false
        var best = 0.0
        var lag = RATE / 1000
        while (lag <= RATE / 60 && lag < n / 2) {
            var c = 0.0
            for (i in 0 until n - lag) c += x[i] * x[i + lag]
            best = max(best, c / e); lag++
        }
        return best > 0.6
    }

    /** Tempo und Tonart aus dem Namen, z. B. „124 BPM - Am“. */
    fun nameTags(name: String): List<String> {
        val n = name.replace('_', ' ')
        val bpm = Regex("(\\d{2,3})\\s?bpm", RegexOption.IGNORE_CASE).find(n) ?: return emptyList()
        val key = Regex("(?:^|[\\s\\-(])([A-G][b#]?m?)(?=[\\s).]|$)").find(n)
        return listOfNotNull("${bpm.groupValues[1]} BPM", key?.groupValues?.get(1))
    }
}
