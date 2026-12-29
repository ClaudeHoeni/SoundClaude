package de.soundclaude

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.*
import android.media.AudioTrack
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

class MainActivity : Activity() {
    private lateinit var song: Song
    private lateinit var dir: File
    private var player: Player? = null
    private var recorder: Recorder? = null
    private var recTrack = -1
    private var recFrom = 0L
    private var seekPos = 0L
    private var exportKind = ""
    private val peakCache = HashMap<String, FloatArray>() // Schlüssel: Spur + ihr Zustand
    private val peakPool = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val trackViews = HashMap<Int, TrackView>()
    private val waves = ArrayList<HeadView>() // alles mit roter Positionslinie
    private val undo = ArrayList<String>()                  // Song-Zustände als JSON
    private val redo = ArrayList<String>()                  // zurückgenommene Zustände für „Wiederholen“
    private var recCount = 0L                               // Vorzähler-Länge der laufenden Aufnahme
    private var importTrack = -1
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var tracksBox: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var seek: SeekBar
    private lateinit var timeView: TextView
    private lateinit var tempoBtn: Button
    private lateinit var dock: LinearLayout
    private lateinit var dockScroll: HorizontalScrollView
    private lateinit var dockBar: LinearLayout
    private val faders = mutableListOf<View>()
    private val headW = 96 // Breite des Spurkopfs in dp; Zeitleiste rückt um so viel ein

