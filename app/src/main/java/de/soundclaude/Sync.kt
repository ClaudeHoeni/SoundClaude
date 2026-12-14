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

/** Nextcloud per WebDAV. Ohne PROPFIND/MKCOL (kann HttpURLConnection nicht): Ordner legt Nextcloud ab Version 28 beim PUT selbst an. */
class Nextcloud(server: String, private val user: String, pass: String, folder: String = "SoundClaude") : Remote {
    private val base = server.trimEnd('/') + "/remote.php/dav/files/" + enc(user) + "/" + enc(folder) + "/"
    private val auth = "Basic " + Base64.getEncoder().encodeToString("$user:$pass".toByteArray())

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun open(path: String, method: String) = (URL(base + path.split('/').joinToString("/") { enc(it) }).openConnection() as HttpURLConnection).apply {
        requestMethod = method
        setRequestProperty("Authorization", auth)
        setRequestProperty("X-NC-WebDAV-AutoMkcol", "1")
        connectTimeout = 15_000; readTimeout = 60_000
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

    override fun put(path: String, from: File) {
        val c = open(path, "PUT")
        try {
            c.doOutput = true
            c.setFixedLengthStreamingMode(from.length())
            from.inputStream().use { i -> c.outputStream.use { i.copyTo(it) } }
            check(c, 200, 201, 204)
        } finally { c.disconnect() }
    }

    override fun putBytes(path: String, b: ByteArray) {
        val c = open(path, "PUT")
        try {
            c.doOutput = true
            c.setFixedLengthStreamingMode(b.size)
            c.outputStream.use { it.write(b) }
            check(c, 200, 201, 204)
        } finally { c.disconnect() }
    }

    override fun delete(path: String) {
        val c = open(path, "DELETE")
        try { check(c, 200, 204, 404) } finally { c.disconnect() }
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
        return (0 until t.length()).map { t.getJSONObject(it).optString("file") }.filter { it.isNotEmpty() }.toSet()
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
