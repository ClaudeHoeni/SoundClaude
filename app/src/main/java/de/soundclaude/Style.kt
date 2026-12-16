package de.soundclaude

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.widget.Button
import android.widget.TextView

/** Farben; dark wird beim Start aus der Einstellung „Darstellung“ (System/Hell/Dunkel) gesetzt. */
object C {
    var dark = false
    private fun c(light: Long, night: Long) = (if (dark) night else light).toInt()
    val MAIN get() = c(0xFF6A3DE8, 0xFF8B67F0)   // Violett
    val MAIN_DARK get() = c(0xFF4E25C4, 0xFF2A1A5E)
    val GREEN get() = c(0xFF2E9E5B, 0xFF2E8B57)
    val RED get() = c(0xFFD9534F, 0xFFC9463F)
    val AMBER get() = c(0xFFF0A020, 0xFFD08A10)
    val SLATE get() = c(0xFF607D8B, 0xFF546E7A)
    val TEXT get() = c(0xFF263238, 0xFFE6E3F0)
    val BG_TOP get() = c(0xFFF0EBFD, 0xFF16131F)
    val BG_BOTTOM get() = c(0xFFF8F7FB, 0xFF1C1828)
    val CARD get() = c(0xFFFFFFFF, 0xFF25202F)
    val CELL_A get() = c(0xFFE3DCF7, 0xFF3A2F5E)  // Kästchen-Gruppen abwechselnd
    val CELL_B get() = c(0xFFF2EFFA, 0xFF2B2540)
    val WAVE_BG get() = c(0xFFE9E7F0, 0xFF1E1A28)
    val WAVE_LINE get() = c(0xFFB7AEDB, 0xFF4A4166)
    // Spurfarben wie in einer DAW: Kopf, Clip und Mischpult-Kanal tragen dieselbe Farbe (wie im Web)
    private val TRACK = longArrayOf(0xFFE5484D, 0xFFF76B15, 0xFFE5A000, 0xFF46A758, 0xFF12A594, 0xFF00A2C7, 0xFF3E63DD, 0xFF8E4EC6, 0xFFD6409F, 0xFFA18072, 0xFF6E56CF, 0xFF30A46C)
    fun track(i: Int) = TRACK[i % TRACK.size].toInt()
}

fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

private fun shade(c: Int, f: Float): Int {
    val t = if (f < 0) 0 else 255
    val p = Math.abs(f)
    fun ch(x: Int) = (x + (t - x) * p).toInt()
    return Color.argb(Color.alpha(c), ch(Color.red(c)), ch(Color.green(c)), ch(Color.blue(c)))
}

/** 3D-Knopf: heller Verlauf oben, dunkle "Kante" unten; beim Drücken sinkt er ein. */
fun Context.button3d(label: String, color: Int, onClick: () -> Unit) = Button(this).apply {
    val r = dp(14).toFloat()
    val edge = dp(5)
    fun face(top: Int, bottom: Int) = LayerDrawable(arrayOf(
        GradientDrawable().apply { cornerRadius = r; setColor(shade(color, -0.35f)) },
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(shade(color, 0.25f), color)).apply {
            cornerRadius = r; setStroke(dp(1), shade(color, 0.4f))
        },
    )).apply { setLayerInset(1, 0, top, 0, bottom) }
    background = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), face(edge - dp(1), dp(1)))
        addState(intArrayOf(-android.R.attr.state_enabled), face(0, edge).apply { alpha = 120 })
        addState(intArrayOf(), face(0, edge))
    }
    stateListAnimator = null
    elevation = dp(3).toFloat()
    text = label
    isAllCaps = false
    textSize = 15f
    typeface = Typeface.DEFAULT_BOLD
    setTextColor(Color.WHITE)
    setShadowLayer(2f, 0f, 1.5f, 0x66000000)
    setPadding(dp(12), dp(14), dp(12), dp(18))
    setOnClickListener { onClick() }
}

fun Context.card(color: Int = C.CARD) = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(color) }

fun Context.sectionTitle(t: String) = TextView(this).apply {
    text = t; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(C.SLATE)
    isAllCaps = true; letterSpacing = 0.1f; setPadding(dp(4), dp(18), 0, dp(6))
}
