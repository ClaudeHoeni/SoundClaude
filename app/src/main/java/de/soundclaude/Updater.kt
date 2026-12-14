package de.soundclaude

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** "v1.0.12" -> 12, sonst null */
fun tagBuild(tag: String): Int? = Regex("""^v\d+\.\d+\.(\d+)$""").find(tag.trim())?.groupValues?.get(1)?.toIntOrNull()

fun isNewer(tag: String, current: Int) = (tagBuild(tag) ?: 0) > current

data class Release(val tag: String, val assetUrl: String)

object Updater {
    private const val API = "https://api.github.com/repos/"

    private fun open(url: String, token: String, accept: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 60_000
            instanceFollowRedirects = false // Redirect auf Blob-Speicher darf den Token nicht mitbekommen
            setRequestProperty("Accept", accept)
            if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer ${token.trim()}")
        }

    /** Neuestes Release mit APK-Asset, null wenn keins. Wirft bei Netz-/Auth-Fehlern. */
    fun latest(token: String): Release? {
        val c = open("$API${BuildConfig.REPO}/releases/latest", token, "application/vnd.github+json")
        if (c.responseCode == 404) return null
        if (c.responseCode != 200) error("GitHub antwortet ${c.responseCode} (Token nötig/falsch?)")
        val o = JSONObject(c.inputStream.bufferedReader().readText())
        val assets = o.getJSONArray("assets")
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.getString("name").endsWith(".apk")) return Release(o.getString("tag_name"), a.getString("url"))
        }
        return null
    }

    /** APK laden und dem System zur Installation übergeben; Android fragt den User selbst. */
    fun install(ctx: Context, r: Release, token: String) {
        var c = open(r.assetUrl, token, "application/octet-stream")
        if (c.responseCode in 300..399) {
            val loc = c.getHeaderField("Location"); c.disconnect()
            c = (URL(loc).openConnection() as HttpURLConnection).apply { connectTimeout = 15_000; readTimeout = 60_000 }
        }
        if (c.responseCode != 200) error("Download fehlgeschlagen: ${c.responseCode}")

        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            s.openWrite("app.apk", 0, -1).use { out -> c.inputStream.use { it.copyTo(out) }; s.fsync(out) }
            val cb = Intent(ctx, MainActivity::class.java).setAction(ACTION_INSTALL).setPackage(ctx.packageName)
            val p = PendingIntent.getActivity(ctx, id, cb, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            s.commit(p.intentSender)
        }
    }

    const val ACTION_INSTALL = "de.soundclaude.INSTALL_STATUS"
}
