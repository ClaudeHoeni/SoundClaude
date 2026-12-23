package de.soundclaude

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Base64

/** Ablage, mit der abgeglichen wird. Pfade relativ zum SoundClaude-Ordner. */
interface Remote {
    fun get(path: String): ByteArray?          // null = gibt es nicht
    fun download(path: String, to: File)
    fun put(path: String, from: File)
    fun putBytes(path: String, b: ByteArray)
    fun delete(path: String)
}

/** Nextcloud per WebDAV (GET/PUT/DELETE, MKCOL für fehlende Ordner). */
class Nextcloud(server: String, user: String, pass: String) : Remote {
    private val server = server.trimEnd('/')
    private val auth = "Basic " + Base64.getEncoder().encodeToString("$user:$pass".toByteArray())

    /** Ordnerpfad braucht die echte Benutzer-ID; angemeldet wird evtl. mit E-Mail. */
    private val base by lazy {
        val c = conn(URL("$server/ocs/v2.php/cloud/user?format=json"), "GET").apply { setRequestProperty("OCS-APIRequest", "true") }
        try {
            check(c, 200)
            val id = org.json.JSONObject(c.inputStream.bufferedReader().readText()).getJSONObject("ocs").getJSONObject("data").getString("id")
            "$server/remote.php/dav/files/${enc(id)}/SoundClaude/"
        } finally { c.disconnect() }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun conn(url: URL, method: String) = (url.openConnection() as HttpURLConnection).apply {
        try { requestMethod = method }
        catch (e: java.net.ProtocolException) {
            // MKCOL kennt HttpURLConnection nicht -> Methode direkt setzen (bei https auch im inneren "delegate")
            val f = HttpURLConnection::class.java.getDeclaredField("method").apply { isAccessible = true }
            f.set(this, method)
            runCatching {
                generateSequence<Class<*>>(javaClass) { it.superclass }.firstNotNullOf { c -> runCatching { c.getDeclaredField("delegate") }.getOrNull() }
                    .apply { isAccessible = true }.get(this).let { f.set(it, method) }
            }
        }
        setRequestProperty("Authorization", auth)
        // zusätzlich: neuere Nextclouds legen fehlende Ordner beim PUT selbst an
        setRequestProperty("X-NC-WebDAV-AutoMkcol", "1")
        connectTimeout = 15_000; readTimeout = 60_000
    }

    private fun open(path: String, method: String) = conn(URL(base + path.split('/').joinToString("/") { enc(it) }), method)

    private fun mkcol(url: String) { val c = conn(URL(url), "MKCOL"); try { c.responseCode } finally { c.disconnect() } }

    /** PUT; fehlen Ordner (404/409), werden sie angelegt und es wird nochmal versucht. */
    private fun upload(path: String, len: Long, write: (java.io.OutputStream) -> Unit) {
        repeat(2) { attempt ->
            val c = open(path, "PUT")
            try {
                c.doOutput = true
                c.setFixedLengthStreamingMode(len)
                c.outputStream.use(write)
                val code = c.responseCode
                if ((code == 404 || code == 409) && attempt == 0) {
                    mkcol(base)
                    val dir = path.substringBeforeLast('/', "")
                    if (dir.isNotEmpty()) mkcol(base + dir.split('/').joinToString("/") { enc(it) } + "/")
                    return@repeat
                }
                check(c, 200, 201, 204)
                return
            } finally { c.disconnect() }
        }
    }

    private fun check(c: HttpURLConnection, vararg ok: Int): Int {
        val code = c.responseCode
        if (code == 401) error("Nextcloud: Benutzer oder App-Passwort falsch")
        if (code !in ok) error("Nextcloud antwortet $code")
        return code
    }

    override fun get(path: String): ByteArray? {
        val c = open(path, "GET")
        try { return if (check(c, 200, 404) == 404) null else c.inputStream.use { it.readBytes() } } finally { c.disconnect() }
    }

    override fun download(path: String, to: File) {
        val c = open(path, "GET")
        try {
            check(c, 200)
            val tmp = File(to.path + ".part")
            c.inputStream.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            tmp.renameTo(to) // nur vollständige Dateien übernehmen
        } finally { c.disconnect() }
    }

    override fun put(path: String, from: File) = upload(path, from.length()) { o -> from.inputStream().use { it.copyTo(o) } }

    override fun putBytes(path: String, b: ByteArray) = upload(path, b.size.toLong()) { it.write(b) }

    override fun delete(path: String) {
        val c = open(path, "DELETE")
        try { check(c, 200, 204, 404) } finally { c.disconnect() }
    }

    /** Öffentlichen Nur-Lesen-Link für eine Datei im SoundClaude-Ordner anlegen (Nextcloud-Freigabe). */
    fun share(path: String): String {
        val c = conn(URL("$server/ocs/v2.php/apps/files_sharing/api/v1/shares?format=json"), "POST")
        try {
            c.setRequestProperty("OCS-APIRequest", "true")
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.doOutput = true
            c.outputStream.use { it.write("path=${enc("/SoundClaude/$path")}&shareType=3&permissions=1".toByteArray()) }
            check(c, 200)
            return JSONObject(c.inputStream.bufferedReader().readText()).getJSONObject("ocs").getJSONObject("data").getString("url")
        } finally { c.disconnect() }
    }
}

/**
 * Abgleich der Songs in `root` (je Song ein Ordner mit song.json + *.pcm) mit `remote`.
 * Ablage: index.json {id: {rev, deleted?}}, <id>/song.json, <id>/<datei>.pcm.
 * Regel: höhere rev gewinnt (bei Änderungen auf beiden Seiten zählt die spätere). Aufnahmedateien ändern sich nie,
 * daher werden nur fehlende übertragen. Gibt die lokal geänderten Song-IDs zurück.
 */
class Sync(private val root: File, private val remote: Remote) {
    private val deletedList = File(root, "geloescht.txt")

