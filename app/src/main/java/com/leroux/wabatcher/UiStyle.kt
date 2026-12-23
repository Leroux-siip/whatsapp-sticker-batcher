package com.leroux.wabatcher

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.TextView
import androidx.core.view.ViewCompat

object UiStyle {
    const val BG_DARK = "#0B1120"
    const val CARD = "#162032"
    const val CARD_STROKE = "#27354D"
    const val INPUT = "#0F172A"
    const val WA_GREEN = "#25D366"
    const val INDIGO = "#6366F1"
    const val AMBER = "#F59E0B"
    const val DANGER = "#EF4444"
    const val MUTED = "#243248"
    const val TEXT_MAIN = "#F8FAFC"

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    fun box(ctx: Context, fill: String, radiusDp: Int, stroke: String? = null, strokeDp: Int = 1): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.parseColor(fill))
            cornerRadius = dp(ctx, radiusDp).toFloat()
            if (stroke != null) setStroke(dp(ctx, strokeDp), Color.parseColor(stroke))
        }

    fun roundClip(v: View, radiusDp: Int) {
        val r = dp(v.context, radiusDp).toFloat()
        v.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, r)
            }
        }
        v.clipToOutline = true
    }

    fun styleCard(v: View) { v.background = box(v.context, CARD, 18, CARD_STROKE, 1) }

    fun styleInput(et: EditText) {
        et.background = box(et.context, INPUT, 12, CARD_STROKE, 1)
        et.setTextColor(Color.parseColor(TEXT_MAIN))
        et.setHintTextColor(Color.parseColor("#64748B"))
        val p = dp(et.context, 12)
        et.setPadding(p, p, p, p)
    }

    fun styleBtn(v: TextView, fill: String, textHex: String = "#FFFFFF", radiusDp: Int = 12, stroke: String? = null) {
        ViewCompat.setBackgroundTintList(v, null)
        v.background = box(v.context, fill, radiusDp, stroke, 1)
        v.setTextColor(Color.parseColor(textHex))
    }
}