    override fun onCreate(state: Bundle?) {
        // Darstellung vor dem Aufbau festlegen: System, Hell oder Dunkel
        val theme = getSharedPreferences("sc", MODE_PRIVATE).getString("theme", "system")
        C.dark = theme == "dark" || (theme == "system" &&
            (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES)
        setTheme(if (C.dark) android.R.style.Theme_Material else android.R.style.Theme_Material_Light_DarkActionBar)
        super.onCreate(state)
        actionBar?.setBackgroundDrawable(ColorDrawable(C.MAIN))
        window.statusBarColor = C.MAIN_DARK
        openSong(prefs().getString("current", null))
        Live.metronome = prefs().getBoolean("metronome", false)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(24)) }
        fun add(v: View, top: Int = 8) = root.addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) })

        updateBtn = button3d("", C.AMBER) { doUpdate() }.apply { visibility = View.GONE }
        add(updateBtn)
        titleView = TextView(this).apply {
            textSize = 22f; typeface = Typeface.DEFAULT_BOLD; setTextColor(C.TEXT)
            setOnClickListener { renameSong() }
        }
        add(titleView)
        // Abspielen/Stopp sitzt als ein Knopf oben in der Titelleiste (immer sichtbar)
        lateinit var setBtn: Button
        lateinit var expBtn: Button
        setBtn = button3d("⚙  Einstellungen ▾", C.SLATE) { settingsMenu(setBtn) }
        expBtn = button3d("💾  Export ▾", C.MAIN) { exportMenu(expBtn) }
        val back = button3d("↶", C.SLATE) { undoLast() }
        val fwd = button3d("↷", C.SLATE) { redoLast() }
        for (b in listOf(back, fwd, setBtn, expBtn)) b.apply { // einzeilig, Schrift passt sich an statt umzubrechen
            maxLines = 1; setAutoSizeTextTypeUniformWithConfiguration(10, 16, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        add(LinearLayout(this@MainActivity).apply { // ↶ ↷ schmal, Menüs breit
            addView(back, LinearLayout.LayoutParams(0, WRAP_CONTENT, 0.6f).apply { marginEnd = dp(4) })
            addView(fwd, LinearLayout.LayoutParams(0, WRAP_CONTENT, 0.6f).apply { marginEnd = dp(4) })
            addView(setBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.4f).apply { marginEnd = dp(4) })
            addView(expBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.2f))
        })
        seek = SeekBar(this).apply {
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    if (fromUser && !busy()) { seekPos = p.toLong() * RATE / 10; showTime(); moveHead() }
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }
        add(seek)
        timeView = TextView(this).apply { setTextColor(C.SLATE); gravity = Gravity.CENTER }
        add(timeView, 0)
        tempoBtn = button3d("", C.SLATE) { tempoDialog() }
        add(row(tempoBtn, button3d("🎛 Mischpult", C.SLATE) { prefs().edit().putBoolean("dock", !prefs().getBoolean("dock", true)).apply(); refresh() }, button3d("Songs", C.SLATE) { songsDialog() }))

        add(sectionTitle("Spuren"))
        tracksBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        add(tracksBox, 0)

        add(TextView(this).apply { text = "v${BuildConfig.VERSION_NAME}"; textSize = 11f; setTextColor(C.SLATE); gravity = Gravity.END })

        dock = LinearLayout(this).apply { setPadding(dp(6), dp(6), dp(6), dp(8)) }
        dockScroll = HorizontalScrollView(this).apply { addView(dock); setBackgroundColor(C.CARD); elevation = dp(8).toFloat() }
        dockBar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(C.CARD); elevation = dp(8).toFloat(); setPadding(dp(8), dp(3), dp(8), dp(3)) }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; fitsSystemWindows = true
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(C.BG_TOP, C.BG_BOTTOM))
            addView(ScrollView(context).apply { addView(root) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(dockBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(dockScroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        })
        refresh()
        checkUpdate()
        onNewIntent(intent)
    }

    override fun onDestroy() { stopAll(); super.onDestroy() }

    // --- Abgleich mit Nextcloud (gleiche Daten nutzt die Web-Version) ---
    @Volatile private var syncing = false

    private fun sync(): Sync? {
        val p = prefs()
        val server = p.getString("ncServer", "") ?: ""
        if (server.isEmpty()) return null
        // shortcut: App-Passwort liegt unverschlüsselt in den App-Einstellungen (nur diese App kommt dran)
        return Sync(songsRoot(), Nextcloud(server, p.getString("ncUser", "")!!, p.getString("ncPass", "")!!))
    }

    private fun runSync(loud: Boolean = false) {
        val s = sync() ?: return
        if (syncing || busy()) return
        syncing = true
        if (loud) toast("Gleiche mit Nextcloud ab …")
        save()
        thread {
            try {
                val changed = s.run()
                runOnUiThread {
                    val id = dir.name
                    if (id in changed) { // aktueller Song kam neu aus der Cloud
                        val next = if (File(dir, "song.json").exists()) id
                            else (songsRoot().listFiles() ?: arrayOf()).firstOrNull { File(it, "song.json").exists() }?.name
                        openSong(next); refresh()
                    }
                    if (loud || changed.isNotEmpty()) toast("Abgleich fertig" + if (changed.isNotEmpty()) " · ${changed.size} Song(s) aktualisiert" else "")
                }
            } catch (e: Exception) { if (loud) toast("Abgleich: ${e.message}") }
            syncing = false
        }
    }

    override fun onStart() { super.onStart(); runSync() }
    override fun onStop() { super.onStop(); runSync() }

    private fun cloudDialog() {
        val p = prefs()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        box.addView(hint("Songs werden im Nextcloud-Ordner „SoundClaude“ abgelegt und beim Öffnen und Schließen der App abgeglichen. Die Web-Version nutzt denselben Ordner.\n\nAm einfachsten: Adresse eingeben und „Mit Nextcloud anmelden“. Du meldest dich auf der Nextcloud-Seite mit deinem normalen Passwort an, SoundClaude bekommt dann ein eigenes App-Passwort."))
        fun field(h: String, v: String, pass: Boolean = false) = EditText(this).apply {
            hint = h; setText(v); if (pass) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            box.addView(this)
        }
        val server = field("Adresse, z. B. https://cloud.example.de", p.getString("ncServer", "") ?: "")
        val user = field("Benutzername", p.getString("ncUser", "") ?: "")
        val pass = field("App-Passwort (nur ohne Nextcloud-Anmeldung nötig)", p.getString("ncPass", "") ?: "", true)
        lateinit var dlg: AlertDialog
        box.addView(button3d("☁  Mit Nextcloud anmelden", C.MAIN) {
            val sv = server.text.toString().trim().ifEmpty { "https://nextcloudy.3dib.de" }.let { if (it.startsWith("http")) it.trimEnd('/') else "https://$it" }
            dlg.dismiss(); loginFlow(sv)
        })
        dlg = AlertDialog.Builder(this).setTitle("Nextcloud-Abgleich").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Speichern & abgleichen") { _, _ ->
                p.edit().putString("ncServer", server.text.toString().trim().let { if (it.isEmpty() || it.startsWith("http")) it else "https://$it" })
                    .putString("ncUser", user.text.toString().trim()).putString("ncPass", pass.text.toString().trim()).apply()
                runSync(loud = true)
            }
            .setNeutralButton("Passwort vergessen?") { _, _ -> forgotPassword(server.text.toString().trim().ifEmpty { "https://nextcloudy.3dib.de" }) }
            .setNegativeButton("Abbrechen", null).show()
    }

    /** Anmeldung auf der Nextcloud-Seite (Login Flow v2): Browser öffnen, dann warten, bis die Nextcloud ein App-Passwort ausgibt. */
    private fun loginFlow(server: String) {
        fun post(url: String, body: String) = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).run {
            requestMethod = "POST"; doOutput = true; connectTimeout = 10_000; readTimeout = 20_000
            setRequestProperty("User-Agent", "SoundClaude (Android)") // Name des App-Passworts in der Nextcloud
            outputStream.use { it.write(body.toByteArray()) }
            responseCode to (if (responseCode == 200) inputStream.bufferedReader().readText() else "").also { disconnect() }
        }
        var stop = false
        val wait = AlertDialog.Builder(this).setTitle("☁ Nextcloud-Anmeldung")
            .setMessage("Bitte im Browser bei der Nextcloud anmelden und „Zugriff gewähren“ tippen. Danach hierher zurückkommen.")
            .setNegativeButton("Abbrechen") { _, _ -> stop = true }.setCancelable(false).show()
        thread {
            try {
                val (code, txt) = post("$server/index.php/login/v2", "")
                if (code != 200) throw Exception("Nextcloud antwortet $code")
                val j = JSONObject(txt); val poll = j.getJSONObject("poll")
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(j.getString("login"))))
                for (t in 0 until 600) { // bis zu 20 Minuten
                    Thread.sleep(2000); if (stop) return@thread
                    val (c, r) = runCatching { post(poll.getString("endpoint"), "token=" + java.net.URLEncoder.encode(poll.getString("token"), "UTF-8")) }.getOrDefault(0 to "")
                    if (c == 200) {
                        val a = JSONObject(r)
                        prefs().edit().putString("ncServer", a.getString("server").trimEnd('/')).putString("ncUser", a.getString("loginName"))
                            .putString("ncPass", a.getString("appPassword")).apply()
                        runOnUiThread { wait.dismiss(); toast("Angemeldet ✓"); runSync(loud = true) }
                        return@thread
                    }
                }
                runOnUiThread { wait.dismiss(); toast("Zeit abgelaufen – bitte noch einmal.") }
            } catch (e: Exception) { runOnUiThread { wait.dismiss(); toast("Anmeldung fehlgeschlagen: ${e.message}") } }
        }
    }

    private fun forgotPassword(server: String) {
        val base = if (server.startsWith("http")) server.trimEnd('/') else "https://$server"
        AlertDialog.Builder(this).setTitle("Passwort vergessen?")
            .setMessage("App-Passwort vergessen: Es lässt sich nicht anzeigen. Einfach in der Nextcloud ein neues erstellen (Einstellungen → Sicherheit) und das alte dort löschen.\n\nNextcloud-Passwort vergessen: Auf der Nextcloud-Anmeldeseite „Passwort vergessen?“ wählen, der Link kommt per E-Mail.\n\nAbgleich ganz ausschalten: Adresse leeren und speichern.")
            .setPositiveButton("Neues App-Passwort") { _, _ -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("$base/settings/user/security"))) }
            .setNeutralButton("Anmeldeseite") { _, _ -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("$base/login"))) }
            .setNegativeButton("Schließen", null).show()
    }

    // --- Metronom-Schalter oben rechts ---
    override fun onCreateOptionsMenu(menu: android.view.Menu): Boolean {
        menu.add(0, 2, 0, if (busy()) "■ STOPP" else "▶ PLAY").setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
        menu.add(0, 1, 1, if (Live.metronome) "♩ an" else "♩ aus").setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
        return true
    }

    /** Dropdown: Darstellung, Nextcloud, Aufnahme-Ausgleich, Vorzähler, Mitspielen, App-Token. */
    private fun settingsMenu(anchor: View) {
        val themeNames = mapOf("system" to "wie System", "light" to "Hell", "dark" to "Dunkel")
        PopupMenu(this, anchor).apply {
            menu.add(0, 0, 0, "🎨  Darstellung: ${themeNames[prefs().getString("theme", "system")]}")
            menu.add(0, 1, 1, "☁  Nextcloud-Zugang")
            menu.add(0, 2, 2, "🎙  Aufnahme-Ausgleich: ${latency()} ms")
            menu.add(0, 3, 3, "⏱  Vorzähler: " + if (countIn()) "an" else "aus")
            menu.add(0, 4, 4, "🎧  Mitspielen beim Aufnehmen: " + (if (playAlong()) "an" else "aus") + " (nur Kopfhörer)")
            menu.add(0, 5, 5, "🔑  App-Update-Token  ·  v${BuildConfig.VERSION_NAME}")
            setOnMenuItemClickListener {
                when (it.itemId) {
                    0 -> { // direkt wählen statt durchschalten
                        val keys = themeNames.keys.toList()
                        AlertDialog.Builder(this@MainActivity).setTitle("🎨 Darstellung")
                            .setSingleChoiceItems(themeNames.values.map { n -> if (n == "wie System") "Systemfarben (wie Handy)" else n }.toTypedArray(), keys.indexOf(prefs().getString("theme", "system"))) { d, k ->
                                d.dismiss(); if (keys[k] != prefs().getString("theme", "system")) { prefs().edit().putString("theme", keys[k]).apply(); stopAll(); recreate() }
                            }.setNegativeButton("Abbrechen", null).show()
                    }
                    1 -> cloudDialog()
                    2 -> latencyDialog()
                    3 -> { prefs().edit().putBoolean("countIn", !countIn()).apply(); toast("Vorzähler: " + if (countIn()) "an" else "aus") }
                    4 -> { prefs().edit().putBoolean("playAlong", !playAlong()).apply(); toast("Mitspielen: " + if (playAlong()) "an (nur mit Kopfhörer!)" else "aus") }
                    else -> tokenDialog()
                }
                true
            }
        }.show()
    }

    /** Dropdown: Export und Speichern. */
    private fun exportMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 0, 0, "🎵  Als M4A speichern (klein, spielt überall)")
            menu.add(0, 1, 1, "🎚  Als WAV speichern (beste Qualität)")
            menu.add(0, 4, 2, "🔗  Anhör-Link teilen (über Nextcloud)")
            menu.add(0, 5, 3, "🔊  Gleiche Lautstärke beim Export: " + if (normalizeExport()) "an" else "aus")
            menu.add(0, 2, 4, "☁  Jetzt mit Nextcloud abgleichen")
            menu.add(0, 3, 5, "📂  Songs: öffnen, neu, löschen")
            setOnMenuItemClickListener {
                when (it.itemId) {
                    0 -> export("m4a"); 1 -> export("wav"); 2 -> runSync(loud = true); 4 -> shareLink()
                    5 -> { prefs().edit().putBoolean("normalize", !normalizeExport()).apply(); toast("Gleiche Lautstärke beim Export: " + if (normalizeExport()) "an" else "aus") }
                    else -> songsDialog()
                }
                true
            }
        }.show()
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        if (item.itemId == 2) { if (busy()) stopAll() else play(); return true }
        if (item.itemId != 1) return super.onOptionsItemSelected(item)
        Live.metronome = !Live.metronome // wirkt sofort, auch während der Wiedergabe
        prefs().edit().putBoolean("metronome", Live.metronome).apply()
        invalidateOptionsMenu()
        return true
    }

    // --- Song-Speicher: filesDir/songs/<id>/song.json + Aufnahmen (*.pcm) ---
    private fun prefs() = getSharedPreferences("sc", MODE_PRIVATE)
    private fun songsRoot() = File(filesDir, "songs")

    private fun openSong(id: String?) {
        val sid = id ?: "song${System.currentTimeMillis()}"
        dir = File(songsRoot(), sid).apply { mkdirs() }
        val f = File(dir, "song.json")
        song = if (f.exists()) runCatching { Song.fromJson(JSONObject(f.readText())) }.getOrElse { Song("Mein Song") }
        else Song("Song " + SimpleDateFormat("d.M. HH:mm", Locale.GERMANY).format(Date()))
        prefs().edit().putString("current", sid).apply()
        peakCache.clear()
        undo.clear(); redo.clear()
        seekPos = 0
        lastContent = content()
        // Rückgängig-Stapel ist jetzt leer -> nicht mehr benutzte Aufnahmen aufräumen
        val used = song.tracks.flatMap { it.files() }.toSet()
        dir.listFiles()?.filter { it.name.endsWith(".pcm") && it.name !in used }?.forEach { it.delete() }
        save()
    }

    private var lastContent = ""
    private fun content() = song.toJson().apply { remove("rev") }.toString()

    /** Speichern; rev nur bei echter Änderung erhöhen, sonst würde jeder Abgleich alles hochladen. */
    private fun save() {
        val c = content()
        if (c != lastContent) { song.rev = System.currentTimeMillis(); lastContent = c }
        File(dir, "song.json").writeText(song.toJson().toString())
    }

    private fun songLen() = Mixer(song, dir).use { it.length() }
    private var songLength = 0L // in refresh() aktualisiert, damit die Zeitanzeige nicht ständig Dateien öffnet

    /** Änderung mit Rückgängig-Punkt davor. */
    private fun change(block: () -> Unit) {
        snapshot(); block(); save(); refresh()
    }

    private fun snapshot() {
        undo += song.toJson().toString()
        if (undo.size > 30) undo.removeAt(0)
        redo.clear()
    }

    private fun undoLast() {
        stopAll()
        val s = undo.removeLastOrNull() ?: return toast("Nichts zum Rückgängigmachen")
        redo += song.toJson().toString()
        song = Song.fromJson(JSONObject(s))
        save(); refresh()
    }

    private fun redoLast() {
        stopAll()
        val s = redo.removeLastOrNull() ?: return toast("Nichts zum Wiederholen")
        undo += song.toJson().toString()
        song = Song.fromJson(JSONObject(s))
        save(); refresh()
    }

    // --- Anzeige ---
    private fun updateTransport() {
        invalidateOptionsMenu() // Abspielen/Stopp in der Titelleiste
    }

    private fun refresh() {
        updateTransport()
        titleView.text = "${song.name}  ✎"
        tempoBtn.text = "Tempo: ${song.bpm} BPM"
        songLength = songLen()
        seek.max = max(1, (songLength * 10 / RATE).toInt())
        seek.progress = (seekPos * 10 / RATE).toInt()
        showTime()
        tracksBox.removeAllViews()
        waves.clear(); trackViews.clear()
        // leere Spur mit eigenem Namen (z. B. „Leere Spur“) bleibt sichtbar – gezielt angelegter Platzhalter
        song.tracks.forEach { t -> if (t.kind != Kind.EMPTY && t.name == "Leere Spur") t.name = when (t.kind) { Kind.DRUMS -> "Schlagzeug"; Kind.MELODY -> "Melodie"; else -> "Aufnahme" } }
        val lastUsed = song.tracks.indexOfLast { it.kind != Kind.EMPTY || !Regex("Spur( \\d+)?").matches(it.name) }
        if (song.tracks.any { it.kind != Kind.EMPTY }) { // Zeitleiste über den Spuren, bündig mit den Clips
            val ruler = RulerView(this, max(RATE.toLong(), viewLen()), head()) { f -> if (!busy()) { seekPos = (f * viewLen()).toLong(); showTime(); moveHead() } }
            waves += ruler
            tracksBox.addView(ruler, LinearLayout.LayoutParams(MATCH_PARENT, dp(30)).apply { marginStart = dp(headW + 6) })
        }
        song.tracks.forEachIndexed { i, t ->
            if (t.kind != Kind.EMPTY || recTrack == i)
                tracksBox.addView(trackCard(i, t), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(3) })
            else if (i <= lastUsed) { // leere Lücke zwischen belegten Spuren: Platzhalter zum Füllen oder Löschen
                val card = LinearLayout(this).apply { background = card(); setPadding(dp(14), dp(8), dp(10), dp(8)) }
                lateinit var fill: Button
                fill = small("＋ Füllen ▾", C.MAIN) { fillMenu(fill, i).show() }
                card.addView(LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(TextView(context).apply { text = "${i + 1}. " + (if (Regex("Spur( \\d+)?").matches(t.name)) "leere Spur" else t.name); setTextColor(C.SLATE); textSize = 15f }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                    addView(fill); addView(small("🗑", C.SLATE) { deleteTrack(i) })
                })
                tracksBox.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
            }
        }
        // leere Spuren nicht einzeln zeigen, sondern über ein Aufklappmenü belegen
        val free = song.tracks.indices.firstOrNull { song.tracks[it].kind == Kind.EMPTY && it != recTrack }
        val nFree = song.tracks.indices.count { song.tracks[it].kind == Kind.EMPTY && it != recTrack }
        if (free != null) {
            lateinit var b: Button
            b = button3d("＋  Neue Spur  ($nFree frei)  ▾", C.MAIN) { fillMenu(b, free).show() }
            tracksBox.addView(b, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        }
        if (song.tracks.count { it.kind != Kind.EMPTY } >= 2)
            tracksBox.addView(button3d("⧉  Spuren zusammenfassen", C.SLATE) { mergeDialog() }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        if (song.tracks.any { it.kind != Kind.EMPTY && !it.mute })
            tracksBox.addView(button3d("✨  KI-Arrangement: fertiger Song aus meinen Spuren", C.MAIN) { arrangeDialog() }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        fillDock()
    }

    /** Was in eine leere Spur kommt: Aufnahme, Import, Raster, Bibliothek, Summen, Begleitung. */
    private fun fillMenu(anchor: View, free: Int) = PopupMenu(this, anchor).apply {
        menu.add(0, 8, 0, "▭  Leere Spur (Platzhalter, später füllen)")
        menu.add(0, 0, 0, "🎤  Mit Mikrofon aufnehmen")
        menu.add(0, 7, 0, "📻  Radio aufnehmen (laut.fm)")
        menu.add(0, 1, 1, "📂  Datei importieren (Audio oder Video)")
        menu.add(0, 2, 2, "🥁  Schlagzeug programmieren")
        menu.add(0, 3, 3, "🎹  Melodie programmieren")
        menu.add(0, 4, 4, "📚  Aus der Bibliothek")
        menu.add(0, 5, 5, "🎵  Melodie summen (wird zu Tönen im Raster)")
        menu.add(0, 6, 6, "🎸  Begleitung erzeugen (Akkorde + Bass)")
        setOnMenuItemClickListener {
            when (it.itemId) {
                0 -> record(free); 1 -> pickImport(free)
                2 -> newPattern(free, Kind.DRUMS, "Rock"); 3 -> newPattern(free, Kind.MELODY, "Kleine Melodie")
                5 -> hum(free); 6 -> accompanimentDialog(); 7 -> radioDialog(free)
                8 -> change { song.tracks[free].name = "Leere Spur" }
                else -> libraryDialog(free)
            }
            true
        }
    }

    private fun showTime() { timeView.text = "${time(seekPos)} / ${time(max(songLength, seekPos))}" }

    private fun time(frames: Long): String { val s = max(0L, frames) / RATE; return "%d:%02d".format(s / 60, s % 60) }

    private fun audioFrames(t: Track) = if (t.file.isEmpty()) 0L else audioFile(dir, t).length() / 2

    /** Kleiner Knopf im Spurkopf/Mischpult: weiße Schrift auf dunklem Grund, rot wenn an. */
    private fun chip(label: String, on: Boolean = false, f: (View) -> Unit) = TextView(this).apply {
        text = label; textSize = 12f; setTextColor(android.graphics.Color.WHITE); gravity = Gravity.CENTER; setPadding(dp(8), dp(3), dp(8), dp(3))
        background = GradientDrawable().apply { setColor(if (on) C.RED else 0x55000000); cornerRadius = dp(6).toFloat() }
        setOnClickListener(f)
    }

    private fun trackCard(i: Int, t: Track): View {
        val fx = (if (t.echo > 0f) " · Echo" else "") + (if (t.hall > 0f) " · Hall" else "")
        val info = when (t.kind) {
            Kind.EMPTY -> "nimmt auf …"
            Kind.AUDIO -> "Aufnahme · " + time(max(0L, audioFrames(t) - t.cutStart - t.cutEnd) * t.repeat) + (if (t.repeat > 1) " · Loop ${t.repeat}×" else "") + (if (t.clips.isNotEmpty()) " · +${t.clips.size} Clip" + (if (t.clips.size > 1) "s" else "") else "")
            Kind.DRUMS -> "Schlagzeug · ${t.bars} Takte"
            Kind.MELODY -> "Melodie · ${t.instrName()} · ${t.bars} Takte"
        } + fx
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(3), dp(4), dp(4))
            background = GradientDrawable().apply { setColor(C.track(i)); cornerRadius = dp(8).toFloat() }
        }
        head.addView(TextView(this).apply {
            text = "${i + 1} ${t.name}"; textSize = 13f; setTextColor(android.graphics.Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setOnClickListener { labelTrack(i) }
        })
        if (!t.collapsed) head.addView(TextView(this).apply {
            text = t.note.ifEmpty { info }; textSize = 10f; setTextColor(0xE6FFFFFF.toInt()); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        head.addView(LinearLayout(this).apply {
            fun add(v: View) = addView(v, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(3) })
            if (recTrack == i) add(chip("■ Stopp", true) { stopAll() })
            else {
                add(chip("M", t.mute) { change { t.mute = !t.mute } })
                add(chip(if (soloTrack == i) "■" else "▶") { playSolo(i) })
                add(chip("⋯") { v -> trackMore(v, i) })
            }
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(2) })
        val rowV = LinearLayout(this).apply { alpha = if (t.mute) 0.5f else 1f }
        rowV.addView(head, LinearLayout.LayoutParams(dp(headW), MATCH_PARENT))
        if (t.kind == Kind.EMPTY) { rowV.addView(hint(" nimmt auf …")); return rowV }
        val alen = if (t.kind == Kind.AUDIO) max(0L, audioFrames(t) - t.cutStart - t.cutEnd) * t.repeat else 0L
        val c0 = if (t.kind == Kind.AUDIO) t.start else (t.startBar * STEPS * song.stepFrames()).toLong()
        val c1 = if (t.kind == Kind.AUDIO) t.start + alen else c0 + (t.bars * STEPS * song.stepFrames()).toLong()
        val span = c1 - c0 + if (t.echo > 0f || t.hall > 0f) 2L * RATE else 0L
        val bar = if (t.kind == Kind.AUDIO) 0L else (STEPS * song.stepFrames()).toLong()
        val key = peakKey(i)
        val view = TrackView(this, peakCache[key]?.takeIf { it.isNotEmpty() }, head(), c0, c1, span, max(1L, viewLen()), t.kind == Kind.AUDIO && t.repeat == 1, bar, C.track(i),
            onSeek = { f -> if (!busy()) { seekPos = (f * viewLen()).toLong(); showTime(); moveHead() } },
            onLongTap = { f -> if (!busy()) trackMenu(i, (f * viewLen()).toLong()) },
            onSelect = { a, b -> deleteRange(i, (a * viewLen()).toLong(), (b * viewLen()).toLong()) },
            onDrag = { mode, by -> if (!busy()) applyDrag(t, mode, by, alen) },
            onDouble = { f -> if (!busy()) { // Doppeltipp auf Loop/Clip: kopieren, dann lange auf freie Stelle → einfügen
                val x = (f * viewLen()).toLong()
                val hit = t.clips.lastOrNull { c -> x >= c.start && x <= c.start + max(0L, File(dir, c.file).length() / 2 - c.cutStart - c.cutEnd) * c.repeat }
                val ab = when { hit != null -> hit.start to hit.start + max(0L, File(dir, hit.file).length() / 2 - hit.cutStart - hit.cutEnd) * hit.repeat
                    x in c0..c1 -> c0 to c1; else -> null }
                ab?.let { (a, b) -> copyRange(i, a, b) }
            } },
            clips = { if (t.kind != Kind.AUDIO) emptyList() else t.clips.map { c ->
                val l = max(0L, File(dir, c.file).length() / 2 - c.cutStart - c.cutEnd) * c.repeat
                Triple(c.start, c.start + l, clipPeaksOf(i, c))
            } })
        waves += view
        trackViews[i] = view
        if (view.peaks == null) computePeaks(i, key, c0, span)
        rowV.addView(view, LinearLayout.LayoutParams(0, dp(if (t.collapsed) 30 else 56), 1f).apply { marginStart = dp(6) })
        return rowV
    }

    /** „⋯“ im Spurkopf: was früher als Knopfzeile unter der Spur stand. */
    private fun trackMore(anchor: View, i: Int) {
        val t = song.tracks[i]
        PopupMenu(this, anchor).apply {
            menu.add(0, 0, 0, if (t.kind == Kind.AUDIO) "●  Neu aufnehmen" else "▦  Raster bearbeiten")
            menu.add(0, 1, 1, "🛠  Bearbeiten (Schnitt, Effekte, Tempo …)")
            menu.add(0, 2, 2, "✎  Beschriften")
            menu.add(0, 3, 3, if (t.collapsed) "▸  Größer zeigen" else "▾  Schmal zeigen")
            menu.add(0, 4, 4, "🗑  Spur löschen")
            menu.add(0, 6, 3, "＋  Leere Spur darüber einfügen")
            if (t.kind == Kind.MELODY) menu.add(0, 5, 2, "🎻  Eigenes Instrument aus Einzeltönen …")
            setOnMenuItemClickListener {
                when (it.itemId) {
                    5 -> instrumentDialog(i)
                    6 -> insertTrack(i)
                    0 -> if (t.kind == Kind.AUDIO) record(i) else patternEditor(i)
                    1 -> editDialog(i); 2 -> labelTrack(i); 3 -> change { t.collapsed = !t.collapsed }
                    else -> AlertDialog.Builder(this@MainActivity).setTitle("Spur ${i + 1} „${t.name}“ löschen?")
                        .setPositiveButton("Löschen") { _, _ -> deleteTrack(i) }.setNegativeButton("Abbrechen", null).show()
                }
                true
            }
        }.show()
    }

    private fun labelTrack(i: Int) {
        val t = song.tracks[i]
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        val name = EditText(this).apply { setText(t.name); hint = "Name" }
        val note = EditText(this).apply { setText(t.note); hint = "Notiz, z. B. Strophe 2, Gitarre leiser" }
        box.addView(name); box.addView(note)
        AlertDialog.Builder(this).setTitle("Spur ${i + 1} beschriften").setView(box)
            .setPositiveButton("Speichern") { _, _ -> change { t.name = name.text.toString().trim().ifEmpty { "Spur ${i + 1}" }; t.note = note.text.toString().trim() } }
            .setNegativeButton("Abbrechen", null).show()
    }

    /** Schlüssel ohne Lage (start/startBar): Verschieben muss die Wellenform nicht neu berechnen. */
    private fun peakKey(i: Int) = "$i|" + song.toJson().getJSONArray("tracks").getJSONObject(i).apply { remove("start"); remove("startBar"); remove("collapsed"); remove("note"); remove("clips") } + "|${song.bpm}"

    /** Wellenform nur über den Clip im Hintergrund rechnen und nur diese Ansicht auffrischen. */
    private fun computePeaks(i: Int, key: String, from: Long, span: Long) {
        if (peakCache.containsKey(key)) return
        peakCache.keys.removeAll { it.startsWith("$i|") }
        peakCache[key] = FloatArray(0) // läuft schon
        val s = Song.fromJson(song.toJson()).also { it.tracks[i].clips.clear() }; val d = dir // Clips zeichnet die Ansicht einzeln
        val buckets = (span / RATE * 60).toInt().coerceIn(8, 3000)
        peakPool.execute {
            val p = runCatching { trackPeaks(s, d, i, from, span, buckets) }.getOrNull() ?: return@execute
            runOnUiThread { if (peakCache.containsKey(key)) { peakCache[key] = p; trackViews[i]?.let { it.peaks = p; it.invalidate() } } }
        }
    }

    private val clipPeaks = HashMap<String, FloatArray>() // Schlüssel: Datei + Schnitt + Wiederholungen + Lautstärke

    private fun clipKey(t: Track, c: Clip) = "${c.file}|${c.cutStart}|${c.cutEnd}|${c.repeat}|${t.vol}|${t.pan}"

    /** Wellenform eines Zusatz-Clips (ohne Löschbereiche/Effekte), unabhängig von seiner Position. */
    private fun clipPeaksOf(i: Int, c: Clip): FloatArray? {
        val t = song.tracks[i]; val key = clipKey(t, c)
        clipPeaks[key]?.let { return it.takeIf { p -> p.isNotEmpty() } }
        clipPeaks[key] = FloatArray(0)
        val s = Song.fromJson(song.toJson()).also { it.tracks[i].apply {
            file = c.file; start = 0; cutStart = c.cutStart; cutEnd = c.cutEnd; repeat = c.repeat
            clips.clear(); holes.clear(); gains.clear(); eqs.clear(); fadeIn = 0; fadeOut = 0; echo = 0f; hall = 0f; mute = false } }
        val d = dir
        peakPool.execute {
            val len = Mixer(s, d, only = i).use { it.end(i) }
            val p = runCatching { trackPeaks(s, d, i, 0, len, (len / RATE * 60).toInt().coerceIn(8, 3000)) }.getOrNull() ?: return@execute
            runOnUiThread { clipPeaks[key] = p; trackViews[i]?.invalidate() }
        }
        return null
    }

    private fun head() = if (songLength > 0) seekPos.toFloat() / viewLen() else 0f
    /** Zeitachse der Spuren: Song plus Platz dahinter zum Verlängern/Verschieben (Export bleibt songLength). */
    private fun viewLen() = songLength + max(4L * STEPS * song.stepFrames().toLong(), songLength / 8)
    private fun moveHead() = waves.forEach { it.head = head() }

    private fun row(vararg vs: View) = LinearLayout(this).apply {
        vs.forEach { addView(it, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }) }
    }

    private fun small(label: String, color: Int, onClick: () -> Unit) =
        button3d(label, color, onClick).apply { textSize = 13f; setPadding(dp(4), dp(8), dp(4), dp(12)) }

    private fun hint(s: String) = TextView(this).apply { text = s; textSize = 13f; setTextColor(C.SLATE); setPadding(dp(4), 0, dp(4), 0) }

    private fun toast(s: String) = runOnUiThread { Toast.makeText(this, s, Toast.LENGTH_LONG).show() }

    private fun confirm(msg: String, ok: () -> Unit) {
        AlertDialog.Builder(this).setMessage(msg).setPositiveButton("Ja") { _, _ -> ok() }.setNegativeButton("Nein", null).show()
    }

    // --- Abspielen / Aufnehmen ---
    private fun busy() = player != null || recorder != null

    private val tick = object : Runnable {
        override fun run() {
            val p = recorder?.let { recFrom - recCount + it.frames } ?: player?.heard() ?: return
            seekPos = max(0L, p)
            val tenth = (seekPos * 10 / RATE).toInt()
            if (tenth > seek.max) seek.max = tenth
            seek.progress = tenth
            showTime()
            moveHead()
            if (p < 0) timeView.text = "Vorzähler … ${(-p * 4 / (16 * song.stepFrames())).toInt() + 1}"
            ui.postDelayed(this, 100)
        }
    }

    private fun startTick() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        updateTransport()
        ui.post(tick)
    }

    private var soloTrack = -1

    /** Nur Spur i ab der roten Linie hören (auch wenn stumm); nochmal = Stopp. */
    private fun playSolo(i: Int) {
        val was = soloTrack
        if (busy()) stopAll()
        if (was == i) { refresh(); return }
        if (seekPos >= songLength) seekPos = 0
        val p = Player(song, dir, only = i)
        player = p; soloTrack = i
        p.start(seekPos) { runOnUiThread { if (player === p) { stopAll(); refresh() } } }
        startTick(); refresh()
    }

    /** Spur i entfernen, die folgenden rücken nach oben; unten kommt eine leere dazu. */
    private fun deleteTrack(i: Int) {
        stopAll()
        confirm("Spur ${i + 1} „${song.tracks[i].name}“ löschen? Die Spuren darunter rücken nach oben. (Rückgängig geht)") {
            change { song.tracks.removeAt(i); song.tracks.add(Track("Spur")); renumber() }
        }
    }

    /** Leere Spur an Stelle i einfügen; die folgenden rücken nach unten (letzte muss frei sein). */
    private fun insertTrack(i: Int) {
        if (song.tracks.last().kind != Kind.EMPTY) { toast("Die letzte Spur ist belegt – erst eine Spur löschen"); return }
        stopAll()
        change { song.tracks.removeAt(song.tracks.size - 1); song.tracks.add(i, Track("Spur")); renumber() }
    }

    private fun renumber() = song.tracks.forEachIndexed { k, t -> if (t.kind == Kind.EMPTY && Regex("Spur( \\d+)?").matches(t.name)) t.name = "Spur ${k + 1}" }

    private fun play() {
        if (busy()) return
        if (seekPos >= songLength) seekPos = 0
        val p = Player(song, dir)
        player = p
        p.start(seekPos) { runOnUiThread { if (player === p) { stopAll(); seekPos = 0; refresh() } } }
        startTick()
    }

    private fun record(i: Int) {
        if (busy()) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1); return
        }
        val go = { if (android.os.Build.VERSION.SDK_INT < 29) startRecording(i) else
            AlertDialog.Builder(this).setTitle("Was aufnehmen?")
                .setItems(arrayOf("🎤  Mikrofon", "📱  Handy-Ton (was andere Apps gerade abspielen)")) { _, w ->
                    if (w == 0) startRecording(i) else {
                        capTrack = i
                        startActivityForResult(getSystemService(android.media.projection.MediaProjectionManager::class.java).createScreenCaptureIntent(), 5)
                    }
                }.show().lined()
        }
        if (song.tracks[i].kind != Kind.EMPTY) confirm("Spur ${i + 1} wird durch die neue Aufnahme ersetzt (Rückgängig geht). Weiter?") { go() }
        else go()
    }

    private var capTrack = -1

    /** Freigabe für den Handy-Ton erteilt: Dienst starten, dann aufnehmen. */
    private fun startCapture(code: Int, data: Intent) {
        CaptureService.onReady = { p -> runOnUiThread {
            if (p == null) toast("Handy-Ton-Aufnahme wurde nicht freigegeben") else startRecording(capTrack, p)
        } }
        startForegroundService(Intent(this, CaptureService::class.java).putExtra("code", code).putExtra("data", data))
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        if (res.firstOrNull() == PackageManager.PERMISSION_GRANTED) toast("Mikrofon erlaubt – bitte nochmal auf Aufnehmen tippen")
        else toast("Ohne Mikrofon-Erlaubnis keine Aufnahme")
    }

    private fun tmpFile() = File(dir, "aufnahme.tmp")

    private fun countIn() = prefs().getBoolean("countIn", true)
    private fun playAlong() = prefs().getBoolean("playAlong", false)

    private var humTrack = -1

    /** Summen: wie eine Mikrofon-Aufnahme (mit Vorzähler), danach wird daraus eine Melodie-Spur. */
    private fun hum(i: Int) {
        if (busy()) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1); return
        }
        humTrack = i
        startRecording(i)
        toast("Nach dem Vorzähler die Melodie summen oder auf „da-da“ singen, deutlich und nicht zu leise. Dann Stopp.")
    }

    /** KI-Arrangement: Ablauf zeigen, dann als neuen Song anlegen (Original bleibt). */
    private fun arrangeDialog() {
        stopAll()
        val (arr, plan) = Arrange.arrange(song) { i -> song.tracks[i].let { t -> max(0L, audioFrames(t) - t.cutStart - t.cutEnd) } }
        val roleName = mapOf("drums" to "Schlagzeug", "bass" to "Bass", "lead" to "Hauptstimme", "harmony" to "Begleitung", "texture" to "Klangteppich")
        val used = song.tracks.filter { it.kind != Kind.EMPTY && !it.mute }
        val text = "Deine Spuren:\n" + used.joinToString("\n") { "• ${it.name} → ${roleName[Arrange.roleOf(it)]}" } +
            "\n\nAblauf (${plan.last().to} Takte, ca. ${time((plan.last().to * STEPS * song.stepFrames()).toLong())}):\n" +
            plan.joinToString(" → ") { it.name } +
            "\n\nIntro ruhig, Refrains voller und etwas lauter, Schluss blendet aus. Kurze Aufnahmen werden geloopt, lange bleiben am Stück. Dein Song bleibt unverändert – das Arrangement wird ein neuer Song."
        AlertDialog.Builder(this).setTitle("✨ KI-Arrangement").setMessage(text)
            .setPositiveButton("Neuen Song erstellen") { _, _ ->
                val id = "song${System.currentTimeMillis()}"
                val nd = File(songsRoot(), id).apply { mkdirs() }
                for (t in arr.tracks) for (f in t.files()) File(dir, f).takeIf { it.exists() }?.copyTo(File(nd, f), overwrite = true)
                arr.rev = System.currentTimeMillis()
                File(nd, "song.json").writeText(arr.toJson().toString())
                openSong(id); refresh()
                toast("Arrangement erstellt ✓ – zum Original zurück über „Songs“")
            }.setNegativeButton("Abbrechen", null).show()
    }

    /** Begleitung: Stimmung wählen -> 2 neue Melodie-Spuren (Akkorde + Bass), so lang wie der Song (mind. 8 Takte). */
    private fun accompanimentDialog() {
        val free = song.tracks.indices.filter { song.tracks[it].kind == Kind.EMPTY }
        if (free.size < 2) { toast("Für die Begleitung müssen 2 Spuren frei sein"); return }
        val names = Accomp.STYLES.keys.toTypedArray()
        AlertDialog.Builder(this).setTitle("Begleitung – welche Stimmung?").setItems(names) { _, w ->
            val (ch, bs) = Accomp.make(names[w])
            val bar = STEPS * song.stepFrames()
            val total = max(8, ((songLength / bar).toInt() + 3) / 4 * 4)
            change {
                song.tracks[free[0]].apply { clear(); kind = Kind.MELODY; name = "Akkorde (${names[w]})"; instr = if (names[w] == "Rockig") 2 else 0; steps = ch; bars = total; vol = 0.55f }
                song.tracks[free[1]].apply { clear(); kind = Kind.MELODY; name = "Bass (${names[w]})"; instr = 1; steps = bs; bars = total; vol = 0.8f }
            }
            toast("Begleitung eingefügt – im Raster änderbar, Lautstärke im Mischpult")
        }.show().lined()
    }

    private fun humToMelody(i: Int, cut: Long) {
        val pcm = readPcm(tmpFile()); tmpFile().delete()
        val sf = song.stepFrames(); val bar = STEPS * sf
        val startBar = floor(recFrom / bar).toInt()
        val grid0 = (startBar * bar - recFrom + cut).toLong() // Stelle in der Aufnahme, an der dieser Takt beginnt
        val rows = Hum.toSteps(pcm, grid0, sf)
        if (rows == null) { toast("Keine Melodie erkannt – bitte lauter und deutlicher summen"); return }
        change {
            song.tracks[i].apply {
                clear(); kind = Kind.MELODY; name = "Gesummte Melodie"; instr = 0; steps = rows; this.startBar = startBar; bars = patBars()
            }
        }
        toast("Melodie erkannt ✓ – im Raster kannst du Töne verschieben und das Instrument wechseln")
    }

    private fun startRecording(i: Int, capture: android.media.projection.MediaProjection? = null) {
        val r = try { Recorder(tmpFile(), capture) } catch (e: Exception) { stopService(Intent(this, CaptureService::class.java)); toast("${e.message}"); return }
        if (capture != null) toast("Nimmt den Handy-Ton auf – jetzt die andere App abspielen lassen. Manche Apps (z. B. mit Kopierschutz) sperren das.")
        recTrack = i
        recFrom = seekPos
        recCount = if (countIn()) (STEPS * song.stepFrames()).toLong() else 0L // 1 Takt
        // die anderen Spuren laufen mit, damit man passend einspielen kann
        // Standard: nur Mikrofon; Song mitspielen nur auf Wunsch (mit Kopfhörern)
        if (playAlong() || recCount > 0 || Live.metronome)
            player = Player(song, dir, skip = i, countIn = recCount, silent = !playAlong()).also { it.start(recFrom - recCount) {} }
        r.start()
        recorder = r
        refresh()
        startTick()
    }

    private fun stopAll() {
        soloTrack = -1
        ui.removeCallbacks(tick)
        player?.stop(); player = null
        recorder?.let { r ->
            r.stop(); recorder = null
            if (r.fromPhone) stopService(Intent(this, CaptureService::class.java))
            val i = recTrack
            recTrack = -1
            val wasHum = humTrack == i; humTrack = -1
            if (r.frames > recCount + RATE / 10 && wasHum) {
                humToMelody(i, recCount + latency().toLong() * RATE / 1000)
            } else if (r.frames > recCount + RATE / 10) {
                snapshot()
                val t = song.tracks[i]
                val name = "a${System.currentTimeMillis()}.pcm"
                tmpFile().renameTo(File(dir, name))
                t.kind = Kind.AUDIO; t.file = name; t.start = recFrom; t.cutEnd = 0
                // Vorzähler und Verzögerung vorne wegschneiden
                t.cutStart = min(recCount + (if (r.fromPhone) 0L else latency().toLong()) * RATE / 1000, r.frames - 1)
                save()
            } else tmpFile().delete()
        }
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        refresh()
    }

    /** Ergebnis von Ziehen auf der Wellenform: 0 = verschieben, 1 = Anfang kürzen, 2 = Ende kürzen. */
    private fun applyDrag(t: Track, mode: Int, by: Long, alen: Long) {
        if (kotlin.math.abs(by) < RATE / 100) { refresh(); return }
        change {
            when {
                mode >= 3 -> t.clips.getOrNull(mode - 3)?.let { it.start = max(0L, it.start + by) } // Zusatz-Clip verschieben
                t.kind != Kind.AUDIO -> { // schon auf Takte gerastet; Ränder = Takte dazu/weg (Muster wiederholt sich)
                    val n = kotlin.math.round(by / (STEPS * song.stepFrames())).toInt()
                    when (mode) {
                        2 -> t.bars = (t.bars + n).coerceIn(1, 64)
                        1 -> { val k = maxOf(-t.startBar, t.bars - 64, min(t.bars - 1, n)); t.startBar += k; t.bars -= k }
                        else -> t.startBar = max(0, t.startBar + n)
                    }
                }
                t.repeat > 1 && mode != 0 -> { // Loop: Ränder = Wiederholungen dazu/weg
                    val one = alen / t.repeat; val n = kotlin.math.round(by.toDouble() / one).toInt()
                    if (mode == 2) t.repeat = max(1, t.repeat + n)
                    else { val k = maxOf(-(t.start / one).toInt(), min(t.repeat - 1, n)); t.repeat -= k; t.start += k * one }
                }
                mode == 0 -> { val d = max(-t.start, by); t.start += d; t.holes.forEach { it[0] += d; it[1] += d } }
                mode == 1 -> { val d = maxOf(-t.cutStart, -t.start, min(alen - RATE / 10, by)); t.cutStart += d; t.start += d }
                else -> t.cutEnd = max(0L, min(t.cutEnd - by, t.cutEnd + alen - RATE / 10))
            }
        }
    }

    /** Hauptaufnahme + Clips einer Spur zu einer Datei zusammenlegen (so, wie sie klingt, ohne Effekte/Lautstärke). Ohne Rückgängig-Punkt. */
    private fun flatten(i: Int) {
        val t = song.tracks[i]
        val s = Song.fromJson(song.toJson()).also { it.tracks[i].apply { mute = false; vol = 1f; pan = 0f; echo = 0f; hall = 0f; fadeIn = 0; fadeOut = 0 } }
        val file = "a${System.currentTimeMillis()}.pcm"
        val a = Mixer(s, dir, only = i).use { m ->
            val (a, b) = m.span(i); val n = (b - a).toInt(); val out = FloatArray(2 * max(1, n))
            m.render(a, out, n)
            writePcm(File(dir, file), ShortArray(n) { toPcm16((out[2 * it] + out[2 * it + 1]) / 2) })
            a
        }
        t.file = file; t.start = a; t.cutStart = 0; t.cutEnd = 0; t.repeat = 1; t.holes.clear(); t.gains.clear(); t.eqs.clear(); t.clips.clear()
    }

    private fun deleteRange(i: Int, a: Long, b: Long) {
        if (busy() || b - a < RATE / 50) { refresh(); return }
        fun t(f: Long) = "%d:%04.1f".format(Locale.GERMANY, f / RATE / 60, f % (60L * RATE) / RATE.toDouble())
        val tr = song.tracks[i]
        val audio = tr.kind == Kind.AUDIO
        fun ripple(cut: Boolean) {
            snapshot()
            if (tr.clips.isNotEmpty()) flatten(i) // Clips erst zu einer Aufnahme zusammenlegen
            val raw = readPcm(audioFile(dir, tr))
            val loop = tr.repeat > 1 // Loop erst zu einer Datei ausrollen
            val src = if (loop) expandRepeat(raw, tr) else raw
            val tt = if (loop) Track(tr.name).apply { start = tr.start; holes.addAll(tr.holes) } else tr
            val (pcm, start, holes) = rippleEdit(src, tt, a, b, cut)
            val file = "a${System.currentTimeMillis()}.pcm"
            writePcm(File(dir, file), pcm)
            tr.file = file; tr.start = start; tr.cutStart = 0; tr.cutEnd = 0; tr.repeat = 1; tr.holes.clear(); tr.holes.addAll(holes)
            save(); refresh()
        }
        val items = ArrayList<Pair<String, () -> Unit>>()
        items += "📋  Bereich kopieren" to { copyRange(i, a, b) }
        items += "🔇  Still machen (Rest bleibt an seinem Platz)" to { change { tr.holes += longArrayOf(a, b) } }
        if (audio) { items += "⇤  Herausschneiden (Rest rückt nach vorne)" to { ripple(true) }; items += "⇥  Lücke einfügen (Rest rückt nach hinten)" to { ripple(false) } }
        items += "🔊  Lauter (+3 dB)" to { change { tr.gains += doubleArrayOf(a.toDouble(), b.toDouble(), 1.4125) } }
        items += "🔉  Leiser (−3 dB)" to { change { tr.gains += doubleArrayOf(a.toDouble(), b.toDouble(), 0.7079) } }
        items += "🎚  Bereich bearbeiten (Lautstärke, Höhen, Tiefen) …" to { rangeDialog(i, a, b) }
        items += "✨  Effekt nur in diesem Bereich …" to { fxDialog(i, a, b) }
        if (audio) items += "⏪  Rückwärts abspielen (Bereich umdrehen)" to { // umgedreht als Clip an dieselbe Stelle, Original dort still
            val s = Song.fromJson(song.toJson()).also { it.tracks[i].apply { mute = false; vol = 1f; pan = 0f; echo = 0f; hall = 0f; fadeIn = 0; fadeOut = 0 } }
            thread {
                val n = (b - a).toInt(); val out = FloatArray(2 * n)
                Mixer(s, dir, only = i).use { it.render(a, out, n) }
                val f = "a${System.currentTimeMillis()}.pcm"; writePcm(File(dir, f), ShortArray(n) { toPcm16((out[2 * (n - 1 - it)] + out[2 * (n - 1 - it) + 1]) / 2) })
                runOnUiThread { change { tr.holes += longArrayOf(a, b); tr.clips += Clip(f, a) } }
            }
        }
        items += "✂  Als Schnipsel speichern (Bibliothek → Eigene) …" to { saveSnippet(i, a, b) }
        items += "↗  Einblenden im Bereich" to { change { tr.gains += doubleArrayOf(a.toDouble(), b.toDouble(), 0.0, 1.0) } }
        items += "↘  Ausblenden im Bereich" to { change { tr.gains += doubleArrayOf(a.toDouble(), b.toDouble(), 1.0, 0.0) } }
        val inside = { r: DoubleArray -> r[1] > a && r[0] < b }
        if (tr.gains.any(inside) || tr.eqs.any(inside) || tr.fxr.any(inside))
            items += "↺  Bearbeitungen im Bereich entfernen" to { change { tr.gains.removeAll(inside); tr.eqs.removeAll(inside); tr.fxr.removeAll(inside) } }
        AlertDialog.Builder(this).setTitle("Bereich ${t(a)} – ${t(b)} in Spur ${i + 1}")
            .setItems(items.map { it.first }.toTypedArray()) { _, w -> items[w].second() }
            .setNegativeButton("Abbrechen", null)
            .setOnDismissListener { refresh() } // Markierung entfernen
            .show().lined()
    }

    @Volatile private var probeAt: android.media.AudioTrack? = null
    /** „▶ Probe“: nochmal drücken = Stopp; Balken und Text zeigen, wie weit und wie lang. */
    private fun probe(btn: Button, bar: ProgressBar, info: TextView, render: () -> FloatArray) {
        if (probeAt != null) { probeAt = null; return } // Schleife unten hält an und gibt frei
        btn.text = "…"
        thread {
            val s = render(); val at = startOnce(s); probeAt = at
            val dur = s.size.toFloat() / RATE
            runOnUiThread { btn.text = "■ Stopp" }
            while (probeAt === at && at.playbackHeadPosition < s.size) {
                val t = at.playbackHeadPosition.toFloat() / RATE
                runOnUiThread { bar.progress = (t / dur * 1000).toInt(); info.text = "%.1f / %.1f s".format(t, dur) }
                Thread.sleep(50)
            }
            if (probeAt === at) probeAt = null
            runCatching { at.pause(); at.release() }
            runOnUiThread { btn.text = "▶ Probe"; bar.progress = 0; info.text = "Probe: %.1f s".format(dur) }
        }
    }
    private fun probeRow(box: LinearLayout): Pair<ProgressBar, TextView> {
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
        val info = TextView(this).apply { textSize = 12f; setTextColor(C.SLATE) }
        box.addView(row(bar, info).apply { (info.layoutParams as LinearLayout.LayoutParams).apply { width = WRAP_CONTENT; weight = 0f } }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        return bar to info
    }

    /** Effekt für einen Bereich wählen (Echo, Hall, Telefon, Verzerrung, Roboter, Tremolo), Stärke wählen, Probe hören, anwenden. */
    private fun fxDialog(i: Int, a: Long, b: Long) {
        var type = 1; var amt = 0.5
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        val strengths = listOf("leicht" to 0.3, "mittel" to 0.5, "stark" to 0.8)
        lateinit var paint: () -> Unit
        val fxBtns = (1 until FX_NAMES.size).map { k -> small("", C.SLATE) { type = k; paint() } }
        val stBtns = strengths.map { (n, v) -> small(n, C.SLATE) { amt = v; paint() } }
        paint = {
            fxBtns.forEachIndexed { j, btn -> btn.text = (if (j + 1 == type) "✓ " else "") + FX_NAMES[j + 1] }
            stBtns.forEachIndexed { j, btn -> btn.text = (if (strengths[j].second == amt) "✓ " else "") + strengths[j].first }
        }
        fxBtns.forEach { box.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) }) }
        box.addView(hint("Stärke:"))
        box.addView(row(*stBtns.toTypedArray()))
        paint()
        val (bar, info) = probeRow(box)
        val dlg = AlertDialog.Builder(this).setTitle("✨ Effekt ${time(a)} – ${time(b)}").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Anwenden") { _, _ -> change { song.tracks[i].fxr += doubleArrayOf(a.toDouble(), b.toDouble(), type.toDouble(), amt) } }
            .setNeutralButton("▶ Probe", null).setNegativeButton("Abbrechen", null).show()
        dlg.setOnDismissListener { probeAt = null }
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).let { pb -> pb.setOnClickListener { // Probe: Bereich (+1 s Ausklang) solo, Dialog bleibt offen
            val s = Song.fromJson(song.toJson()).also { it.tracks[i].fxr += doubleArrayOf(a.toDouble(), b.toDouble(), type.toDouble(), amt) }
            probe(pb, bar, info) {
                val n = min(b - a + RATE, 15L * RATE).toInt(); val out = FloatArray(2 * n)
                Mixer(s, dir, only = i).use { it.render(a, out, n) }
                FloatArray(n) { (out[2 * it] + out[2 * it + 1]) / 2 }
            }
        } }
    }

    /** Bereich gezielt bearbeiten: Lautstärke in dB, Tiefen und Höhen. „▶ Probe“ spielt den Bereich solo (höchstens 15 s). */
    private fun rangeDialog(i: Int, a: Long, b: Long) {
        val tr = song.tracks[i]
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        val db = { v: Int -> if (v == 0) "unverändert" else (if (v > 0) "+" else "") + "$v dB" }
        val vol = slider(box, "Lautstärke", -24, 12, 0, fmt = db)
        val bass = slider(box, "Tiefen (Bass, Wärme)", -12, 12, 0, fmt = db)
        val treb = slider(box, "Höhen (Klarheit, Zischen)", -12, 12, 0, fmt = db)
        box.addView(hint("Höhen runter = weniger Zischen/Rauschen, Tiefen runter = weniger Brummen/Dröhnen. Mehrfach anwendbar, „Zurück“ macht es rückgängig."))
        val (bar, info) = probeRow(box)
        fun apply(t: Track) {
            if (vol.progress != 0) t.gains += doubleArrayOf(a.toDouble(), b.toDouble(), Math.pow(10.0, vol.progress / 20.0))
            if (bass.progress != 0 || treb.progress != 0) t.eqs += doubleArrayOf(a.toDouble(), b.toDouble(), bass.progress.toDouble(), treb.progress.toDouble())
        }
        val dlg = AlertDialog.Builder(this).setTitle("🎚 Bereich ${time(a)} – ${time(b)}").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Anwenden") { _, _ -> change { apply(tr) } }
            .setNeutralButton("▶ Probe", null).setNegativeButton("Abbrechen", null).show()
        dlg.setOnDismissListener { probeAt = null }
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).let { pb -> pb.setOnClickListener { // Probe, Dialog bleibt offen
            val s = Song.fromJson(song.toJson()).also { apply(it.tracks[i]) }
            probe(pb, bar, info) {
                val n = min(b - a, 15L * RATE).toInt(); val out = FloatArray(2 * n)
                Mixer(s, dir, only = i).use { it.render(a, out, n) }
                FloatArray(n) { (out[2 * it] + out[2 * it + 1]) / 2 }
            }
        } }
    }

    /** Bereich so, wie er klingt, als WAV in die Bibliothek (Eigene/Schnipsel …) – danach überall einfügbar. */
    private fun saveSnippet(i: Int, a: Long, b: Long) {
        val lib = library() ?: return
        val input = EditText(this).apply { setText("Refrain"); selectAll() }
        AlertDialog.Builder(this).setTitle("Name des Schnipsels").setView(input).setPositiveButton("Speichern") { _, _ ->
            val name = input.text.toString().replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().ifEmpty { "Schnipsel" }
            val s = Song.fromJson(song.toJson()).also { it.tracks[i].apply { mute = false; vol = 1f; pan = 0f } }
            toast("Speichert …")
            thread {
                try {
                    val n = (b - a).toInt(); val out = FloatArray(2 * n)
                    Mixer(s, dir, only = i).use { it.render(a, out, n) }
                    val tmp = File(cacheDir, "schnipsel.wav")
                    tmp.outputStream().buffered().use { o -> o.write(wavHeader(n.toLong(), 1)); for (k in 0 until n) { val v = toPcm16((out[2 * k] + out[2 * k + 1]) / 2).toInt(); o.write(v and 0xFF); o.write(v shr 8 and 0xFF) } }
                    lib.upload("Eigene/Schnipsel $name.wav", tmp); tmp.delete()
                    toast("Schnipsel „$name“ gespeichert ✓ – lange drücken → „Schnipsel hier einfügen“")
                } catch (e: Exception) { toast("Speichern fehlgeschlagen: ${e.message}") }
            }
        }.setNegativeButton("Abbrechen", null).show()
    }

    /** Gespeicherte Schnipsel zur Auswahl; der gewählte kommt an die rote Linie (in Aufnahme-Spuren als Clip). */
    private fun snippetDialog(i: Int) {
        val lib = library() ?: return
        thread {
            val list = runCatching { lib.list().filter { it.startsWith("Eigene/Schnipsel ") } }.getOrElse { toast("Bibliothek nicht erreichbar"); return@thread }
            runOnUiThread {
                if (list.isEmpty()) { toast("Noch keine Schnipsel – Bereich markieren → „Als Schnipsel speichern“"); return@runOnUiThread }
                AlertDialog.Builder(this).setTitle("✂ Schnipsel einfügen")
                    .setItems(list.map { it.removePrefix("Eigene/Schnipsel ").substringBeforeLast('.') }.toTypedArray()) { _, w -> insertFromLibrary(lib, i, list[w]) }
                    .setNegativeButton("Abbrechen", null).show().lined()
            }
        }
    }

    // --- Radio (laut.fm): Sender suchen, anhören, aufnehmen ---
    private val laut = "https://api.laut.fm"
    private var radioPlayer: android.media.MediaPlayer? = null
    private fun stopRadio() { radioPlayer?.release(); radioPlayer = null }

    private fun getJson(url: String): String = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).run {
        connectTimeout = 10_000; readTimeout = 15_000; setRequestProperty("User-Agent", "SoundClaude") // Radio-Browser wünscht einen Namen
        try { inputStream.bufferedReader().readText() } finally { disconnect() }
    }

    /**
     * laut.fm-Suche findet nur ganze Wörter und bei mehreren Wörtern oft nichts. Darum zusätzlich jedes Wort einzeln und
     * den Sendernamen direkt (klein, ohne Leerzeichen); Treffer mit mehr passenden Wörtern zuerst (wie im Web).
     */
    private fun lautSearch(term: String): List<org.json.JSONObject> {
        val words = term.lowercase().split(Regex("\\s+")).filter { it.length >= 2 }
        val seen = LinkedHashMap<String, org.json.JSONObject>()
        fun add(l: List<org.json.JSONObject>) = l.forEach { s -> val n = s.optString("name"); if (n.isNotEmpty() && n !in seen) seen[n] = s }
        fun find(q: String) = runCatching {
            val res = org.json.JSONObject(getJson("$laut/search/stations?query=${java.net.URLEncoder.encode(q, "UTF-8")}&limit=30")).optJSONArray("results") ?: org.json.JSONArray()
            (0 until res.length()).flatMap { k -> res.getJSONObject(k).optJSONArray("items")?.let { a -> (0 until a.length()).mapNotNull { a.getJSONObject(it).optJSONObject("station") } } ?: emptyList() }
        }.getOrDefault(emptyList())
        add(find(term))
        val joined = words.joinToString("").replace(Regex("[^a-z0-9_]"), "")
        if (joined.isNotEmpty()) add(runCatching { listOf(org.json.JSONObject(getJson("$laut/station/$joined"))) }.getOrDefault(emptyList()))
        if (words.size > 1) for (w in words.sortedByDescending { it.length }) add(find(w))
        fun score(s: org.json.JSONObject) = words.count { (s.optString("name") + " " + s.optString("display_name")).lowercase().contains(it) }
        return seen.values.sortedByDescending { score(it) }.take(40)
    }

    /** Ein Radiosender, egal aus welcher Quelle (laut.fm, Radio-Browser, eigene Adresse). */
    private class Station(val src: String, val id: String, val name: String, val info: String, val url: String)

    private val rb = "https://de1.api.radio-browser.info/json"

    // Musikrichtungen: Beschriftung, Suchwort für laut.fm, Stichwort für Radio-Browser (wie im Web)
    private val genres = listOf(listOf("Hits", "hits", "hits"), listOf("Pop", "pop", "pop"), listOf("Rock", "rock", "rock"), listOf("NDW", "ndw", "ndw"),
        listOf("Schlager", "schlager", "schlager"), listOf("70er", "70er", "70s"), listOf("80er", "80er", "80s"), listOf("90er", "90er", "90s"),
        listOf("2000er", "2000er", "2000s"), listOf("Oldies", "oldies", "oldies"), listOf("Dance", "dance", "dance"), listOf("House", "house", "house"),
        listOf("Techno", "techno", "techno"), listOf("Trance", "trance", "trance"), listOf("Electro", "electro", "electronic"), listOf("Hip-Hop", "hiphop", "hiphop"),
        listOf("Rap", "rap", "rap"), listOf("R&B / Soul", "soul", "soul"), listOf("Funk", "funk", "funk"), listOf("Reggae", "reggae", "reggae"),
        listOf("Metal", "metal", "metal"), listOf("Punk", "punk", "punk"), listOf("Indie", "indie", "indie"), listOf("Blues", "blues", "blues"),
        listOf("Jazz", "jazz", "jazz"), listOf("Country", "country", "country"), listOf("Latin", "latin", "latin"), listOf("Chill", "chillout", "chillout"),
        listOf("Lounge", "lounge", "lounge"), listOf("Ambient", "ambient", "ambient"), listOf("Klassik", "klassik", "classical"), listOf("Filmmusik", "soundtrack", "soundtrack"),
        listOf("Deutsch", "deutsch", "deutsch"), listOf("Kinder", "kinder", "kids"), listOf("Weihnachten", "weihnachten", "christmas"))

    private fun rbSearch(term: String, tag: String?): List<Station> {
        val q = if (tag != null) "tag=${java.net.URLEncoder.encode(tag, "UTF-8")}&tagExact=true" else "name=${java.net.URLEncoder.encode(term, "UTF-8")}"
        val a = org.json.JSONArray(getJson("$rb/stations/search?$q&limit=60&hidebroken=true&order=clickcount&reverse=true"))
        return (0 until a.length()).map { a.getJSONObject(it) }
            .filter { it.optInt("hls") == 0 && Regex("^(MP3|AAC\\+?)$", RegexOption.IGNORE_CASE).matches(it.optString("codec")) && it.optString("url_resolved").isNotEmpty() } // HLS lässt sich so nicht mitschneiden
            .take(40).map { s ->
                val tags = s.optString("tags").split(',').filter { it.isNotBlank() }.take(4).joinToString(", ")
                Station("rb", s.optString("stationuuid"), s.optString("name").trim(),
                    listOf(s.optString("country"), tags, "${s.optString("codec")} ${s.optInt("bitrate").takeIf { it > 0 } ?: "?"} kbit/s").filter { it.isNotBlank() }.joinToString(" – "),
                    s.optString("url_resolved"))
            }
    }

    private fun radioDialog(i: Int) {
        var src = prefs().getString("radioSrc", "laut")!!
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        val q = EditText(this).apply { hint = "Sender oder Musikrichtung suchen …"; setSingleLine(); imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lateinit var dlg: AlertDialog
        fun playBtn(url: String): Button {
            lateinit var play: Button
            play = small("▶", C.SLATE) {
                if (radioPlayer != null && play.text == "■") { stopRadio(); play.text = "▶"; return@small }
                stopRadio(); play.text = "…"
                radioPlayer = android.media.MediaPlayer().apply {
                    setDataSource(url); setOnPreparedListener { it.start(); play.text = "■" }
                    setOnErrorListener { _, _, _ -> play.text = "▶"; toast("Sender spielt nicht"); true }; prepareAsync()
                }
            }
            return play
        }
        fun search(term: String, g: List<String>? = null) {
            if (src == "url") return
            list.removeAllViews(); list.addView(hint("sucht …"))
            thread {
                val st = runCatching {
                    if (src == "laut") lautSearch(g?.get(1) ?: term).map { s ->
                        val gs = s.optJSONArray("genres")?.let { a -> (0 until a.length()).joinToString(", ") { a.getString(it) } } ?: ""
                        Station("laut", s.optString("name"), s.optString("display_name"), gs, s.optString("stream_url"))
                    } else rbSearch(term, g?.get(2))
                }.getOrElse { runOnUiThread { list.removeAllViews(); list.addView(hint("Quelle nicht erreichbar: ${it.message}")) }; return@thread }
                runOnUiThread {
                    list.removeAllViews()
                    if (st.isEmpty()) list.addView(hint("Nichts gefunden."))
                    for (s in st) list.addView(LinearLayout(this).apply {
                        gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6))
                        addView(TextView(context).apply { text = "${s.name}\n${s.info}"; setTextColor(C.TEXT); textSize = 14f }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                        addView(playBtn(s.url)); addView(small("● Auf", C.RED) { stopRadio(); dlg.dismiss(); radioRecord(i, s) })
                    })
                }
            }
        }
        q.setOnEditorActionListener { _, _, _ -> search(q.text.toString().ifBlank { "hits" }); true }
        // Musikrichtungen: gleich große Knöpfe, 3 je Zeile
        val grid = android.widget.GridLayout(this).apply { columnCount = 3 }
        for (g in genres) grid.addView(small(g[0], C.SLATE) { q.setText(g[0]); search(g[0], g) }, android.widget.GridLayout.LayoutParams(
            android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f), android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f)).apply { width = 0; setMargins(dp(2), dp(2), dp(2), dp(2)) })
        // eigene Stream-Adresse
        val url = EditText(this).apply { hint = "https://… Adresse eines MP3- oder AAC-Streams"; setSingleLine(); inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI }
        val own = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(url)
            addView(row(small("▶ Anhören", C.SLATE) { stopRadio(); radioPlayer = android.media.MediaPlayer().apply {
                    runCatching { setDataSource(url.text.toString()); setOnPreparedListener { it.start() }; setOnErrorListener { _, _, _ -> toast("Spielt nicht"); true }; prepareAsync() } } },
                small("● Aufnehmen", C.RED) {
                    val u = url.text.toString().trim()
                    if (!Regex("^https?://.+").matches(u)) { toast("Bitte eine Adresse mit http:// oder https:// eingeben"); return@small }
                    stopRadio(); dlg.dismiss(); radioRecord(i, Station("url", "", "Radio", "", u))
                }))
            addView(hint("Stream-Adressen findest du oft auf der Webseite des Senders („Webradio“, „Stream“, „.mp3“, „.m3u“ – bei .m3u die Adresse darin nehmen)."))
        }
        val tabs = LinearLayout(this)
        fun setSrc(v: String) {
            src = v; prefs().edit().putString("radioSrc", v).apply()
            tabs.removeAllViews()
            for ((k, n) in listOf("laut" to "laut.fm", "rb" to "Radio-Browser", "url" to "Eigene Adresse"))
                tabs.addView(small((if (k == src) "✓ " else "") + n, if (k == src) C.MAIN else C.SLATE) { setSrc(k) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            val isUrl = src == "url"
            own.visibility = if (isUrl) View.VISIBLE else View.GONE
            for (v in listOf(q, grid, list)) v.visibility = if (isUrl) View.GONE else View.VISIBLE
            if (!isUrl) search(q.text.toString().ifBlank { "hits" }, genres.find { it[0] == q.text.toString() })
        }
        box.addView(tabs); box.addView(q); box.addView(grid); box.addView(list); box.addView(own)
        box.addView(hint("Aufnahmen nur für dich privat verwenden – nicht veröffentlichen oder per Anhör-Link weitergeben."))
        dlg = AlertDialog.Builder(this).setTitle("📻 Radio aufnehmen").setView(ScrollView(this).apply { addView(box) })
            .setNegativeButton("Schließen", null).setOnDismissListener { stopRadio() }.show()
        setSrc(src)
    }

    /** Stream mitschneiden (MP3-Bytes in eine Datei), beim Stopp dekodieren und als Aufnahme-Spur an die rote Linie setzen. */
    private fun radioRecord(i: Int, st: Station) {
        val station = st.name; val url = st.url
        val at = seekPos; val file = File(cacheDir, "radio.mp3"); var stop = false; var bytes = 0L; val t0 = System.currentTimeMillis()
        var title = station
        val info = TextView(this).apply { text = "verbindet …"; setTextColor(C.TEXT); setPadding(dp(20), dp(12), dp(20), dp(4)) }
        // Mithören: der Sender läuft parallel über eine zweite Verbindung
        val mon = runCatching { android.media.MediaPlayer().apply { setDataSource(url); setOnPreparedListener { it.start() }; setOnErrorListener { _, _, _ -> true }; prepareAsync() } }.getOrNull()
        var muted = false
        val dlg = AlertDialog.Builder(this).setTitle("● Radio-Aufnahme: $station").setView(info).setCancelable(false)
            .setPositiveButton("■ Stopp") { _, _ -> stop = true }.setNeutralButton("🔊 Mithören an", null)
            .setOnDismissListener { runCatching { mon?.stop() }; mon?.release() }.show()
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).let { b -> b.setOnClickListener {
            muted = !muted; mon?.setVolume(if (muted) 0f else 1f, if (muted) 0f else 1f); b.text = if (muted) "🔇 Mithören aus" else "🔊 Mithören an" } }
        if (st.src == "laut") thread { runCatching { org.json.JSONObject(getJson("$laut/station/${st.id}/current_song")).let { s ->
            val artist = s.optJSONObject("artist")?.optString("name").orEmpty(); title = (if (artist.isNotEmpty()) "$artist – " else "") + s.optString("title", station) } } }
        val tick = object : Runnable { override fun run() {
            if (stop || !dlg.isShowing) return
            info.text = "$title\n${time((System.currentTimeMillis() - t0) * RATE / 1000)} · %.1f MB\n(mit „Stopp“ beenden)".format(Locale.GERMANY, bytes / 1e6)
            ui.postDelayed(this, 500) } }
        ui.post(tick)
        thread {
            try {
                val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 10_000; c.readTimeout = 20_000; c.setRequestProperty("User-Agent", "SoundClaude")
                c.inputStream.use { input -> file.outputStream().use { out ->
                    val buf = ByteArray(16384)
                    while (!stop && bytes < 120_000_000) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n); bytes += n } // max. ca. 2 Stunden
                } }
                c.disconnect()
            } catch (e: Exception) { if (!stop) { runOnUiThread { dlg.dismiss() }; toast("Radio-Aufnahme abgebrochen: ${e.message}"); return@thread } }
            runOnUiThread { dlg.dismiss() }
            if (bytes < 20_000) { toast("Zu kurz aufgenommen"); return@thread }
            toast("Wandelt um …")
            try {
                val (l, r) = decodeStereo(this, Uri.fromFile(file)); file.delete()
                val pcm = half(l, r, 1); val name = "a${System.currentTimeMillis()}.pcm"; writePcm(File(dir, name), pcm)
                runOnUiThread {
                    change { song.tracks[i].apply { clear(); kind = Kind.AUDIO; this.file = name; start = at; this.name = title.take(60) } }
                    AlertDialog.Builder(this).setTitle("Radio-Aufnahme da ✓")
                        .setMessage("Jetzt per KI in einzelne Instrumente trennen (Gesang, Schlagzeug, Bass … je eine Spur)? Oder später: lange auf die Spur drücken → „KI-Trennung dieser Spur“.")
                        .setPositiveButton("Trennen") { _, _ -> separateTrack(i) }.setNegativeButton("Später", null).show()
                }
            } catch (e: Exception) { toast("Umwandeln fehlgeschlagen: ${e.message}") }
        }
    }

    /** Trennlinien zwischen den Einträgen einer Auswahlliste. */
    private fun AlertDialog.lined() = apply { listView?.apply { divider = ColorDrawable(C.SLATE); dividerHeight = dp(1) } }

    private var clip: ShortArray? = null // „Bereich kopieren“: so, wie er klingt (mit Effekten), mono
    private var clipFrom = -1 // Spur, aus der kopiert wurde – Einfügen landet wieder dort

    private fun copyRange(i: Int, a: Long, b: Long) {
        if (b - a < RATE / 50) return
        val s = Song.fromJson(song.toJson()).also { it.tracks[i].apply { mute = false; vol = 1f; pan = 0f } }
        thread {
            val n = (b - a).toInt(); val out = FloatArray(2 * n)
            Mixer(s, dir, only = i).use { it.render(a, out, n) }
            clip = ShortArray(n) { toPcm16((out[2 * it] + out[2 * it + 1]) / 2) }; clipFrom = i
            toast("Bereich kopiert – lange auf eine Stelle drücken, dann „Kopierten Bereich hier einfügen“")
        }
    }

    /** Mehrere Spuren zu einer Aufnahme mischen; die übrigen werden geleert. */
    private fun mergeDialog() {
        stopAll()
        val used = song.tracks.indices.filter { song.tracks[it].kind != Kind.EMPTY }
        val checked = BooleanArray(used.size) { true }
        AlertDialog.Builder(this).setTitle("Spuren zusammenfassen")
            .setMultiChoiceItems(used.map { "${it + 1}. ${song.tracks[it].name}" }.toTypedArray(), checked) { _, w, on -> checked[w] = on }
            .setPositiveButton("Zusammenfassen") { _, _ ->
                val idx = used.filterIndexed { k, _ -> checked[k] }
                if (idx.size < 2) { toast("Mindestens 2 Spuren wählen"); return@setPositiveButton }
                toast("Mische …")
                thread {
                    val (pcm, start) = bounce(song, dir, idx)
                    val file = "a${System.currentTimeMillis()}.pcm"
                    writePcm(File(dir, file), pcm)
                    runOnUiThread {
                        change {
                            idx.drop(1).forEach { song.tracks[it].clear() }
                            song.tracks[idx[0]].apply { clear(); name = "Zusammengefasst"; kind = Kind.AUDIO; this.file = file; this.start = start; vol = 1f }
                        }
                    }
                }
            }
            .setNegativeButton("Abbrechen", null).show()
    }

    // --- Datei importieren ---
    private fun pickImport(i: Int) {
        stopAll()
        importTrack = i
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/*", "video/*")), 3)
    }

    private fun doImport(uri: Uri) {
        val modes = arrayOf("Als eine Spur", "Links und rechts getrennt (2 Spuren)", "Gesang/Mitte und Begleitung getrennt (2 Spuren)",
            "🤖 KI: in Instrumente trennen (4 oder 6 Spuren, dauert ca. 5–15 min)")
        AlertDialog.Builder(this).setTitle("Wie importieren?").setItems(modes) { _, m -> if (m == 3) separate(uri) else doImport(uri, m) }.show()
    }

    /** KI-Trennung: Datei zum Webspace, dort rechnet eine GitHub-Aktion (Demucs); danach 4 Spuren einfügen. */
    private fun separate(uri: Uri) {
        val name = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: ""
        val ext = name.substringAfterLast('.', "").lowercase().ifEmpty {
            android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(contentResolver.getType(uri)) ?: "mp3" }
        val first = importTrack; val at = seekPos
        askSix { mode, need -> separate(first, at, ext, mode, need) { f -> contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } } } }
    }

    /** Frage: wie fein trennen? (Modus, Anzahl Spuren) */
    private fun askSix(then: (String, Int) -> Unit) {
        val m = Separator.MODES
        AlertDialog.Builder(this).setTitle("🤖 KI-Trennung – wie fein?")
            .setItems(m.map { it.third }.toTypedArray()) { _, w -> then(m[w].first, m[w].second) }
            .setNegativeButton("Abbrechen", null).show().lined()
        toast("Läuft auf dem Server, einige Minuten. Kick/Snare/Becken und Töne/Geräusche teilt SoundClaude selbst auf.")
    }

    /** Vorhandene Aufnahme-Spur per KI trennen: Spur wird durch „Gesang“ ersetzt, 3 freie Spuren bekommen den Rest (Rückgängig geht). */
    private fun separateTrack(i: Int) {
        val t = song.tracks[i]
        val s = Song.fromJson(song.toJson()).also { it.tracks[i].apply { mute = false; vol = 1f; pan = 0f } }
        val a = Mixer(s, dir, only = i).use { it.span(i).first } // frühester Clip
        askSix { mode, need -> separate(i, a, "wav", mode, need) { f ->
            Mixer(s, dir, only = i).use { m ->
                val len = m.end(i) - a; val n = 65536; val out = FloatArray(2 * n)
                f.outputStream().buffered().use { o ->
                    o.write(wavHeader(len, 1))
                    var pos = 0L
                    while (pos < len) {
                        val k = min(n.toLong(), len - pos).toInt()
                        m.render(a + pos, out, k)
                        for (j in 0 until k) { val v = toPcm16((out[2 * j] + out[2 * j + 1]) / 2).toInt(); o.write(v and 0xFF); o.write(v shr 8 and 0xFF) }
                        pos += k
                    }
                }
            }
        } }
    }

    private fun separate(first: Int, at: Long, ext: String, mode: String, need: Int, fill: (File) -> Unit) {
        fun targets() = listOf(first) + song.tracks.indices.filter { it != first && song.tracks[it].kind == Kind.EMPTY }
        if (targets().size < need) { toast("Für die KI-Trennung müssen $need Spuren frei sein (die getrennte Spur zählt mit)"); return }
        val p = prefs()
        if ((p.getString("ncServer", "") ?: "").isEmpty()) { toast("Bitte zuerst den Nextcloud-Abgleich einrichten (gleicher Zugang)"); return }
        val sep = Separator(p.getString("libSite", "https://musik.3dib.de")!!, p.getString("ncUser", "")!!, p.getString("ncPass", "")!!)
        val song0 = song
        // Fortschritt: Balken + Text; „Ausblenden“ lässt die Trennung weiterlaufen
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; isIndeterminate = true }
        val info = TextView(this).apply { text = "Lädt hoch …"; setTextColor(C.TEXT); setPadding(0, dp(8), 0, 0) }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), 0); addView(bar); addView(info) }
        val dlg = AlertDialog.Builder(this).setTitle("KI-Trennung").setView(box).setCancelable(false)
            .setPositiveButton("Ausblenden") { _, _ -> toast("Läuft weiter – App bitte offen lassen") }.show()
        fun show(pct: Int?, text: String) = runOnUiThread {
            if (pct == null) bar.isIndeterminate = true else { bar.isIndeterminate = false; bar.progress = pct }
            info.text = text
        }
        thread {
            val tmp = File(cacheDir, "sep_in.$ext"); val got = ArrayList<File>()
            try {
                fill(tmp)
                val job = sep.start(tmp, ext, mode); tmp.delete()
                var stems = emptySet<String>()
                val t0 = System.currentTimeMillis()
                show(null, "Server startet … (ca. 1 min)")
                while (true) {
                    Thread.sleep(10_000)
                    if (System.currentTimeMillis() - t0 > 50 * 60_000) error("dauert zu lange – bitte später nochmal")
                    val st = try { sep.state(job) } catch (e: Exception) { continue } // kurzer Netzaussetzer: weiter warten
                    if (st.optString("state") == "fehler") error(st.optString("msg", "fehlgeschlagen"))
                    if (st.optString("state") == "fertig") { stems = st.optJSONArray("stems")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet(); break }
                    if (st.optString("state") == "laeuft") {
                        val pct = st.optInt("pct"); val ran = st.optLong("now") - st.optLong("started")
                        val rest = if (pct >= 3 && st.has("started")) ran * (100 - pct) / pct else -1L
                        show(pct, "$pct %" + when { rest < 0 -> ""; rest < 60 -> " · noch < 1 min"; else -> " · noch ca. ${(rest + 30) / 60} min" })
                    }
                }
                show(100, "Lädt die Spuren …")
                val parts = Separator.STEMS.filter { "${it.first}.mp3" in stems }.map { (f, label) ->
                    val mp3 = File(cacheDir, "sep_$f.mp3").also { got += it }
                    sep.download(job, "$f.mp3", mp3)
                    val (l, r) = decodeStereo(this, Uri.fromFile(mp3))
                    label to half(l, r, 1)
                }
                try { sep.remove(job) } catch (_: Exception) {}
                runOnUiThread {
                    dlg.dismiss()
                    val tg = targets()
                    when {
                        song !== song0 -> toast("KI-Trennung fertig, aber inzwischen ist ein anderer Song offen – bitte im richtigen Song nochmal starten")
                        tg.size < parts.size -> toast("KI-Trennung fertig, aber es sind keine ${parts.size} Spuren mehr frei")
                        else -> change {
                            parts.forEachIndexed { k, (label, pcm) ->
                                val n = "a${System.currentTimeMillis()}_$k.pcm"; writePcm(File(dir, n), pcm)
                                song.tracks[tg[k]].apply { clear(); kind = Kind.AUDIO; file = n; start = at; this.name = label }
                            }
                        }
                    }
                }
            } catch (e: Exception) { runOnUiThread { dlg.dismiss() }; toast("KI-Trennung: ${e.message}") }
            tmp.delete(); got.forEach { it.delete() }
        }
    }

    private fun doImport(uri: Uri, mode: Int) {
        val first = importTrack
        val free = song.tracks.indices.filter { it != first && song.tracks[it].kind == Kind.EMPTY }
        if (mode > 0 && free.isEmpty()) { toast("Für 2 Spuren muss noch eine weitere Spur frei sein"); return }
        toast("Lade Datei … bitte warten")
        thread {
            val files = ArrayList<String>()
            try {
                val (l, r) = decodeStereo(this, uri)
                val parts = when (mode) {
                    0 -> listOf("Import" to half(l, r, 1))
                    1 -> listOf("Links" to l, "Rechts" to r)
                    // shortcut: Mitte/Seiten trennt nur, was im Stereo-Bild mittig liegt; echtes Gesang/Instrument-Trennen bräuchte ein KI-Modell
                    else -> listOf("Mitte (Gesang)" to half(l, r, 1), "Seiten (Begleitung)" to half(l, r, -1))
                }
                parts.forEachIndexed { k, (_, pcm) -> val n = "a${System.currentTimeMillis()}_$k.pcm"; writePcm(File(dir, n), pcm); files += n }
                val bpm = if (parts[0].second.size > 8 * RATE) Dsp.detectBpm(parts[0].second) else null
                runOnUiThread {
                    if (bpm != null && abs(bpm - song.bpm) >= 2) AlertDialog.Builder(this).setTitle("Tempo erkannt: etwa $bpm BPM")
                        .setMessage("Dein Song steht auf ${song.bpm} BPM. Song-Tempo übernehmen? Dann passen Schlagzeug, Raster und Metronom zur importierten Musik.")
                        .setPositiveButton("Übernehmen") { _, _ -> change { song.bpm = bpm } }.setNegativeButton("Nein", null).show()
                    change {
                        val targets = listOf(first) + free
                        parts.forEachIndexed { k, (label, _) ->
                            song.tracks[targets[k]].apply {
                                kind = Kind.AUDIO; file = files[k]; start = seekPos; cutStart = 0; cutEnd = 0
                                if (mode > 0) name = label
                            }
                        }
                    }
                }
            } catch (e: Exception) { files.forEach { File(dir, it).delete() }; toast("Import fehlgeschlagen: ${e.message}") }
        }
    }

    // --- Sound-Bibliothek (Ordner „bibliothek“ auf musik.3dib.de, gleiche wie im Browser) ---
    // ---------- Eigenes Instrument aus mehreren Einzeltönen (wie im Web) ----------
    /** Töne setzen; der Ton nahe C4 bleibt zusätzlich als Einzelton eingetragen (ältere Versionen spielen damit). */
    private fun setSamples(t: Track, list: List<Smp>, name: String) {
        val l = list.sortedBy { it.root }; t.samples.clear(); t.samples += l
        val mid = l.minByOrNull { kotlin.math.abs(kotlin.math.ln(it.root / 261.63)) }
        if (mid == null) { t.sample = ""; t.sampleName = ""; t.sampleRoot = 0.0 } else { t.sample = mid.file; t.sampleRoot = mid.root; t.sampleName = name.ifBlank { "Eigenes Instrument" } }
    }
    private var toneSeq = 0
    /** Ton aus der Bibliothek in den Song-Ordner holen (im Hintergrund aufrufen). */
    private fun loadTone(lib: Library, name: String): Smp {
        val pcm = synchronized(previewCache) { previewCache[name] } ?: run {
            val tmp = File(cacheDir, "ton_${Thread.currentThread().id}"); lib.download(name, tmp)
            decodeStereo(this, Uri.fromFile(tmp)).let { (l, r) -> half(l, r, 1) }.also { tmp.delete(); synchronized(previewCache) { previewCache[name] = it } }
        }
        val file = "smp${System.currentTimeMillis()}_${toneSeq++}.pcm"; writePcm(File(dir, file), pcm)
        val base = name.substringAfter('/').substringBeforeLast('.'); val own = base.substringAfter(" – ", "") // gespeichert: Ton steht vorn („Cis4 …“)
        return Smp(file, Synth.rootOf(own.ifEmpty { name }, pcm), own.ifEmpty { base })
    }
    /** Gespeicherte eigene Instrumente: Bibliothek „Instrumente/<Name> – <Ton>.wav“. */
    private fun savedInstruments(all: List<String>) = all.filter { it.startsWith("Instrumente/") && it.contains(" – ") }
        .map { it.substringAfter('/').substringBefore(" – ") }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)

    private fun instrumentDialog(i: Int, onDone: () -> Unit = {}) {
        val t = song.tracks[i]; val lib = library() ?: return
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        box.addView(hint("Jede Taste nimmt den Ton mit der nächsten Höhe und stimmt ihn nur wenig um – das klingt natürlicher als ein einzelner, weit verbogener Ton. Am besten Töne vom selben Instrument in verschiedenen Höhen. Die Tonhöhe wird aus dem Namen („C4“) oder dem Klang erkannt."))
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val nameIn = EditText(this).apply { hint = "Name des Instruments"; setText(if (t.samples.isNotEmpty()) t.sampleName else "Mein Instrument") }
        val playPcm = { s: ShortArray -> thread { playOnce(FloatArray(s.size) { s[it] / 32768f }) } }
        lateinit var paint: () -> Unit
        paint = {
            list.removeAllViews()
            if (t.samples.isEmpty()) list.addView(hint("Noch keine Töne – „＋ Ton aus der Bibliothek“."))
            t.samples.toList().forEachIndexed { k, x ->
                list.addView(LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(TextView(context).apply { text = "${Synth.noteName(x.root)}   ${x.name}"; setTextColor(C.TEXT); textSize = 14f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                    addView(small("▶", C.SLATE) { playPcm(readPcm(File(dir, x.file))) })
                    addView(small("🗑", C.RED) { change { setSamples(t, t.samples.filterIndexed { j, _ -> j != k }, nameIn.text.toString()) }; paint() })
                })
            }
        }
        box.addView(list)
        box.addView(button3d("＋ Ton aus der Bibliothek", C.MAIN) {
            toast("Bibliothek wird geladen …")
            thread {
                val names = runCatching { lib.list() }.getOrElse { toast("Bibliothek nicht erreichbar: ${it.message}"); return@thread }
                    .filter { it.startsWith("Instruments/") || it.startsWith("Eigene/") || it.startsWith("Instrumente/") }.sortedWith(String.CASE_INSENSITIVE_ORDER)
                runOnUiThread {
                    AlertDialog.Builder(this).setTitle("Einzelton wählen").setItems(names.map { it.substringBeforeLast('.') }.toTypedArray()) { _, w ->
                        toast("Lädt …")
                        thread {
                            try { val x = loadTone(lib, names[w])
                                runOnUiThread { change { setSamples(t, t.samples + x, if (t.samples.isEmpty()) x.name else nameIn.text.toString()) }
                                    if (t.samples.size == 1) nameIn.setText(t.sampleName); paint(); playPcm(readPcm(File(dir, x.file))) }
                            } catch (e: Exception) { toast("Ton laden fehlgeschlagen: ${e.message}") }
                        }
                    }.setNegativeButton("Abbrechen", null).show().lined()
                }
            }
        })
        box.addView(nameIn)
        box.addView(row(small("▶ Tonleiter", C.GREEN) { // alle Zeilen von tief nach hoch
            thread { val s = t.sounds(dir).reversed(); val step = (0.35 * RATE).toInt(); val out = FloatArray(step * s.size + RATE)
                s.forEachIndexed { k, a -> for (j in a.indices) if (k * step + j < out.size) out[k * step + j] += a[j] }; playOnce(out) }
        }, small("💾 Speichern", C.SLATE) { // nur auf Wunsch – sonst bleibt es nur in diesem Song
            val n = nameIn.text.toString().replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim()
            if (n.isEmpty() || t.samples.isEmpty()) { toast("Erst Töne hinzufügen und einen Namen eingeben"); return@small }
            toast("Speichert „$n“ …")
            thread {
                try {
                    for (x in t.samples.toList()) {
                        val pcm = readPcm(File(dir, x.file)); val tmp = File(cacheDir, "instr.wav")
                        tmp.outputStream().buffered().use { o -> o.write(wavHeader(pcm.size.toLong(), 1)); for (v in pcm) { o.write(v.toInt() and 0xFF); o.write(v.toInt() shr 8 and 0xFF) } }
                        val note = Synth.noteName(x.root).replace("#", "is"); val nm = x.name.take(40).replace(Regex("[^\\p{L}\\p{N} ._-]"), "")
                        runCatching { lib.upload("Instrumente/$n – $note $nm.wav", tmp) }.onFailure { e -> if (e.message?.contains("schon") != true && e.message?.contains("409") != true) throw e }
                        tmp.delete()
                    }
                    runOnUiThread { change { t.sampleName = n }; onDone() }
                    toast("🎻 „$n“ gespeichert – steht jetzt in jeder Melodie-Spur unter „Eigene Instrumente“")
                } catch (e: Exception) { toast("Speichern fehlgeschlagen: ${e.message}") }
            }
        }))
        paint()
        AlertDialog.Builder(this).setTitle("🎻 Eigenes Instrument – Spur ${i + 1}").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Fertig") { _, _ -> if (t.samples.isNotEmpty() && nameIn.text.isNotBlank()) change { t.sampleName = nameIn.text.toString().trim() } }
            .setOnDismissListener { onDone() }.show()
    }

    private fun library(): Library? {
        val p = prefs()
        if ((p.getString("ncServer", "") ?: "").isEmpty()) { toast("Bitte zuerst den Nextcloud-Abgleich einrichten (gleicher Zugang)"); return null }
        return Library(p.getString("libSite", "https://musik.3dib.de")!!, p.getString("ncUser", "")!!, p.getString("ncPass", "")!!)
    }

    private val libCats = Classify.CATS - "Instrumente" // eigene Instrumente: über das Melodie-Raster, nicht in der Ton-Bibliothek
    private var uploadCat = "auto"

    private fun soundLabel(name: String, meta: Map<String, Pair<List<String>, String>>): String {
        val m = meta[name]
        return name.substringAfterLast('/').substringBeforeLast('.') +
            (m?.first?.takeIf { it.isNotEmpty() }?.joinToString(", ", "  · ") ?: "") + (if (m?.second.isNullOrEmpty()) "" else "  📝")
    }

    private fun libraryDialog(i: Int) {
        stopAll()
        val lib = library() ?: return
        toast("Lade Bibliothek …")
        thread {
            val (names, meta) = try { lib.list() to lib.meta() } catch (e: Exception) { toast("${e.message}"); return@thread }
            // „Kategorie/Datei“ -> erst Kategorie wählen, dann Sound
            val byCat = names.groupBy { if ('/' in it) it.substringBefore('/') else "Eigene" } - "Instrumente"
            val cats = (libCats + byCat.keys).distinct().filter { it in byCat }
            runOnUiThread {
                val items = cats.map { "$it (${byCat[it]!!.size})" } + "🔗  Link-Bibliothek" + "⚙  Adresse der Bibliothek"
                AlertDialog.Builder(this).setTitle("Bibliothek (${names.size})")
                    .setItems(items.toTypedArray()) { _, c ->
                        when (c) { cats.size -> linksDialog(lib); cats.size + 1 -> addressDialog(); else -> soundList(lib, i, cats[c], byCat[cats[c]]!!, meta) }
                    }
                    .setPositiveButton("＋ Importieren") { _, _ ->
                        val opts = listOf("Automatisch einsortieren (empfohlen)") + libCats
                        AlertDialog.Builder(this).setTitle("Wohin importieren?").setItems(opts.toTypedArray()) { _, c ->
                            uploadCat = if (c == 0) "auto" else libCats[c - 1]
                            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                                .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/*", "video/*")).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 4)
                        }.show()
                    }
                    .setNeutralButton("🔍 Suchen") { _, _ ->
                        val input = EditText(this).apply { hint = "Name, Tag oder Notiz" }
                        AlertDialog.Builder(this).setTitle("Suchen").setView(input).setPositiveButton("Suchen") { _, _ ->
                            val q = input.text.toString().trim().lowercase()
                            val hits = names.filter { n -> (listOf(n) + (meta[n]?.first ?: emptyList()) + (meta[n]?.second ?: "")).joinToString(" ").lowercase().contains(q) }
                            soundList(lib, i, "Treffer für „$q“", hits, meta)
                        }.show()
                    }
                    .setNegativeButton("Schließen", null).show()
            }
        }
    }

    /** Externe Sound-Quellen; Antippen öffnet sie im Browser. */
    private fun linksDialog(lib: Library) {
        thread {
            val links = try { lib.links() } catch (e: Exception) { toast("${e.message}"); return@thread }
            runOnUiThread {
                AlertDialog.Builder(this).setTitle("Link-Bibliothek")
                    .setItems(links.map { "🔗 ${it.first}" + if (it.third.isNotEmpty()) "\n   ${it.third}" else "" }.toTypedArray()) { _, k ->
                        val l = links[k]
                        AlertDialog.Builder(this).setTitle(l.first).setMessage(l.second + if (l.third.isNotEmpty()) "\n\n${l.third}" else "")
                            .setPositiveButton("Öffnen") { _, _ -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(l.second))) }
                            .setNeutralButton("✎ Bearbeiten") { _, _ -> editLink(lib, links, k) }
                            .setNegativeButton("Entfernen") { _, _ -> confirm("Link „${l.first}“ entfernen?") { saveLinks(lib, links.filterIndexed { j, _ -> j != k }) } }
                            .show()
                    }
                    .setPositiveButton("＋ Link hinzufügen") { _, _ -> editLink(lib, links, -1) }
                    .setNegativeButton("Schließen", null).show()
            }
        }
    }

    private fun editLink(lib: Library, links: List<Triple<String, String, String>>, k: Int) {
        val l = links.getOrNull(k) ?: Triple("", "https://", "")
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        val name = EditText(this).apply { hint = "Name"; setText(l.first) }
        val url = EditText(this).apply { hint = "Adresse"; setText(l.second); inputType = InputType.TYPE_TEXT_VARIATION_URI }
        val note = EditText(this).apply { hint = "Notiz, z. B. Lizenz"; setText(l.third) }
        box.addView(name); box.addView(url); box.addView(note)
        AlertDialog.Builder(this).setTitle(if (k < 0) "Link hinzufügen" else "Link bearbeiten").setView(box)
            .setPositiveButton("Speichern") { _, _ ->
                val u = url.text.toString().trim()
                if (!u.startsWith("http://") && !u.startsWith("https://")) { toast("Adresse muss mit http:// oder https:// beginnen"); return@setPositiveButton }
                val n = Triple(name.text.toString().trim().ifEmpty { u }, u, note.text.toString().trim())
                saveLinks(lib, if (k < 0) links + n else links.mapIndexed { j, x -> if (j == k) n else x })
            }
            .setNegativeButton("Abbrechen", null).show()
    }

    private fun saveLinks(lib: Library, list: List<Triple<String, String, String>>) = thread {
        try { lib.setLinks(list); toast("Gespeichert ✔"); runOnUiThread { linksDialog(lib) } } catch (e: Exception) { toast("Speichern fehlgeschlagen: ${e.message}") }
    }

    // --- Vorhören: ein Druck spielt, der zweite stoppt; Position / Dauer läuft mit ---
    private var preview: AudioTrack? = null
    private var previewTick: Runnable? = null
    private val previewCache = HashMap<String, ShortArray>()

    private fun stopPreview() {
        previewTick?.let { ui.removeCallbacks(it) }; previewTick = null
        preview?.let { runCatching { it.stop() }; it.release() }; preview = null
    }

    private fun togglePreview(lib: Library, name: String, btn: Button, pos: TextView) {
        if (preview != null) { stopPreview(); btn.text = "▶  Anhören"; return }
        btn.text = "…  lädt"
        thread {
            val pcm = previewCache[name] ?: try {
                val tmp = File(cacheDir, "vorhoeren.tmp"); lib.download(name, tmp)
                decodeStereo(this, Uri.fromFile(tmp)).let { (l, r) -> half(l, r, 1) }.also { previewCache[name] = it; tmp.delete() }
            } catch (e: Exception) { toast("Abspielen fehlgeschlagen: ${e.message}"); runOnUiThread { btn.text = "▶  Anhören" }; return@thread }
            runOnUiThread {
                val at = AudioTrack.Builder().setAudioFormat(android.media.AudioFormat.Builder().setSampleRate(RATE)
                    .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(max(2, pcm.size * 2)).setTransferMode(AudioTrack.MODE_STATIC).build()
                at.write(pcm, 0, pcm.size); at.play(); preview = at
                btn.text = "■  Stopp"
                val dur = pcm.size.toDouble() / RATE
                fun f(x: Double) = "%d:%04.1f".format(Locale.GERMANY, (x / 60).toInt(), x % 60)
                val tick = object : Runnable {
                    override fun run() {
                        val p = preview ?: return
                        val now = p.playbackHeadPosition.toDouble() / RATE
                        pos.text = "${f(min(now, dur))} / ${f(dur)}"
                        if (now >= dur - 0.02) { stopPreview(); btn.text = "▶  Anhören"; pos.text = "Dauer ${f(dur)}"; return }
                        ui.postDelayed(this, 100)
                    }
                }
                previewTick = tick; ui.post(tick)
            }
        }
    }

    private fun addressDialog() {
        val input = EditText(this).apply { setText(prefs().getString("libSite", "https://musik.3dib.de")) }
        AlertDialog.Builder(this).setTitle("Adresse der Bibliothek").setView(input)
            .setPositiveButton("OK") { _, _ -> prefs().edit().putString("libSite", input.text.toString().trim()).apply() }.show()
    }

    /** Sounds einer Kategorie oder Suche; Antippen -> einfügen oder bearbeiten. */
    private fun soundList(lib: Library, i: Int, title: String, items: List<String>, meta: Map<String, Pair<List<String>, String>>) {
        if (items.isEmpty()) { toast("Nichts gefunden"); return }
        AlertDialog.Builder(this).setTitle(title)
            .setItems(items.map { soundLabel(it, meta) }.toTypedArray()) { _, w ->
                val name = items[w]
                val note = meta[name]?.second.orEmpty()
                val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(4)) }
                if (note.isNotEmpty()) box.addView(hint(note))
                val pos = TextView(this).apply { textSize = 15f; setTextColor(C.TEXT); setPadding(0, dp(8), 0, dp(8)) }
                lateinit var play: Button
                play = small("▶  Anhören", C.GREEN) { togglePreview(lib, name, play, pos) }
                box.addView(row(play)); box.addView(pos)
                AlertDialog.Builder(this).setTitle(name.substringAfterLast('/').substringBeforeLast('.')).setView(box)
                    .setPositiveButton("An der roten Linie einfügen") { _, _ -> insertFromLibrary(lib, i, name) }
                    .setNeutralButton("✎ Tags, Notiz, Kategorie") { _, _ -> editSound(lib, i, name, meta[name]) }
                    .setNegativeButton("Zurück") { _, _ -> soundList(lib, i, title, items, meta) } // zurück zur Auswahl
                    .setOnDismissListener { stopPreview() }.show()
            }
            .setNegativeButton("Zurück") { _, _ -> libraryDialog(i) }.show()
    }

    private fun editSound(lib: Library, i: Int, name: String, m: Pair<List<String>, String>?) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        val tags = EditText(this).apply { hint = "Tags, mit Komma getrennt"; setText(m?.first?.joinToString(", ") ?: "") }
        val note = EditText(this).apply { hint = "Notiz"; setText(m?.second ?: ""); minLines = 3 }
        val cur = if ('/' in name) name.substringBefore('/') else "Eigene"
        val cats = (libCats + cur).distinct()
        val cat = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, cats)
            setSelection(cats.indexOf(cur))
        }
        box.addView(hint("Tags")); box.addView(tags); box.addView(hint("Notiz")); box.addView(note); box.addView(hint("Kategorie")); box.addView(cat)
        AlertDialog.Builder(this).setTitle(name.substringAfterLast('/').substringBeforeLast('.')).setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Speichern") { _, _ ->
                val to = cats[cat.selectedItemPosition]
                val t = tags.text.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                val n = note.text.toString().trim()
                thread {
                    try {
                        val newName = if (to != cur) lib.move(name, to) else name
                        lib.setMeta(newName, t, n)
                        toast("Gespeichert ✔")
                    } catch (e: Exception) { toast("Speichern fehlgeschlagen: ${e.message}") }
                }
            }
            .setNegativeButton("Abbrechen", null).show()
    }

    /** Sound als neue Spur an der roten Linie einfügen. */
    /** Sound als eigene Spur an der roten Linie einfügen; vorher fragen, wie oft er wiederholt wird (Loop). */
    private fun insertFromLibrary(lib: Library, i: Int, name: String) {
        toast("Hole „${name.substringAfterLast('/')}“ …")
        val at = seekPos
        prefs().edit().putString("lastSound", name).apply()
        thread {
            val tmp = File(cacheDir, "lib_" + name.substringAfterLast('/').replace(Regex("[^\\p{L}\\p{N}._-]"), "_"))
            val pcm = try {
                previewCache[name] ?: run { lib.download(name, tmp); decodeStereo(this, Uri.fromFile(tmp)).let { (l, r) -> half(l, r, 1) } }
            } catch (e: Exception) { toast("Einfügen fehlgeschlagen: ${e.message}"); tmp.delete(); return@thread }
            tmp.delete(); previewCache[name] = pcm
            val bpm = loopBpm(name, pcm)
            runOnUiThread {
                if (bpm != null && abs(bpm - song.bpm) >= 2) AlertDialog.Builder(this).setTitle("Tempo anpassen?")
                    .setMessage("Der Sound hat etwa $bpm BPM, dein Song ${song.bpm} BPM. An das Song-Tempo anpassen, damit er im Takt bleibt? (Tonhöhe bleibt gleich)")
                    .setPositiveButton("Anpassen") { _, _ -> toast("Rechnet …"); thread { val fit = Dsp.stretch(pcm, bpm.toDouble() / song.bpm); runOnUiThread { insertAsk(i, name, at, fit) } } }
                    .setNegativeButton("So lassen") { _, _ -> insertAsk(i, name, at, pcm) }.show().lined()
                else insertAsk(i, name, at, pcm)
            }
        }
    }

    /** Fragt, wie oft der Sound wiederholt wird, und fügt ihn als eigene Spur ein. */
    private fun insertAsk(i: Int, name: String, at: Long, pcm: ShortArray) {
            run {
                val len = pcm.size.toDouble() / RATE
                fun f(x: Double) = "%d:%04.1f".format(Locale.GERMANY, (x / 60).toInt(), x % 60)
                val toEnd = max(1, kotlin.math.ceil((songLength - at).toDouble() / max(1, pcm.size)).toInt())
                val counts = listOf(1, 2, 4, 8, 16) + (if (songLength > at && toEnd > 1) listOf(toEnd) else emptyList())
                val labels = counts.mapIndexed { k, n -> (if (k == 5) "bis Songende  " else "") + "$n×  (${f(n * len)})" }
                AlertDialog.Builder(this).setTitle("Wie oft wiederholen?")
                    .setItems(labels.toTypedArray()) { _, w ->
                        val file = "a${System.currentTimeMillis()}.pcm"
                        writePcm(File(dir, file), pcm)
                        val t = song.tracks[i]
                        if (t.kind == Kind.AUDIO) change { t.clips += Clip(file, at, repeat = counts[w]) } // in eine Aufnahme-Spur: als Zusatz-Clip
                        else change { t.apply { clear(); kind = Kind.AUDIO; this.file = file; start = at; repeat = counts[w]; this.name = name.substringAfterLast('/').substringBeforeLast('.') } }
                    }
                    .setNegativeButton("Abbrechen", null).show().lined()
            }
    }

    /** Langer Druck auf eine Wellenform (ohne Ziehen): Menü an dieser Stelle. */
    private fun trackMenu(i: Int, at: Long) {
        val t = song.tracks[i]
        // Aufnahme-Spur: Einfügen kommt als Zusatz-Clip in diese Spur; sonst in die erste freie Spur
        val free = if (t.kind == Kind.AUDIO) i else song.tracks.indices.firstOrNull { song.tracks[it].kind == Kind.EMPTY }
        val where = if (t.kind == Kind.AUDIO) "hier in diese Spur" else "hier (neue Spur)"
        val last = prefs().getString("lastSound", null)
        val items = ArrayList<Pair<String, () -> Unit>>()
        // Zusatz-Clip unter dem Finger?
        val k = if (t.kind == Kind.AUDIO) t.clips.indexOfLast { c -> at >= c.start && at <= c.start + max(0L, File(dir, c.file).length() / 2 - c.cutStart - c.cutEnd) * c.repeat } else -1
        if (k >= 0) {
            val c = t.clips[k]
            val len = max(0L, File(dir, c.file).length() / 2 - c.cutStart - c.cutEnd) * c.repeat
            items += "🗑  Diesen Clip löschen" to { change { t.clips.removeAt(k) } }
            items += "⧉  Clip dahinter wiederholen" to { change { t.clips += Clip(c.file, c.start + len, c.cutStart, c.cutEnd, c.repeat) } }
            items += "📍  Clip an die rote Linie setzen" to { change { c.start = seekPos } }
            items += "🔁  Wiederholungen des Clips: ${c.repeat}× ändern …" to {
                val counts = intArrayOf(1, 2, 4, 8, 16)
                AlertDialog.Builder(this).setTitle("Wie oft?").setItems(counts.map { "$it×" }.toTypedArray()) { _, w -> change { c.repeat = counts[w] } }.show().lined()
            }
        }
        if (last != null) items += "🎵  „${last.substringAfterLast('/').substringBeforeLast('.')}“ $where einfügen" to {
            if (free == null) toast("Alle 12 Spuren sind belegt") else library()?.let { seekPos = at; insertFromLibrary(it, free, last) }
        }
        clip?.let { c ->
            // zurück in die Quellspur, wenn sie eine Aufnahme ist (Raster-Spuren können kein Audio aufnehmen)
            val src = song.tracks.getOrNull(clipFrom)?.takeIf { it.kind == Kind.AUDIO }
            val to = if (src != null) clipFrom else free
            items += "📋  Kopierten Bereich ${if (src != null) "hier in Spur ${clipFrom + 1}" else where} einfügen (${time(c.size.toLong())})" to {
            if (to == null) toast("Alle 12 Spuren sind belegt") else {
                val n = "a${System.currentTimeMillis()}.pcm"; writePcm(File(dir, n), c)
                if (src != null) change { src.clips += Clip(n, at) }
                else if (to == i) change { t.clips += Clip(n, at) }
                else change { song.tracks[to].apply { clear(); kind = Kind.AUDIO; file = n; start = at; name = "Kopie" } }
            }
        } }
        items += "✂  Schnipsel $where einfügen …" to { if (free == null) toast("Alle 12 Spuren sind belegt") else { seekPos = at; snippetDialog(free) } }
        items += "📚  Aus der Bibliothek $where einfügen …" to { if (free == null) toast("Alle 12 Spuren sind belegt") else { seekPos = at; libraryDialog(free) } }
        items += "▶  Ab hier abspielen" to { stopAll(); seekPos = at; play() }
        items += "📍  Rote Linie hierher" to { seekPos = at; showTime(); moveHead() }
        items += (if (t.mute) "🔈  Ton an" else "🔇  Spur stumm") to { change { t.mute = !t.mute } }
        if (t.kind == Kind.AUDIO) items += "🤖  KI-Trennung dieser Spur (in Instrumente)" to { separateTrack(i) }
        items += "✎  Spur bearbeiten …" to { editDialog(i) }
        items += "＋  Leere Spur darüber einfügen" to { insertTrack(i) }
        items += "🗑  Spur löschen (Rest rückt nach oben)" to { deleteTrack(i) }
        items += "💡  Bereich markieren: lange drücken und ziehen" to {}
        AlertDialog.Builder(this).setTitle("Spur ${i + 1} bei ${time(at)}")
            .setItems(items.map { it.first }.toTypedArray()) { _, w -> items[w].second() }
            .setNegativeButton("Schließen", null).show().lined()
    }

    private fun uploadToLibrary(data: Intent) {
        val lib = library() ?: return
        val uris = data.clipData?.let { c -> (0 until c.itemCount).map { c.getItemAt(it).uri } } ?: listOfNotNull(data.data)
        toast("Lade ${uris.size} Datei(en) hoch …")
        thread {
            var ok = 0
            val report = ArrayList<String>()
            val have = try { lib.list().associateBy({ it.substringAfterLast('/').lowercase() }, { if ('/' in it) it.substringBefore('/') else "Eigene" }).toMutableMap() } catch (e: Exception) { mutableMapOf() }
            for (u in uris) {
                val name = contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "sound${System.currentTimeMillis()}.m4a"
                val dup = have[name.lowercase()]
                if (dup != null) { report += "$name: schon in der Bibliothek ($dup) – übersprungen"; continue }
                val tmp = File(cacheDir, "upload.tmp")
                try {
                    contentResolver.openInputStream(u)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
                    var cat = uploadCat; var why = ""
                    if (cat == "auto") { // nach Name und Klang einsortieren
                        val pcm = runCatching { decodeStereo(this, Uri.fromFile(tmp)).let { (l, r) -> half(l, r, 1) } }.getOrDefault(ShortArray(0))
                        Classify.classify(name, pcm).let { cat = it.first; why = " (${it.second})" }
                    }
                    lib.upload("$cat/$name", tmp); ok++
                    Classify.nameTags(name).takeIf { it.isNotEmpty() }?.let { lib.setMeta("$cat/$name", it, "") }
                    report += "$name → $cat$why"
                    have[name.lowercase()] = cat
                } catch (e: Exception) { report += "$name: Fehler – ${e.message}" }
                tmp.delete()
            }
            runOnUiThread {
                AlertDialog.Builder(this).setTitle("$ok von ${uris.size} importiert")
                    .setMessage(report.joinToString("\n") + "\n\nFalsch einsortiert? Sound antippen → ✎ → Kategorie.")
                    .setPositiveButton("OK", null).show()
            }
        }
    }

    // --- Raster für Schlagzeug und Melodie ---
    private fun newPattern(i: Int, kind: Kind, preset: String) {
        change { song.tracks[i].apply { this.kind = kind; Drums.preset(this, preset) } }
        patternEditor(i, false)
    }

    private fun patternEditor(i: Int, undoPoint: Boolean = true) {
        stopAll()
        if (undoPoint) snapshot()
        val t = song.tracks[i]
        val melody = t.kind == Kind.MELODY
        var preview: Player? = null
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(6), dp(10), dp(6)) }
        box.addView(hint(if (melody)
            "Jede Zeile ist ein Ton: oben hoch, unten tief. Mit der Pentatonik (Standard) passen alle Töne zueinander. 16 Kästchen = 1 Takt, Farbgruppen = Zählzeiten 1-2-3-4. Auf die Zeilennummer tippen = Ton anhören."
        else "Jede Zeile ist ein Instrument, jedes Kästchen ein Schlag. 16 Kästchen = 1 Takt, die Farbgruppen sind die 4 Zählzeiten (1-2-3-4). Volle Kästchen spielen. Auf den Namen tippen = Klang anhören."))
        val cells = ArrayList<Triple<View, Int, Int>>()
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var pg = 0 // angezeigter Takt des Musters
        lateinit var pageLbl: TextView
        fun paint() {
            pg = pg.coerceIn(0, t.patBars() - 1)
            pageLbl.text = "Takt ${pg + 1} / ${t.patBars()}"
            cells.forEach { (v, r, k) -> v.setBackgroundColor(if (t.steps[r][pg * STEPS + k]) C.MAIN else if (k / 4 % 2 == 0) C.CELL_A else C.CELL_B) }
        }
        for (r in 0 until t.rows()) {
            val label = if (melody) (if (r == 0) "▲ ${ROWS - r}" else if (r == ROWS - 1) "▼ ${ROWS - r}" else "${ROWS - r}") else Drums.NAMES[r]
            val line = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            line.addView(TextView(this).apply {
                text = label; textSize = 12f; setTextColor(C.TEXT); setOnClickListener { playOnce(t.sounds(dir)[r]) }
            }, LinearLayout.LayoutParams(dp(if (melody) 34 else 62), WRAP_CONTENT))
            for (k in 0 until STEPS) {
                val v = View(this).apply { setOnClickListener { val x = pg * STEPS + k; t.steps[r][x] = !t.steps[r][x]; paint() } }
                line.addView(v, LinearLayout.LayoutParams(0, dp(if (melody) 28 else 34), 1f).apply { setMargins(if (k % 4 == 0) dp(3) else dp(1), dp(1), dp(1), dp(1)) })
                cells += Triple(v, r, k)
            }
            grid.addView(line, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(3) })
        }
        // Musterlänge (1–8 Takte) und Blättern
        val pv = Song("vorschau").apply { bpm = song.bpm }.also { s -> s.tracks[0].apply { kind = t.kind; bars = t.patBars(); instr = t.instr; tone = t.tone; sample = t.sample; sampleRoot = t.sampleRoot; samples += t.samples; steps = t.steps } }
        pageLbl = TextView(this).apply { setTextColor(C.TEXT); gravity = Gravity.CENTER; textSize = 14f }
        // Takte: hinter dem angezeigten einen leeren einfügen / den angezeigten löschen
        val sync = { pv.tracks[0].steps = t.steps; pv.tracks[0].bars = t.patBars(); if (t.bars < t.patBars()) t.bars = t.patBars(); paint() }
        val addBtn = small("＋ Takt", C.SLATE) { if (t.addBar(pg)) { pg++; sync() } else toast("Höchstens $MAX_PAT Takte") }
        val delBtn = small("− Takt", C.SLATE) { if (t.removeBar(pg)) sync() else toast("Ein Takt muss bleiben") }
        box.addView(row(small("◀", C.SLATE) { pg--; paint() }, pageLbl, small("▶", C.SLATE) { pg++; paint() }, addBtn, delBtn))
        paint()
        // roter Strich über dem Raster = Stelle, die gerade zu hören ist (wie bei den Wellenformen)
        val headLine = View(this).apply { setBackgroundColor(C.RED); visibility = View.GONE }
        box.addView(FrameLayout(this).apply {
            addView(grid)
            addView(headLine, FrameLayout.LayoutParams(dp(3), MATCH_PARENT))
        })
        val sf = song.stepFrames()
        val follow = object : Runnable {
            override fun run() {
                val p = preview ?: run { headLine.visibility = View.GONE; return }
                val all = Math.floorMod(p.heard(), (t.patBars() * STEPS * sf).toLong()) / sf
                if (all.toInt() / STEPS != pg) { headLine.visibility = View.GONE; ui.postDelayed(this, 30); return }
                val x = all - pg * STEPS
                val k = x.toInt().coerceIn(0, STEPS - 1)
                val c = cells[k].first // Zeile 0, Kästchen k
                headLine.translationX = (c.parent as View).left + c.left + (x - k).toFloat() * c.width - dp(1)
                headLine.visibility = View.VISIBLE
                ui.postDelayed(this, 30)
            }
        }
        // Vorschau (pv oben): nur dieses Muster in Schleife; teilt sich steps -> Änderungen sofort hörbar
        lateinit var playBtn: Button
        playBtn = small("▶ Anhören", C.GREEN) {
            val p = preview
            if (p != null) { p.stop(); preview = null; playBtn.text = "▶ Anhören"; return@small }
            preview = Player(pv, dir).also { it.start(0, loop = true) {} }
            playBtn.text = "■ Stopp"
            ui.post(follow)
        }
        val presetBtn = small("Vorlage", C.MAIN) {
            val names = (if (melody) Synth.PRESETS else Drums.PRESETS).keys.toTypedArray()
            AlertDialog.Builder(this).setTitle("Vorlage wählen").setItems(names) { _, w ->
                Drums.preset(t, names[w]); pv.tracks[0].steps = t.steps; pv.tracks[0].bars = 1; paint()
            }.show()
        }
        if (melody) {
            lateinit var instrBtn: Button
            // Echte Instrumente = Einzeltöne der Bibliothek (Kategorie Instruments), im Hintergrund geladen
            var real: List<String>? = null; var all: List<String> = emptyList()
            thread { all = runCatching { library()?.list() }.getOrNull() ?: emptyList(); real = all.filter { it.startsWith("Instruments/") }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it }) }
            val syncPv = { pv.tracks[0].apply { instr = t.instr; sample = t.sample; sampleRoot = t.sampleRoot; samples.clear(); samples += t.samples }; instrBtn.text = "${if (t.sample.isEmpty()) "🎹 " else ""}${t.instrName()} ▾" }
            instrBtn = small("${if (t.sample.isEmpty()) "🎹 " else ""}${t.instrName()} ▾", C.SLATE) { // Auswahlliste
                PopupMenu(this, instrBtn).apply {
                    val gen = menu.addSubMenu(0, 100, 0, "🎹  Erzeugte Instrumente ▸")
                    Synth.INSTR.forEachIndexed { k, n -> gen.add(1, k, k, (if (t.sample.isEmpty() && k == t.instr) "✓ " else "   ") + n) }
                    val r = real
                    val saved = savedInstruments(all)
                    val own = menu.addSubMenu(0, 102, 1, "🎻  Eigene Instrumente (aus Einzeltönen) ▸")
                    saved.forEachIndexed { k, n -> own.add(4, k, k, (if (t.samples.isNotEmpty() && t.sampleName == n) "✓ " else "   ") + n) }
                    own.add(5, 0, 999, "＋ Eigenes Instrument zusammenstellen / ändern …")
                    val sub = menu.addSubMenu(0, 101, 2, "🎻  Echte Instrumente (Bibliothek) ▸")
                    if (r == null) sub.add(3, 0, 0, "wird geladen … gleich nochmal öffnen")
                    else if (r.isEmpty()) sub.add(3, 0, 0, "keine Instrumente in der Bibliothek")
                    else r.forEachIndexed { k, n -> sub.add(2, k, k, n.substringAfter('/').substringBeforeLast('.')) }
                    setOnMenuItemClickListener {
                        when (it.groupId) {
                            1 -> { t.instr = it.itemId; setSamples(t, emptyList(), ""); syncPv() }
                            5 -> instrumentDialog(i) { syncPv() }
                            4 -> { val n = saved[it.itemId]; val lib = library() ?: return@setOnMenuItemClickListener true
                                toast("Lädt „$n“ …")
                                thread {
                                    try { val l = all.filter { x -> x.startsWith("Instrumente/$n – ") }.map { x -> loadTone(lib, x) }
                                        runOnUiThread { setSamples(t, l, n); syncPv(); thread { playOnce(t.sounds(dir)[5]) } } }
                                    catch (e: Exception) { toast("Instrument laden fehlgeschlagen: ${e.message}") }
                                }
                            }
                            2 -> { val name = r!![it.itemId]; val lib = library() ?: return@setOnMenuItemClickListener true
                                toast("Lädt „${name.substringAfter('/').substringBeforeLast('.')}“ …")
                                thread {
                                    try {
                                        val pcm = previewCache[name] ?: run {
                                            val tmp = File(cacheDir, "instr_tmp"); lib.download(name, tmp)
                                            decodeStereo(this@MainActivity, Uri.fromFile(tmp)).let { (l, rr) -> half(l, rr, 1) }.also { tmp.delete(); previewCache[name] = it }
                                        }
                                        val file = "smp${System.currentTimeMillis()}.pcm"; writePcm(File(dir, file), pcm)
                                        val root = Synth.rootOf(name, pcm)
                                        runOnUiThread {
                                            t.samples.clear(); t.sample = file; t.sampleName = name.substringAfter('/').substringBeforeLast('.'); t.sampleRoot = root
                                            pv.tracks[0].sample = file; pv.tracks[0].sampleRoot = root; pv.tracks[0].samples.clear()
                                            instrBtn.text = "${t.instrName()} ▾"
                                            thread { playOnce(t.sounds(dir)[5]) } // Probe
                                        }
                                    } catch (e: Exception) { toast("Instrument laden fehlgeschlagen: ${e.message}") }
                                }
                            }
                        }
                        true
                    }
                }.show()
            }
            val toneBtn = small("🎛 Klang", C.SLATE) { toneDialog(t) }
            box.addView(row(playBtn, presetBtn), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
            box.addView(row(instrBtn, toneBtn), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
        } else box.addView(row(playBtn, presetBtn), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        box.addView(hint("Länge, Startpunkt, Echo und Hall stellst du unter „Bearbeiten“ ein. Tempo gilt für den ganzen Song."))
        AlertDialog.Builder(this).setTitle((if (melody) "Melodie – " else "Schlagzeug – ") + t.name)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Fertig", null)
            .setOnDismissListener { ui.removeCallbacks(follow); preview?.stop(); preview = null; save(); refresh() }
            .show()
    }

    // --- Spur bearbeiten ---
    /** Schieberegler mit −/+ für Feineinstellung. */
    private fun slider(box: LinearLayout, label: String, lo: Int, hi: Int, v: Int, onChange: ((Int) -> Unit)? = null, fmt: (Int) -> String): SeekBar {
        val tv = TextView(this).apply { setTextColor(C.TEXT); setPadding(0, dp(12), 0, 0) }
        val top = max(lo + 1, hi)
        val sb = SeekBar(this).apply { min = lo; max = top; progress = v.coerceIn(lo, top) }
        fun upd() { tv.text = "$label: ${fmt(sb.progress)}" }
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, u: Boolean) { upd(); onChange?.invoke(p) }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        upd()
        box.addView(tv)
        val line = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        line.addView(Button(this).apply { text = "−"; setOnClickListener { sb.progress -= 1 } }, LinearLayout.LayoutParams(dp(48), WRAP_CONTENT))
        line.addView(sb, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        line.addView(Button(this).apply { text = "+"; setOnClickListener { sb.progress += 1 } }, LinearLayout.LayoutParams(dp(48), WRAP_CONTENT))
        box.addView(line)
        return sb
    }

    private fun sec(cs: Int) = "%.2f s".format(Locale.GERMANY, cs / 100.0) // cs = Hundertstel

    private fun editDialog(i: Int) {
        stopAll()
        val t = song.tracks[i]
        val cs = RATE / 100 // Frames pro Hundertstelsekunde
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        val name = EditText(this).apply { setText(t.name); hint = "Name der Spur" }
        box.addView(name)
        val vol = slider(box, "Lautstärke", 0, 100, (t.vol * 100).toInt()) { "$it %" }
        val pan = slider(box, "Links ↔ Rechts", 0, 200, ((t.pan + 1) * 100).toInt()) {
            when { it < 98 -> "${100 - it} % links"; it > 102 -> "${it - 100} % rechts"; else -> "Mitte" }
        }
        val echo = slider(box, "Echo", 0, 100, (t.echo * 100).toInt()) { if (it == 0) "aus" else "$it %" }
        val hall = slider(box, "Hall (Raumklang)", 0, 100, (t.hall * 100).toInt()) { if (it == 0) "aus" else "$it %" }
        val tenth = { v: Int -> if (v == 0) "aus" else "%.1f s".format(Locale.GERMANY, v / 10.0) }
        val fIn = slider(box, "Einblenden", 0, 100, (t.fadeIn * 10 / RATE).toInt(), fmt = tenth)
        val fOut = slider(box, "Ausblenden", 0, 100, (t.fadeOut * 10 / RATE).toInt(), fmt = tenth)
        val audio = t.kind == Kind.AUDIO
        val len = (audioFrames(t) / cs).toInt()
        val startS = if (audio) slider(box, "Beginnt bei", 0, (songLength / cs).toInt() + 3000, (t.start / cs).toInt(), fmt = ::sec) else null
        val cutA = if (audio) slider(box, "Anfang abschneiden", 0, len, (t.cutStart / cs).toInt(), fmt = ::sec) else null
        val cutB = if (audio) slider(box, "Ende abschneiden", 0, len, (t.cutEnd / cs).toInt(), fmt = ::sec) else null
        if (audio) box.addView(hint("Klingt die Aufnahme zu spät, „Anfang abschneiden“ etwas erhöhen."))
        val rep = if (audio) slider(box, "Wiederholungen (Loop)", 1, 64, t.repeat) { if (it == 1) "einmal" else "$it×" } else null
        val startBar = if (!audio) slider(box, "Beginnt bei Takt", 0, 64, t.startBar) { "${it + 1}" } else null
        val bars = if (!audio) slider(box, "Anzahl Takte", 1, 64, t.bars) { "$it" } else null
        var dlg: AlertDialog? = null
        if (audio) box.addView(small("🎚  Tempo / Tonhöhe ändern …", C.MAIN) { dlg?.dismiss(); tempoPitchDialog(i) },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        dlg = AlertDialog.Builder(this).setTitle("Spur ${i + 1} bearbeiten").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("OK") { _, _ ->
                change {
                    t.name = name.text.toString().trim().ifEmpty { "Spur ${i + 1}" }
                    t.vol = vol.progress / 100f
                    t.pan = pan.progress / 100f - 1
                    t.echo = echo.progress / 100f
                    t.hall = hall.progress / 100f
                    t.fadeIn = fIn.progress.toLong() * RATE / 10; t.fadeOut = fOut.progress.toLong() * RATE / 10
                    if (startS != null && cutA != null && cutB != null) {
                        rep?.let { t.repeat = it.progress }
                        t.start = startS.progress.toLong() * cs
                        t.cutStart = cutA.progress.toLong() * cs
                        // mind. 0,1 s muss übrig bleiben
                        t.cutEnd = min(cutB.progress.toLong() * cs, max(0L, audioFrames(t) - t.cutStart - RATE / 10))
                    }
                    startBar?.let { t.startBar = it.progress }
                    bars?.let { t.bars = it.progress }
                }
            }
            .setNegativeButton("Abbrechen", null)
            .setNeutralButton("Spur leeren") { _, _ ->
                // Datei bleibt bis zum nächsten Songwechsel liegen, damit Rückgängig geht
                change { t.clear() }
            }.show()
    }

    /** Klang einer Melodie-Spur gestalten: Tonleiter, Oktave, Tonlänge, weicher Anschlag, Helligkeit. Wirkt sofort (auch in der Vorschau). */
    private fun toneDialog(t: Track) {
        val c = t.tone
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        val scales = Synth.SCALES.keys.toList()
        lateinit var scaleBtn: Button
        scaleBtn = small("Tonleiter: ${c.scale} ▾", C.SLATE) {
            PopupMenu(this, scaleBtn).apply {
                scales.forEachIndexed { k, n -> menu.add(0, k, k, n) }
                setOnMenuItemClickListener { c.scale = scales[it.itemId]; scaleBtn.text = "Tonleiter: ${c.scale} ▾"; true }
            }.show()
        }
        box.addView(scaleBtn)
        box.addView(hint("Pentatonik: alles passt zusammen. Dur/Moll: mehr Töne. Blues: rauer Klang."))
        slider(box, "Oktave", -2, 2, c.oct, { c.oct = it }) { if (it == 0) "normal" else if (it > 0) "+$it" else "$it" }
        slider(box, "Tonlänge", 2, 30, c.len, { c.len = it }) { "%.1f s".format(Locale.GERMANY, it / 10.0) }
        slider(box, "Weicher Anschlag", 0, 500, c.attack, { c.attack = it }) { if (it == 0) "hart" else "$it ms" }
        slider(box, "Helligkeit", 0, 100, c.bright, { c.bright = it }) { if (it == 100) "unverändert" else "$it %" }
        val dlg = AlertDialog.Builder(this).setTitle("🎛 Klang – ${t.instrName()}").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Fertig", null)
            .setNeutralButton("▶ Probe", null)
            .setNegativeButton("Standard") { _, _ -> c.oct = 0; c.scale = "Dur-Pentatonik"; c.len = 10; c.attack = 0; c.bright = 100 }.show()
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { thread { playOnce(t.sounds(dir)[5]) } } // Probe, Dialog bleibt offen
    }

    /** Hörbaren Teil einer Aufnahme lesen (ohne Abschnitte vorn/hinten). */
    private fun audible(t: Track): ShortArray {
        val raw = readPcm(audioFile(dir, t))
        return raw.copyOfRange(min(t.cutStart.toInt(), raw.size), max(min(t.cutStart.toInt(), raw.size), raw.size - t.cutEnd.toInt()))
    }

    /** Aufnahme schneller/langsamer (Tonhöhe bleibt) und/oder höher/tiefer; ergibt eine neue Datei, Rückgängig geht. */
    private fun tempoPitchDialog(i: Int) {
        val t = song.tracks[i]
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        val info = hint("Tempo der Aufnahme wird erkannt …").also { box.addView(it) }
        val tempo = slider(box, "Tempo", 50, 200, 100) { if (it == 100) "unverändert" else "$it %" }
        val pitch = slider(box, "Tonhöhe", -12, 12, 0) { if (it == 0) "unverändert" else if (it > 0) "+$it Halbtöne" else "$it Halbtöne" }
        box.addView(hint("12 Halbtöne = eine Oktave. Tempo 50 % = halb so schnell."))
        thread {
            val bpm = try { Dsp.detectBpm(audible(t)) } catch (e: Exception) { null }
            runOnUiThread {
                if (bpm == null) info.text = "Kein klarer Takt erkannt."
                else {
                    info.text = "Erkannt: etwa $bpm BPM, Song: ${song.bpm} BPM"
                    box.addView(small("An Song-Tempo anpassen (${song.bpm * 100 / bpm} %)", C.SLATE) { tempo.progress = song.bpm * 100 / bpm }, 1)
                }
            }
        }
        AlertDialog.Builder(this).setTitle("Tempo / Tonhöhe").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Anwenden") { _, _ ->
                if (tempo.progress == 100 && pitch.progress == 0) return@setPositiveButton
                toast("Rechnet …")
                snapshot()
                if (t.clips.isNotEmpty()) flatten(i) // alle Clips der Spur gemeinsam ändern
                thread {
                    val out = Dsp.tempoPitch(audible(t), tempo.progress / 100.0, pitch.progress)
                    val file = "a${System.currentTimeMillis()}.pcm"; writePcm(File(dir, file), out)
                    runOnUiThread { t.file = file; t.cutStart = 0; t.cutEnd = 0; t.holes.clear(); t.gains.clear(); t.eqs.clear(); save(); refresh() }
                }
            }.setNegativeButton("Abbrechen", null).show()
    }

    /** Loop-Tempo aus dem Namen („… 90 bpm …“) oder, bei kurzen Sounds, aus dem Klang. */
    private fun loopBpm(name: String, pcm: ShortArray): Int? =
        Classify.nameTags(name.substringAfterLast('/')).firstOrNull { it.endsWith("BPM") }?.substringBefore(' ')?.toIntOrNull()
            ?: if (pcm.size in 2 * RATE..30 * RATE) Dsp.detectBpm(pcm) else null

    // --- Song-Einstellungen ---
    private fun latency() = prefs().getInt("latency", 120)

    private fun latencyDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        box.addView(hint("Das Handy nimmt beim Mitspielen etwas verzögert auf. Dieser Wert wird bei neuen Aufnahmen vorne abgeschnitten. Klingt deine Aufnahme hinterher → Wert erhöhen, klingt sie zu früh → verringern."))
        val sb = slider(box, "Ausgleich", 0, 500, latency()) { "$it ms" }
        AlertDialog.Builder(this).setTitle("Aufnahme-Ausgleich").setView(box)
            .setPositiveButton("OK") { _, _ -> prefs().edit().putInt("latency", sb.progress).apply(); refresh() }
            .setNegativeButton("Abbrechen", null).show()
    }

    private fun tempoDialog() {
        stopAll()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        box.addView(hint("Schläge pro Minute. Ändert nur das Schlagzeug – Aufnahmen behalten ihr Tempo. Am besten zuerst das Tempo festlegen, dann aufnehmen."))
        val sb = slider(box, "Tempo", 50, 200, song.bpm) { "$it BPM" }
        AlertDialog.Builder(this).setTitle("Tempo").setView(box)
            .setPositiveButton("OK") { _, _ -> change { song.bpm = sb.progress } }
            .setNegativeButton("Abbrechen", null).show()
    }

    private fun renameSong() {
        val input = EditText(this).apply { setText(song.name) }
        AlertDialog.Builder(this).setTitle("Song umbenennen").setView(input)
            .setPositiveButton("OK") { _, _ -> song.name = input.text.toString().trim().ifEmpty { song.name }; save(); refresh() }
            .setNegativeButton("Abbrechen", null).show()
    }

    private fun songsDialog() {
        stopAll()
        val ids = (songsRoot().listFiles() ?: arrayOf()).filter { File(it, "song.json").exists() }.sortedByDescending { File(it, "song.json").lastModified() }
        val names = ids.map { runCatching { JSONObject(File(it, "song.json").readText()).getString("name") }.getOrDefault(it.name) }
        AlertDialog.Builder(this).setTitle("Songs").setItems(names.toTypedArray()) { _, w -> openSong(ids[w].name); refresh() }
            .setPositiveButton("+ Neuer Song") { _, _ -> openSong(null); refresh() }
            .setNeutralButton("Diesen löschen") { _, _ ->
                confirm("Song „${song.name}“ mit allen Aufnahmen löschen?") {
                    dir.deleteRecursively()
                    sync()?.markDeleted(dir.name)
                    val next = (songsRoot().listFiles() ?: arrayOf()).firstOrNull { File(it, "song.json").exists() }
                    openSong(next?.name); refresh()
                }
            }
            .setNegativeButton("Schließen", null).show()
    }

    // --- Export über den System-Dateidialog (keine Speicher-Berechtigung nötig) ---
    private fun export(kind: String) {
        stopAll()
        if (songLen() == 0L) { toast("Der Song ist noch leer"); return }
        exportKind = kind
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(if (kind == "wav") "audio/wav" else "audio/mp4")
            .putExtra(Intent.EXTRA_TITLE, "${song.name.replace(Regex("[^\\p{L}\\p{N} ._-]"), "")}.$kind"), 2)
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        if (req == 4) { if (res == RESULT_OK && data != null) uploadToLibrary(data); return } // auch Mehrfachauswahl
        if (req == 5) { if (res == RESULT_OK && data != null) startCapture(res, data) else toast("Ohne Freigabe kein Handy-Ton"); return }
        val uri = data?.data
        if (res != RESULT_OK || uri == null) return
        if (req == 3) { doImport(uri); return }
        if (req != 2) return
        toast("Speichere … bitte warten")
        val kind = exportKind
        thread {
            try {
                contentResolver.openOutputStream(uri)!!.use { out ->
                    if (kind == "wav") exportWav(song, dir, out, normalizeExport())
                    else {
                        val tmp = File(cacheDir, "export.m4a")
                        exportM4a(song, dir, tmp, normalizeExport())
                        tmp.inputStream().use { it.copyTo(out) }
                        tmp.delete()
                    }
                }
                toast("Gespeichert ✔")
            } catch (e: Exception) { toast("Fehler beim Speichern: ${e.message}") }
        }
    }

    /** Mischpult: Lautstärke, Links/Rechts und Stumm aller Spuren auf einer Seite; wirkt sofort, auch beim Abspielen. */
    /** Mischpult unten: je Spur ein Kanalzug in Spurfarbe – Links/Rechts, senkrechter Lautstärke-Regler, Stumm, Solo. */
    private fun fillDock() {
        dock.removeAllViews(); dockBar.removeAllViews(); faders.clear()
        val used = song.tracks.indices.filter { song.tracks[it].kind != Kind.EMPTY }
        val shown = prefs().getBoolean("dock", true) && used.isNotEmpty(); val open = prefs().getBoolean("dockOpen", true)
        dockBar.visibility = if (shown) View.VISIBLE else View.GONE
        dockScroll.visibility = if (shown && open) View.VISIBLE else View.GONE
        // Kopfleiste: Knopf = zu-/aufklappen, Leiste ziehen = Regler höher/flacher
        dockBar.addView(chip(if (open) "▾ Mischpult zuklappen" else "▸ Mischpult aufklappen") { prefs().edit().putBoolean("dockOpen", !open).apply(); fillDock() }.apply {
            background = GradientDrawable().apply { setColor(C.SLATE); cornerRadius = dp(6).toFloat() } })
        if (open) dockBar.addView(View(this).apply { background = GradientDrawable().apply { setColor(C.WAVE_LINE); cornerRadius = dp(3).toFloat() } },
            LinearLayout.LayoutParams(dp(60), dp(5)).apply { marginStart = dp(40) })
        var y0 = 0f; var h0 = 0
        @Suppress("ClickableViewAccessibility")
        dockBar.setOnTouchListener { _, e ->
            if (!open) return@setOnTouchListener false
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { y0 = e.rawY; h0 = prefs().getInt("dockH", 90) }
                android.view.MotionEvent.ACTION_MOVE, android.view.MotionEvent.ACTION_UP -> {
                    val hDp = (h0 + (y0 - e.rawY) / resources.displayMetrics.density).toInt().coerceIn(40, (resources.displayMetrics.heightPixels / resources.displayMetrics.density).toInt() - 300)
                    faders.forEach { f -> f.layoutParams = f.layoutParams.apply { height = dp(hDp) } }
                    if (e.actionMasked == android.view.MotionEvent.ACTION_UP) prefs().edit().putInt("dockH", hDp).apply()
                }
            }
            true
        }
        for (i in used) {
            val t = song.tracks[i]; val col = C.track(i)
            val strip = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; alpha = if (t.mute) 0.5f else 1f; setPadding(0, 0, 0, dp(4))
                background = GradientDrawable().apply { setColor(C.CELL_B); cornerRadius = dp(8).toFloat() }
            }
            fun label(s: String) = TextView(this).apply { text = s; textSize = 10f; setTextColor(C.SLATE); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER }
            strip.addView(View(this).apply { background = GradientDrawable().apply { setColor(col); cornerRadius = dp(3).toFloat() } }, LinearLayout.LayoutParams(MATCH_PARENT, dp(5)))
            strip.addView(label("${i + 1} ${t.name}"), LinearLayout.LayoutParams(dp(60), WRAP_CONTENT))
            val panFmt = { v: Int -> if (v == 0) "Mitte" else if (v < 0) "L ${-v}" else "R $v" }
            val panL = label(panFmt((t.pan * 100).toInt())); val oldPan = t.pan
            strip.addView(SeekBar(this).apply {
                max = 200; progress = (t.pan * 100).toInt() + 100; setPadding(dp(8), 0, dp(8), 0)
                thumbTintList = android.content.res.ColorStateList.valueOf(col); progressTintList = thumbTintList
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, p: Int, u: Boolean) { t.pan = (p - 100) / 100f; panL.text = panFmt(p - 100) }
                    override fun onStartTrackingTouch(s: SeekBar) {}
                    override fun onStopTrackingTouch(s: SeekBar) { val v = t.pan; t.pan = oldPan; change { t.pan = v } } // ein Rückgängig-Punkt je Regler-Zug
                })
            }, LinearLayout.LayoutParams(dp(64), WRAP_CONTENT))
            strip.addView(panL)
            val volL = label("${(t.vol * 100).toInt()} %"); val oldVol = t.vol
            strip.addView(FaderView(this, t.vol / 1.5f, col) { v, done ->
                t.vol = v * 1.5f; volL.text = "${(t.vol * 100).toInt()} %"
                if (done) { val nv = t.vol; t.vol = oldVol; change { t.vol = nv } }
            }.also { faders += it }, LinearLayout.LayoutParams(dp(30), dp(prefs().getInt("dockH", 90))))
            strip.addView(volL)
            strip.addView(LinearLayout(this).apply {
                addView(chip("M", t.mute) { change { t.mute = !t.mute } }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(3) })
                addView(chip(if (soloTrack == i) "■" else "▶") { playSolo(i) })
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(2) })
            dock.addView(strip, LinearLayout.LayoutParams(dp(68), WRAP_CONTENT).apply { marginEnd = dp(4) })
        }
    }

    /** Lautstärke beim Export angleichen (Standard an): klingt auf allen Geräten etwa gleich laut. */
    private fun normalizeExport() = prefs().getBoolean("normalize", true)

    /** Song als M4A in die Nextcloud (SoundClaude/Export) legen und einen Anhör-Link teilen. */
    private fun shareLink() {
        stopAll()
        if (songLen() == 0L) { toast("Der Song ist noch leer"); return }
        val p = prefs()
        if ((p.getString("ncServer", "") ?: "").isEmpty()) { toast("Bitte zuerst den Nextcloud-Zugang einrichten"); return }
        val nc = Nextcloud(p.getString("ncServer", "")!!, p.getString("ncUser", "")!!, p.getString("ncPass", "")!!)
        val name = song.name.replace(Regex("[^\\p{L}\\p{N} ._-]"), "").ifEmpty { "Song" } + ".m4a"
        toast("Rechnet und lädt hoch …")
        thread {
            val tmp = File(cacheDir, "share.m4a")
            try {
                exportM4a(song, dir, tmp, normalizeExport())
                nc.put("Export/$name", tmp)
                val url = nc.share("Export/$name")
                runOnUiThread {
                    (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Link", url))
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, "Hör mal rein: „${song.name}“ $url"), "Link teilen (auch in der Zwischenablage)"))
                }
            } catch (e: Exception) { toast("Teilen fehlgeschlagen: ${e.message}") }
            tmp.delete()
        }
    }

    // --- Selbst-Update über GitHub-Releases (wie NC Updater) ---
    private lateinit var updateBtn: Button
    private var release: Release? = null
    private fun token() = prefs().getString("ghToken", "") ?: ""

    private fun checkUpdate() = thread {
        val r = try { Updater.latest(token()) } catch (e: Exception) { null }
        runOnUiThread {
            release = r?.takeIf { isNewer(it.tag, BuildConfig.VERSION_CODE) }
            updateBtn.text = "App-Update auf ${release?.tag} installieren"
            updateBtn.visibility = if (release != null) View.VISIBLE else View.GONE
        }
    }

    private fun doUpdate() {
        val r = release ?: return
        if (!packageManager.canRequestPackageInstalls()) {
            toast("Bitte 'Unbekannte Apps installieren' für SoundClaude erlauben")
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        updateBtn.isEnabled = false
        toast("Lade ${r.tag} …")
        thread {
            try { Updater.install(this, r, token()) } catch (e: Exception) { toast("Update: ${e.message}") }
            runOnUiThread { updateBtn.isEnabled = true }
        }
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        if (i.action != Updater.ACTION_INSTALL) return
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> confirmIntent(i)?.let { startActivity(it) }
            PackageInstaller.STATUS_SUCCESS -> toast("Update installiert.")
            else -> toast("Update: ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        }
    }

    @Suppress("DEPRECATION") // typsichere Variante erst ab API 33
    private fun confirmIntent(i: Intent): Intent? = i.getParcelableExtra(Intent.EXTRA_INTENT)

    private fun tokenDialog() {
        val input = EditText(this).apply {
            hint = "GitHub-Token (nur Lesen)"; setText(token())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this).setTitle("App-Update").setView(input)
            .setMessage("Nur nötig, wenn das Repo ${BuildConfig.REPO} privat ist.")
            .setPositiveButton("Speichern") { _, _ -> prefs().edit().putString("ghToken", input.text.toString().trim()).apply(); checkUpdate() }
            .setNegativeButton("Abbrechen", null).show()
    }
}

/** Gemeinsame Basis: rote Positionslinie. */
abstract class HeadView(ctx: Context, head: Float) : View(ctx) {
    var head = head
        set(v) { field = v; invalidate() }
}

/** Wellenform einer Spur wie in Audacity, alle Spuren auf derselben Zeitachse (Frames 0..songLen).
 *  Antippen = Position, Clip greifen + ziehen = verschieben (Raster: auf Takte), Rand ziehen = kürzen, lange drücken + ziehen = markieren. */
class TrackView(ctx: Context, var peaks: FloatArray?, head: Float, private val c0: Long, private val c1: Long, private val span: Long,
                private val songLen: Long, private val trimmable: Boolean, private val bar: Long, private val color: Int,
                private val onSeek: (Float) -> Unit, private val onLongTap: (Float) -> Unit, private val onSelect: (Float, Float) -> Unit,
                private val onDrag: (Int, Long) -> Unit,
                private val onDouble: (Float) -> Unit = {},
                private val clips: () -> List<Triple<Long, Long, FloatArray?>> = { emptyList() }) : HeadView(ctx, head) {
    private var sel: FloatArray? = null // markierter Bereich (Anteile 0..1)
    private var downX = 0f; private var downY = 0f; private var lastTap = 0L
    private var drag = -1   // -1 nichts, 0 verschieben, 1 Anfang, 2 Ende, 3+k Zusatz-Clip k verschieben
    private var by = 0L     // Verschiebung in Frames
    private var decided = false
    private val slop = android.view.ViewConfiguration.get(ctx).scaledTouchSlop
    private val longPress = Runnable {
        val f = (downX / width).coerceIn(0f, 1f)
        sel = floatArrayOf(f, f); decided = true
        parent.requestDisallowInterceptTouchEvent(true)
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun x(f: Long) = f.toFloat() / songLen * width

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val mid = h / 2
        p.color = C.WAVE_BG; c.drawRect(0f, 0f, w, h, p)
        p.color = C.WAVE_LINE; c.drawRect(0f, mid - 0.5f, w, mid + 0.5f, p)
        val dl = if (drag == 0 || drag == 1) by else 0L
        val dr = if (drag == 0 || drag == 2) by else 0L
        p.color = color; p.alpha = if (drag >= 0) 0x59 else 0x33; c.drawRect(x(c0 + dl), 1f, x(c1 + dr), h - 1, p) // Clip-Block
        p.alpha = 255; c.drawRect(x(c0 + dl), 0f, x(c1 + dr), 3 * resources.displayMetrics.density, p) // Kopfleiste
        val pk = peaks
        if (pk == null) {
            p.color = C.SLATE; p.textSize = h / 4; c.drawText("Wellenform wird berechnet …", x(c0) + 8f, mid + h / 10, p)
        } else {
            p.color = color
            val n = pk.size
            for (k in 0 until n) {
                val f = c0 + k * span / n
                if (drag == 1 && f < c0 + dl) continue
                if (drag == 2 && f > c1 + dr) continue
                val y = pk[k].coerceAtMost(1f) * (mid - 2)
                if (y < 0.5f) continue
                val xx = x(f + if (drag == 0) by else 0L)
                c.drawRect(xx, mid - y, xx + max(1f, x(span / n)), mid + y, p)
            }
        }
        // Zusatz-Clips: eigener Hintergrund, eigene Wellenform; beim Ziehen mitbewegt
        clips().forEachIndexed { k, (a, b, pk) ->
            val d = if (drag == 3 + k) by else 0L
            p.color = color; p.alpha = if (drag == 3 + k) 0x59 else 0x33; c.drawRect(x(a + d), 1f, x(b + d), h - 1, p)
            p.alpha = 255; c.drawRect(x(a + d), 0f, x(b + d), 3 * resources.displayMetrics.density, p)
            if (pk == null) { p.textSize = h / 5; p.color = C.SLATE; c.drawText("…", x(a + d) + 4f, mid, p) }
            else for (j in pk.indices) {
                val y = pk[j].coerceAtMost(1f) * (mid - 2); if (y < 0.5f) continue
                val xx = x(a + d + j * (b - a) / pk.size)
                c.drawRect(xx, mid - y, xx + max(1f, x((b - a) / pk.size)), mid + y, p)
            }
            p.color = C.SLATE; c.drawRect(x(a + d), 0f, x(a + d) + 2f, h, p) // Anfang markieren
        }
        sel?.let { s -> p.color = 0x55D9534F; c.drawRect(min(s[0], s[1]) * w, 0f, max(s[0], s[1]) * w, h, p) }
        p.color = C.RED
        val hx = head * w
        c.drawRect(hx - 1, 0f, hx + 1, h, p)
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility") // Position auch per Schieberegler einstellbar
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        if (width == 0) return true
        val f = (e.x / width).coerceIn(0f, 1f)
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; sel = null; drag = -1; by = 0; decided = false
                parent.requestDisallowInterceptTouchEvent(true) // erst selbst entscheiden: ziehen oder scrollen
                postDelayed(longPress, 450)
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                val dx = kotlin.math.abs(e.x - downX); val dy = kotlin.math.abs(e.y - downY)
                val s = sel
                if (s != null) { s[1] = f; invalidate() }
                else if (!decided && dy > slop && dy > dx) { // senkrecht: Seite scrollen lassen
                    removeCallbacks(longPress); decided = true
                    parent.requestDisallowInterceptTouchEvent(false)
                } else if (!decided && dx > slop) {
                    removeCallbacks(longPress); decided = true
                    val x0 = downX / width * songLen; val edge = 24f / width * songLen
                    val wide = c1 - c0 > 4 * edge // Ränder nur bei breiten Clips; sonst (auch daneben) ganzen Clip verschieben
                    val hit = clips().indexOfLast { (a, b, _) -> x0 >= a - edge / 2 && x0 <= b + edge / 2 } // Zusatz-Clip unter dem Finger?
                    drag = when {
                        hit >= 0 -> 3 + hit
                        wide && kotlin.math.abs(x0 - c0) < edge -> 1 // Aufnahme: kürzen; Loop/Raster: verlängern
                        wide && kotlin.math.abs(x0 - c1) < edge -> 2
                        else -> 0
                    }
                }
                if (drag >= 0) {
                    var d = ((e.x - downX) / width * songLen).toLong()
                    if (bar > 0) d = kotlin.math.round(d.toDouble() / bar).toLong() * bar // Raster rastet auf Takte ein
                    if (drag >= 3) d = max(-clips()[drag - 3].first, d)
                    else if (drag != 2) d = max(-c0, d)
                    by = d; invalidate()
                }
            }
            android.view.MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                val s = sel
                when {
                    // Finger zittert beim langen Drücken: erst ab deutlicher Strecke (3× Touch-Slop) ist es eine Markierung, sonst das Menü
                    s != null -> { sel = null; if (kotlin.math.abs(s[1] - s[0]) * width > 3 * slop) onSelect(min(s[0], s[1]), max(s[0], s[1])) else { invalidate(); onLongTap(s[0]) } }
                    drag >= 0 -> { val d = drag; drag = -1; onDrag(d, by) }
                    !decided -> { onSeek(f); val now = System.currentTimeMillis(); if (now - lastTap < 350) { lastTap = 0; onDouble(f) } else lastTap = now }
                }
            }
            android.view.MotionEvent.ACTION_CANCEL -> { removeCallbacks(longPress); sel = null; drag = -1; invalidate() }
        }
        return true
    }
}