    /** Lokal gelöschten Song vormerken, damit er auch in der Cloud verschwindet. */
    fun markDeleted(id: String) = deletedList.appendText("$id\n")

    fun run(): List<String> {
        val idx = remote.get("index.json")?.let { JSONObject(String(it)) } ?: JSONObject()
        val changed = ArrayList<String>()
        val now = System.currentTimeMillis()
        if (deletedList.exists()) deletedList.readLines().filter { it.isNotBlank() }.forEach { id ->
            if (!File(root, "$id/song.json").exists()) {
                idx.put(id, JSONObject().put("rev", now).put("deleted", true))
                remote.delete("$id/")
            }
        }
        val local = (root.listFiles() ?: arrayOf()).filter { File(it, "song.json").exists() }.map { it.name }
        for (id in (local + idx.keys().asSequence().toList()).distinct()) {
            val e = idx.optJSONObject(id)
            val remoteRev = e?.optLong("rev", -1) ?: -1
            val remoteDel = e?.optBoolean("deleted") == true
            val lf = File(root, "$id/song.json")
            val localRev = if (lf.exists()) JSONObject(lf.readText()).optLong("rev") else -1
            when {
                remoteDel -> if (lf.exists() && localRev <= remoteRev) { File(root, id).deleteRecursively(); changed += id }
                    else if (lf.exists()) { upload(id, lf); idx.put(id, JSONObject().put("rev", localRev)) }
                localRev > remoteRev -> { upload(id, lf); idx.put(id, JSONObject().put("rev", localRev)) }
                remoteRev > localRev -> if (download(id)) changed += id
            }
        }
        remote.putBytes("index.json", idx.toString().toByteArray())
        deletedList.delete()
        return changed
    }

    private fun files(json: JSONObject): Set<String> {
        val t = json.optJSONArray("tracks") ?: return emptySet()
        return (0 until t.length()).flatMap { k -> val j = t.getJSONObject(k) // Hauptaufnahme, Instrumenten-Einzelton, Zusatz-Clips
            listOf(j.optString("file"), j.optString("sample")) + (j.optJSONArray("samples")?.let { s -> (0 until s.length()).map { s.getJSONObject(it).optString("file") } } ?: emptyList()) + (j.optJSONArray("clips")?.let { c -> (0 until c.length()).map { c.getJSONObject(it).optString("file") } } ?: emptyList())
        }.filter { it.isNotEmpty() }.toSet()
    }

