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
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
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
    private val peakCache = HashMap<Int, FloatArray>()
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var tracksBox: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var seek: SeekBar
    private lateinit var timeView: TextView
    private lateinit var tempoBtn: Button
    private lateinit var latBtn: Button

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        actionBar?.setBackgroundDrawable(ColorDrawable(C.MAIN))
        window.statusBarColor = C.MAIN_DARK
        openSong(prefs().getString("current", null))

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(24)) }
        fun add(v: View, top: Int = 8) = root.addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) })

        updateBtn = button3d("", C.AMBER) { doUpdate() }.apply { visibility = View.GONE }
        add(updateBtn)
        titleView = TextView(this).apply {
            textSize = 22f; typeface = Typeface.DEFAULT_BOLD; setTextColor(C.TEXT)
            setOnClickListener { renameSong() }
        }
        add(titleView)
        add(row(button3d("▶  Abspielen", C.GREEN) { play() }, button3d("■  Stopp", C.RED) { stopAll() }))
        seek = SeekBar(this).apply {
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    if (fromUser && !busy()) { seekPos = p.toLong() * RATE / 10; showTime() }
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }
        add(seek)
        timeView = TextView(this).apply { setTextColor(C.SLATE); gravity = Gravity.CENTER }
        add(timeView, 0)
        tempoBtn = button3d("", C.SLATE) { tempoDialog() }
        add(row(tempoBtn, button3d("Songs", C.SLATE) { songsDialog() }))

        add(sectionTitle("Spuren"))
        tracksBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        add(tracksBox, 0)

        add(sectionTitle("Fertigen Song speichern"))
        add(row(button3d("Als M4A (klein)", C.MAIN) { export("m4a") }, button3d("Als WAV (beste Qualität)", C.MAIN) { export("wav") }), 0)
        add(hint("M4A spielt auf Handy, PC, Auto und Fernseher. Du wählst den Speicherort selbst, z. B. „Download“ oder deine Nextcloud."), 4)

        add(sectionTitle("Einstellungen"))
        latBtn = button3d("", C.SLATE) { latencyDialog() }
        add(latBtn, 0)
        add(button3d("App-Update-Token  ·  v${BuildConfig.VERSION_NAME}", C.SLATE) { tokenDialog() })

        setContentView(ScrollView(this).apply {
            addView(root); fitsSystemWindows = true
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(C.BG_TOP, C.BG_BOTTOM))
        })
        refresh()
        checkUpdate()
        onNewIntent(intent)
    }

    override fun onDestroy() { stopAll(); super.onDestroy() }

    // --- Song-Speicher: filesDir/songs/<id>/song.json + spurN.pcm ---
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
        seekPos = 0
        save()
    }

    private fun save() = File(dir, "song.json").writeText(song.toJson().toString())

    private fun songLen() = Mixer(song, dir).use { it.length() }
    private var songLength = 0L // in refresh() aktualisiert, damit die Zeitanzeige nicht ständig Dateien öffnet

    // --- Anzeige ---
    private fun refresh() {
        titleView.text = "${song.name}  ✎"
        tempoBtn.text = "Tempo: ${song.bpm} BPM"
        latBtn.text = "Aufnahme-Ausgleich: ${latency()} ms"
        songLength = songLen()
        seek.max = max(1, (songLength * 10 / RATE).toInt())
        seek.progress = (seekPos * 10 / RATE).toInt()
        showTime()
        tracksBox.removeAllViews()
        song.tracks.forEachIndexed { i, t ->
            tracksBox.addView(trackCard(i, t), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        }
    }

    private fun showTime() { timeView.text = "${time(seekPos)} / ${time(max(songLength, seekPos))}" }

    private fun time(frames: Long): String { val s = frames / RATE; return "%d:%02d".format(s / 60, s % 60) }

    private fun audioFrames(i: Int) = audioFile(dir, i).length() / 2

    private fun trackCard(i: Int, t: Track): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = card(); elevation = dp(2).toFloat()
            setPadding(dp(10), dp(8), dp(10), dp(6)); alpha = if (t.mute) 0.55f else 1f
        }
        val info = when (t.kind) {
            Kind.EMPTY -> "leer"
            Kind.AUDIO -> "Aufnahme · " + time(max(0L, audioFrames(i) - t.cutStart - t.cutEnd))
            Kind.DRUMS -> "Schlagzeug · ${t.bars} Takte"
        } + if (t.mute) " · stumm" else ""
        box.addView(TextView(this).apply {
            text = "${i + 1}. ${t.name}   ($info)"; textSize = 15f; setTextColor(C.TEXT); typeface = Typeface.DEFAULT_BOLD
        })
        if (t.kind != Kind.EMPTY) {
            val len = audioFrames(i).toFloat()
            val view = if (t.kind == Kind.AUDIO) TrackView(this, peaksFor(i), t.cutStart / len, 1 - t.cutEnd / len, null)
            else TrackView(this, null, 0f, 1f, t.steps)
            box.addView(view, LinearLayout.LayoutParams(MATCH_PARENT, dp(40)).apply { topMargin = dp(4) })
        }
        val btns = when {
            recTrack == i -> listOf(small("■  Aufnahme stoppen", C.RED) { stopAll() })
            t.kind == Kind.EMPTY -> listOf(
                small("🎤 Aufnehmen", C.RED) { record(i) },
                small("🥁 Schlagzeug", C.MAIN) { t.kind = Kind.DRUMS; Drums.preset(t, "Rock"); save(); refresh(); drumEditor(i) })
            else -> listOf(
                if (t.kind == Kind.AUDIO) small("● Neu", C.RED) { record(i) } else small("Raster", C.MAIN) { drumEditor(i) },
                small(if (t.mute) "Ton an" else "Stumm", C.SLATE) { t.mute = !t.mute; save(); refresh() },
                small("Bearbeiten", C.SLATE) { editDialog(i) })
        }
        box.addView(row(*btns.toTypedArray()))
        return box
    }

    /** Umriss im Hintergrund berechnen; leeres Array = läuft schon. */
    private fun peaksFor(i: Int): FloatArray? {
        peakCache[i]?.let { return it }
        val f = audioFile(dir, i)
        if (!f.exists()) return null
        peakCache[i] = FloatArray(0)
        thread { val p = peaks(f, 150); runOnUiThread { peakCache[i] = p; if (!busy()) refresh() } }
        return null
    }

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
            val p = recorder?.let { recFrom + it.frames } ?: player?.pos ?: return
            seekPos = p
            val tenth = (p * 10 / RATE).toInt()
            if (tenth > seek.max) seek.max = tenth
            seek.progress = tenth
            showTime()
            ui.postDelayed(this, 100)
        }
    }

    private fun startTick() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        ui.post(tick)
    }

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
        if (song.tracks[i].kind != Kind.EMPTY) confirm("Spur ${i + 1} wird durch die neue Aufnahme ersetzt. Weiter?") { startRecording(i) }
        else startRecording(i)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        if (res.firstOrNull() == PackageManager.PERMISSION_GRANTED) toast("Mikrofon erlaubt – bitte nochmal auf Aufnehmen tippen")
        else toast("Ohne Mikrofon-Erlaubnis keine Aufnahme")
    }

    private fun tmpFile() = File(dir, "aufnahme.tmp")

    private fun startRecording(i: Int) {
        val r = try { Recorder(tmpFile()) } catch (e: Exception) { toast("${e.message}"); return }
        recTrack = i
        recFrom = seekPos
        // die anderen Spuren laufen mit, damit man passend einspielen kann
        player = Player(song, dir, skip = i).also { it.start(recFrom) {} }
        r.start()
        recorder = r
        refresh()
        startTick()
    }

    private fun stopAll() {
        ui.removeCallbacks(tick)
        player?.stop(); player = null
        recorder?.let { r ->
            r.stop(); recorder = null
            val i = recTrack
            recTrack = -1
            if (r.frames > RATE / 10) {
                val t = song.tracks[i]
                audioFile(dir, i).delete()
                tmpFile().renameTo(audioFile(dir, i))
                t.kind = Kind.AUDIO; t.start = recFrom; t.cutEnd = 0
                t.cutStart = min(latency().toLong() * RATE / 1000, r.frames - 1)
                peakCache.remove(i)
                save()
            } else tmpFile().delete()
        }
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        refresh()
    }

    // --- Schlagzeug-Raster ---
    private fun drumEditor(i: Int) {
        stopAll()
        val t = song.tracks[i]
        var preview: Player? = null
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(6), dp(10), dp(6)) }
        box.addView(hint("Jede Zeile ist ein Instrument, jedes Kästchen ein Schlag. 16 Kästchen = 1 Takt, die Farbgruppen sind die 4 Zählzeiten (1-2-3-4). Volle Kästchen spielen. Auf den Namen tippen = Klang anhören."))
        val cells = ArrayList<Triple<View, Int, Int>>()
        fun paint() = cells.forEach { (v, r, k) -> v.setBackgroundColor(if (t.steps[r][k]) C.MAIN else if (k / 4 % 2 == 0) C.CELL_A else C.CELL_B) }
        Drums.NAMES.forEachIndexed { r, name ->
            val line = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            line.addView(TextView(this).apply {
                text = name; textSize = 12f; setTextColor(C.TEXT); setOnClickListener { playOnce(Drums.SOUNDS[r]) }
            }, LinearLayout.LayoutParams(dp(62), WRAP_CONTENT))
            for (k in 0 until STEPS) {
                val v = View(this).apply { setOnClickListener { t.steps[r][k] = !t.steps[r][k]; paint() } }
                line.addView(v, LinearLayout.LayoutParams(0, dp(34), 1f).apply { setMargins(if (k % 4 == 0) dp(3) else dp(1), dp(1), dp(1), dp(1)) })
                cells += Triple(v, r, k)
            }
            box.addView(line, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
        }
        paint()
        lateinit var playBtn: Button
        playBtn = small("▶ Anhören", C.GREEN) {
            val p = preview
            if (p != null) { p.stop(); preview = null; playBtn.text = "▶ Anhören"; return@small }
            // Vorschau: nur dieses Muster, 1 Takt in Schleife; teilt sich steps -> Änderungen sofort hörbar
            val s = Song("vorschau").apply { bpm = song.bpm }
            s.tracks[0].apply { kind = Kind.DRUMS; bars = 1; steps = t.steps }
            preview = Player(s, dir).also { it.start(0, loop = true) {} }
            playBtn.text = "■ Stopp"
        }
        val presetBtn = small("Vorlage", C.MAIN) {
            val names = Drums.PRESETS.keys.toTypedArray()
            AlertDialog.Builder(this).setTitle("Vorlage wählen").setItems(names) { _, w -> Drums.preset(t, names[w]); paint() }.show()
        }
        box.addView(row(playBtn, presetBtn), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        box.addView(hint("Länge und Startpunkt stellst du unter „Bearbeiten“ ein. Tempo gilt für den ganzen Song."))
        AlertDialog.Builder(this).setTitle("Schlagzeug – ${t.name}").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Fertig", null)
            .setOnDismissListener { preview?.stop(); save(); refresh() }
            .show()
    }

    // --- Spur bearbeiten ---
    /** Schieberegler mit −/+ für Feineinstellung. */
    private fun slider(box: LinearLayout, label: String, lo: Int, hi: Int, v: Int, fmt: (Int) -> String): SeekBar {
        val tv = TextView(this).apply { setTextColor(C.TEXT); setPadding(0, dp(12), 0, 0) }
        val top = max(lo + 1, hi)
        val sb = SeekBar(this).apply { min = lo; max = top; progress = v.coerceIn(lo, top) }
        fun upd() { tv.text = "$label: ${fmt(sb.progress)}" }
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, u: Boolean) = upd()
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
        val audio = t.kind == Kind.AUDIO
        val len = (audioFrames(i) / cs).toInt()
        val startS = if (audio) slider(box, "Beginnt bei", 0, (songLength / cs).toInt() + 3000, (t.start / cs).toInt(), ::sec) else null
        val cutA = if (audio) slider(box, "Anfang abschneiden", 0, len, (t.cutStart / cs).toInt(), ::sec) else null
        val cutB = if (audio) slider(box, "Ende abschneiden", 0, len, (t.cutEnd / cs).toInt(), ::sec) else null
        if (audio) box.addView(hint("Klingt die Aufnahme zu spät, „Anfang abschneiden“ etwas erhöhen."))
        val startBar = if (!audio) slider(box, "Beginnt bei Takt", 0, 64, t.startBar) { "${it + 1}" } else null
        val bars = if (!audio) slider(box, "Anzahl Takte", 1, 64, t.bars) { "$it" } else null
        AlertDialog.Builder(this).setTitle("Spur ${i + 1} bearbeiten").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("OK") { _, _ ->
                t.name = name.text.toString().trim().ifEmpty { "Spur ${i + 1}" }
                t.vol = vol.progress / 100f
                t.pan = pan.progress / 100f - 1
                if (startS != null && cutA != null && cutB != null) {
                    t.start = startS.progress.toLong() * cs
                    t.cutStart = cutA.progress.toLong() * cs
                    // mind. 0,1 s muss übrig bleiben
                    t.cutEnd = min(cutB.progress.toLong() * cs, max(0L, audioFrames(i) - t.cutStart - RATE / 10))
                }
                startBar?.let { t.startBar = it.progress }
                bars?.let { t.bars = it.progress }
                save(); refresh()
            }
            .setNegativeButton("Abbrechen", null)
            .setNeutralButton("Spur leeren") { _, _ ->
                confirm("Spur ${i + 1} wirklich leeren? Die Aufnahme geht verloren.") {
                    audioFile(dir, i).delete(); t.clear(); peakCache.remove(i); save(); refresh()
                }
            }.show()
    }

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
            .setPositiveButton("OK") { _, _ -> song.bpm = sb.progress; save(); refresh() }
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
        val uri = data?.data
        if (req != 2 || res != RESULT_OK || uri == null) return
        toast("Speichere … bitte warten")
        val kind = exportKind
        thread {
            try {
                contentResolver.openOutputStream(uri)!!.use { out ->
                    if (kind == "wav") exportWav(song, dir, out)
                    else {
                        val tmp = File(cacheDir, "export.m4a")
                        exportM4a(song, dir, tmp)
                        tmp.inputStream().use { it.copyTo(out) }
                        tmp.delete()
                    }
                }
                toast("Gespeichert ✔")
            } catch (e: Exception) { toast("Fehler beim Speichern: ${e.message}") }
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

/** Wellenform (Aufnahme, abgeschnittene Teile blass) oder Mini-Raster (Schlagzeug). */
class TrackView(ctx: Context, private val peaks: FloatArray?, private val from: Float, private val to: Float,
                private val steps: Array<BooleanArray>?) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (peaks != null && peaks.isNotEmpty()) {
            val n = peaks.size
            for (k in 0 until n) {
                p.color = C.MAIN
                p.alpha = if (k < from * n || k > to * n) 50 else 255
                val x = k * w / n; val y = peaks[k] * h / 2
                c.drawRect(x, h / 2 - y, x + max(1f, w / n - 1), h / 2 + y + 1, p)
            }
        }
        steps?.let { s ->
            val cw = w / STEPS; val rh = h / s.size
            for (r in s.indices) for (k in 0 until STEPS) {
                p.color = if (s[r][k]) C.MAIN else if (k / 4 % 2 == 0) C.CELL_A else C.CELL_B
                c.drawRect(k * cw + 1, r * rh + 1, (k + 1) * cw - 1, (r + 1) * rh - 1, p)
            }
        }
    }
}