/** Zeitleiste unter den Spuren: Sekunden-Marken, rote Linie, Antippen = Position. */
class RulerView(ctx: Context, private val len: Long, head: Float, private val onSeek: (Float) -> Unit) : HeadView(ctx, head) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val sec = len.toDouble() / RATE
        val step = listOf(1, 2, 5, 10, 15, 30, 60, 120, 300).firstOrNull { sec / it <= w / resources.displayMetrics.density / 60 } ?: 600
        val minor = step / (if (step >= 10) 5.0 else if (step >= 2) 2.0 else 4.0)
        p.color = C.SLATE; p.textSize = 10f * resources.displayMetrics.density
        var s = 0.0
        while (s <= sec) {
            val x = (s / sec * w).toFloat(); val major = kotlin.math.abs(s / step - kotlin.math.round(s / step)) < 1e-6
            c.drawRect(x, 0f, x + 1, if (major) h * 0.45f else h * 0.22f, p)
            if (major) c.drawText("%d:%02d".format((s / 60).toInt(), kotlin.math.round(s % 60).toInt()), x + 3, h - 3, p)
            s += minor
        }
        p.color = C.RED; c.drawRect(head * w - 1, 0f, head * w + 1, h, p)
        val g = h * 0.35f // Griff oben an der roten Linie
        c.drawPath(android.graphics.Path().apply { moveTo(head * w - g, 0f); lineTo(head * w + g, 0f); lineTo(head * w, g * 1.2f); close() }, p)
    }

    /** Tippen oder ziehen: rote Linie setzen/bewegen. */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        if (width == 0) return true
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); onSeek((e.x / width).coerceIn(0f, 1f)) }
            android.view.MotionEvent.ACTION_MOVE, android.view.MotionEvent.ACTION_UP -> onSeek((e.x / width).coerceIn(0f, 1f))
        }
        return true
    }
}

/** Senkrechter Lautstärke-Regler fürs Mischpult: 0..1, oben = laut. onChange(wert, losgelassen). */
class FaderView(ctx: Context, private var v: Float, private val color: Int, private val onChange: (Float, Boolean) -> Unit) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val r = w / 3; val y = r + (1 - v) * (height - 2 * r); val bw = w / 10
        p.color = C.WAVE_LINE; c.drawRoundRect(w / 2 - bw, r, w / 2 + bw, height - r, bw, bw, p)
        p.color = color; c.drawRoundRect(w / 2 - bw, y, w / 2 + bw, height - r, bw, bw, p); c.drawCircle(w / 2, y, r, p)
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        if (height == 0) return true
        val r = width / 3f
        v = (1 - (e.y - r) / (height - 2 * r)).coerceIn(0f, 1f); invalidate()
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); onChange(v, false) }
            android.view.MotionEvent.ACTION_MOVE -> onChange(v, false)
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> onChange(v, true)
        }
        return true
    }
}