    private fun upload(id: String, lf: File) {
        val mine = JSONObject(lf.readText())
        val theirs = remote.get("$id/song.json")?.let { files(JSONObject(String(it))) } ?: emptySet()
        for (f in files(mine) - theirs) File(root, "$id/$f").takeIf { it.exists() }?.let { remote.put("$id/$f", it) }
        remote.putBytes("$id/song.json", lf.readBytes()) // zuletzt: song.json verweist nur auf vorhandene Dateien
    }

    private fun download(id: String): Boolean {
        val b = remote.get("$id/song.json") ?: return false
        val dir = File(root, id).apply { mkdirs() }
        for (f in files(JSONObject(String(b)))) File(dir, f).takeIf { !it.exists() }?.let { remote.download("$id/$f", it) }
        File(dir, "song.json").writeBytes(b)
        return true
    }
}

/** Sound-Bibliothek auf dem Webspace (lib.php), Login mit denselben Nextcloud-Daten. */
class Library(site: String, user: String, pass: String) {
    private val base = site.trimEnd('/') + "/lib.php"
    private val auth = "Basic " + Base64.getEncoder().encodeToString("$user:$pass".toByteArray())

    private fun f(name: String) = "f=" + URLEncoder.encode(name, "UTF-8")

    private fun conn(name: String?, method: String, extra: String = "") =
        (URL(base + "?" + listOfNotNull(name?.let(::f), extra.ifEmpty { null }).joinToString("&")).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            setRequestProperty("X-SC-Auth", auth)
            connectTimeout = 15_000; readTimeout = 60_000
        }

    private fun ok(c: HttpURLConnection, vararg codes: Int) {
        val code = c.responseCode
        if (code == 401) error("Bibliothek: Nextcloud-Zugang falsch oder nicht eingerichtet")
        if (code !in codes) error("Bibliothek antwortet $code")
    }

    fun list(): List<String> {
        val c = conn(null, "GET")
        try {
            ok(c, 200)
            val a = org.json.JSONArray(c.inputStream.bufferedReader().readText())
            return (0 until a.length()).map { a.getJSONObject(it).getString("name") }
        } finally { c.disconnect() }
    }

    fun download(name: String, to: File) {
        val c = conn(name, "GET")
        try { ok(c, 200); c.inputStream.use { i -> to.outputStream().use { i.copyTo(it) } } } finally { c.disconnect() }
    }

    /** Tags und Notizen aller Sounds: Name -> (Tags, Notiz). */
    fun meta(): Map<String, Pair<List<String>, String>> {
        val c = conn(null, "GET", "meta")
        try {
            ok(c, 200)
            val o = org.json.JSONObject(c.inputStream.bufferedReader().readText())
            return o.keys().asSequence().associateWith { k ->
                val m = o.getJSONObject(k); val t = m.optJSONArray("tags")
                (0 until (t?.length() ?: 0)).map { t!!.getString(it) } to m.optString("note")
            }
        } finally { c.disconnect() }
    }

    /** Link-Bibliothek: (Name, Adresse, Notiz). */
    fun links(): List<Triple<String, String, String>> {
        val c = conn(null, "GET", "links")
        try { ok(c, 200); return parseLinks(c.inputStream.bufferedReader().readText()) } finally { c.disconnect() }
    }

    fun setLinks(list: List<Triple<String, String, String>>): List<Triple<String, String, String>> {
        val a = org.json.JSONArray(list.map { org.json.JSONObject().put("name", it.first).put("url", it.second).put("note", it.third) })
        val c = conn(null, "POST", "links")
        try {
            c.doOutput = true
            c.outputStream.use { it.write(a.toString().toByteArray()) }
            ok(c, 200)
            return parseLinks(c.inputStream.bufferedReader().readText())
        } finally { c.disconnect() }
    }

