package de.soundclaude

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.widget.Button
import android.widget.TextView

object C {
    const val MAIN = 0xFF6A3DE8.toInt()   // Violett
    const val MAIN_DARK = 0xFF4E25C4.toInt()
    const val GREEN = 0xFF2E9E5B.toInt()
    const val RED = 0xFFD9534F.toInt()
    const val AMBER = 0xFFF0A020.toInt()
    const val SLATE = 0xFF607D8B.toInt()
    const val TEXT = 0xFF263238.toInt()
    const val BG_TOP = 0xFFF0EBFD.toInt()
    const val BG_BOTTOM = 0xFFF8F7FB.toInt()
    const val CELL_A = 0xFFE3DCF7.toInt()  // Kästchen-Gruppen abwechselnd
    const val CELL_B = 0xFFF2EFFA.toInt()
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

fun Context.card(color: Int = Color.WHITE) = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(color) }

fun Context.sectionTitle(t: String) = TextView(this).apply {
    text = t; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(C.SLATE)
    isAllCaps = true; letterSpacing = 0.1f; setPadding(dp(4), dp(18), 0, dp(6))
}