    private fun parseLinks(s: String) = org.json.JSONArray(s).let { a ->
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Triple(o.optString("name"), o.optString("url"), o.optString("note")) } }
    }

    fun setMeta(name: String, tags: List<String>, note: String) = post(name, "meta",
        org.json.JSONObject().put("tags", org.json.JSONArray(tags)).put("note", note).toString())

    /** In andere Kategorie verschieben; Rückgabe: neuer Name. */
    fun move(name: String, cat: String): String =
        org.json.JSONObject(post(name, "move=" + URLEncoder.encode(cat, "UTF-8"), "")).getString("name")

    private fun post(name: String, extra: String, body: String): String {
        val c = conn(name, "POST", extra)
        try {
            c.doOutput = true
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            if (code == 409) error("Dort gibt es schon einen Sound mit diesem Namen")
            ok(c, 200, 204)
            return if (code == 200) c.inputStream.bufferedReader().readText() else ""
        } finally { c.disconnect() }
    }

    fun upload(name: String, from: File) {
        val c = conn(name, "PUT")
        try {
            c.doOutput = true
            c.setFixedLengthStreamingMode(from.length())
            from.inputStream().use { i -> c.outputStream.use { i.copyTo(it) } }
            ok(c, 200, 201, 204)
        } finally { c.disconnect() }
    }
}

/** KI-Trennung über sep.php auf dem Webspace (rechnet als GitHub-Aktion mit Demucs). */
class Separator(site: String, user: String, pass: String) {
    private val base = site.trimEnd('/') + "/sep.php"
    private val auth = "Basic " + Base64.getEncoder().encodeToString("$user:$pass".toByteArray())

    private fun conn(q: String, method: String) = (URL("$base?$q").openConnection() as HttpURLConnection).apply {
        requestMethod = method; setRequestProperty("X-SC-Auth", auth); connectTimeout = 15_000; readTimeout = 120_000
    }

    private fun <T> call(q: String, method: String, body: File? = null, read: (HttpURLConnection) -> T): T {
        val c = conn(q, method)
        try {
            if (body != null) { c.doOutput = true; c.setFixedLengthStreamingMode(body.length()); c.outputStream.use { o -> body.inputStream().use { it.copyTo(o) } } }
            val code = c.responseCode
            if (code == 401) error("Nextcloud-Zugang falsch oder nicht eingerichtet")
            if (code != 200) error(c.errorStream?.bufferedReader()?.readText()?.take(200)?.ifEmpty { null } ?: "KI-Trennung antwortet $code")
            return read(c)
        } finally { c.disconnect() }
    }

    /** mode: htdemucs (4), htdemucs_6s (6), fein (7), fein6 (9 Spuren) */
    fun start(file: File, ext: String, mode: String = "htdemucs"): String = call("ext=" + URLEncoder.encode(ext, "UTF-8") + "&model=$mode", "PUT", file) { JSONObject(it.inputStream.bufferedReader().readText()).getString("job") }
    fun state(job: String): JSONObject = call("job=$job", "GET") { JSONObject(it.inputStream.bufferedReader().readText()) }
    fun download(job: String, f: String, to: File) = call("job=$job&f=$f", "GET") { c -> c.inputStream.use { i -> to.outputStream().use { i.copyTo(it) } } }
    fun remove(job: String) = call("job=$job", "DELETE") { }

    companion object {
        // Reihenfolge der Spuren nach der Trennung; geliefert wird je nach Modus nur ein Teil davon (wie engine.js)
        val STEMS = listOf("vocals" to "Gesang", "drums" to "Schlagzeug", "kick" to "Kick (Bassdrum)", "snare" to "Snare & Toms", "cymbals" to "Becken & Hi-Hat",
            "bass" to "Bass", "guitar" to "Gitarre", "piano" to "Klavier", "other" to "Rest", "tonal" to "Begleitung (Töne)", "noise" to "Geräusche & Effekte")
        val MODES = listOf(Triple("htdemucs", 4, "4 Spuren: Gesang, Schlagzeug, Bass, Rest – schnell"), Triple("htdemucs_6s", 6, "6 Spuren: + Gitarre, Klavier"),
            Triple("fein", 7, "Fein, 7 Spuren: genaueres Modell; Schlagzeug in Kick / Snare / Becken; Rest in Töne / Geräusche – ca. 4× länger"),
            Triple("fein6", 9, "Fein, 9 Spuren: wie Fein, dazu Gitarre und Klavier – ca. 2× länger"))
    }
}
