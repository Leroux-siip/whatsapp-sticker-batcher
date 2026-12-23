package com.leroux.wabatcher

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.*

class MemeCanvasView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    sealed class MemeLayer(var cx: Float = 0f, var cy: Float = 0f, var scale: Float = 1f, var rotation: Float = 0f)
    class TextLayer(var text: String, var color: Int, var sizePx: Float, cx: Float, cy: Float) : MemeLayer(cx, cy)
    class ImageLayer(val bmp: Bitmap, cx: Float, cy: Float) : MemeLayer(cx, cy)
    class CircleLayer(var color: Int, var strokeW: Float, var radius: Float, cx: Float, cy: Float) : MemeLayer(cx, cy)
    class ArrowLayer(var color: Int, var strokeW: Float, var halfLen: Float, cx: Float, cy: Float) : MemeLayer(cx, cy)
    class StrokeLayer(val path: Path, val color: Int, val strokeW: Float) : MemeLayer()

    private val layers = mutableListOf<MemeLayer>()
    private var selected: MemeLayer? = null
    private var bgBitmap: Bitmap? = null
    private var bgColor: Int = Color.parseColor("#1E293B")

    var brushMode = false
    var activeColor = Color.parseColor("#EF4444")
    var activeStroke = 14f
    var onEditTextRequest: ((TextLayer) -> Unit)? = null
    var onBrushStateChanged: ((Boolean) -> Unit)? = null

    private var curStroke: StrokeLayer? = null
    private var lastX = 0f; private var lastY = 0f
    private var lastSpan = 0f; private var lastAngle = 0f
    private var isPinching = false; private var lastTapMs = 0L
    private var lastTapLayer: MemeLayer? = null

    private val memeTypeface: Typeface = try {
        Typeface.createFromAsset(context.assets, "Anton-Regular.ttf")
    } catch (_: Exception) {
        try { Typeface.createFromAsset(context.assets, "fonts/Anton-Regular.ttf") }
        catch (_: Exception) { Typeface.DEFAULT_BOLD }
    }

    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND; textAlign = Paint.Align.CENTER
    }
    private val selP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8"); style = Paint.Style.STROKE; strokeWidth = 4f
        pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        val cap = (360 * resources.displayMetrics.density).toInt()
        val s = if (w > 0) min(w, cap) else cap
        setMeasuredDimension(s, s)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        drawContent(canvas, true)
    }

    private fun drawContent(c: Canvas, showSel: Boolean) {
        c.drawColor(bgColor)
        bgBitmap?.let { bmp ->
            val vr = width.toFloat() / height.coerceAtLeast(1).toFloat()
            val br = bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()
            val src = if (br > vr) {
                val cw = (bmp.height * vr).toInt(); val l = (bmp.width - cw) / 2
                Rect(l, 0, l + cw, bmp.height)
            } else {
                val ch = (bmp.width / vr).toInt(); val t = (bmp.height - ch) / 2
                Rect(0, t, bmp.width, t + ch)
            }
            c.drawBitmap(bmp, src, Rect(0, 0, width, height), null)
        }
        for (l in layers) drawLayer(c, l, showSel && l === selected)
    }

    private fun drawLayer(c: Canvas, l: MemeLayer, isSel: Boolean) {
        if (l is StrokeLayer) {
            strokeP.color = l.color; strokeP.strokeWidth = l.strokeW; c.drawPath(l.path, strokeP); return
        }
        c.save(); c.translate(l.cx, l.cy); c.rotate(l.rotation); c.scale(l.scale, l.scale)
        var bw = 60f; var bh = 60f
        when (l) {
            is TextLayer -> {
                fillP.typeface = memeTypeface; fillP.textSize = l.sizePx; fillP.color = l.color
                strokeP.typeface = memeTypeface; strokeP.textSize = l.sizePx
                strokeP.color = if (l.color == Color.BLACK) Color.WHITE else Color.BLACK
                strokeP.strokeWidth = max(6f, l.sizePx * 0.14f)
                val lines = l.text.split("\n")
                val lh = l.sizePx * 1.15f; val totalH = lines.size * lh
                val maxW = lines.maxOfOrNull { fillP.measureText(it) } ?: 60f
                lines.forEachIndexed { idx, ln ->
                    val y = -totalH / 2f + lh * (idx + 0.8f)
                    c.drawText(ln, 0f, y, strokeP); c.drawText(ln, 0f, y, fillP)
                }
                bw = maxW / 2f + 16f; bh = totalH / 2f + 14f
            }
            is ImageLayer -> {
                val base = min(width * 0.48f, 340f)
                val sc = min(base / l.bmp.width.coerceAtLeast(1), base / l.bmp.height.coerceAtLeast(1))
                val hw = l.bmp.width * sc / 2f; val hh = l.bmp.height * sc / 2f
                c.drawBitmap(l.bmp, null, RectF(-hw, -hh, hw, hh), null)
                bw = hw + 8f; bh = hh + 8f
            }
            is CircleLayer -> {
                strokeP.color = Color.BLACK; strokeP.strokeWidth = l.strokeW + 5f; c.drawCircle(0f, 0f, l.radius, strokeP)
                strokeP.color = l.color; strokeP.strokeWidth = l.strokeW; c.drawCircle(0f, 0f, l.radius, strokeP)
                bw = l.radius + l.strokeW; bh = bw
            }
            is ArrowLayer -> {
                val hl = l.halfLen; val hd = min(hl * 0.55f, 44f)
                val p = Path().apply {
                    moveTo(-hl, 0f); lineTo(hl, 0f)
                    moveTo(hl - hd, -hd * 0.65f); lineTo(hl, 0f); lineTo(hl - hd, hd * 0.65f)
                }
                strokeP.color = Color.BLACK; strokeP.strokeWidth = l.strokeW + 5f; c.drawPath(p, strokeP)
                strokeP.color = l.color; strokeP.strokeWidth = l.strokeW; c.drawPath(p, strokeP)
                bw = hl + l.strokeW; bh = hd + l.strokeW + 10f
            }
            else -> {}
        }
        if (isSel) { selP.strokeWidth = 4f / l.scale.coerceAtLeast(0.2f); c.drawRect(-bw, -bh, bw, bh, selP) }
        c.restore()
    }

    private fun hitLayer(x: Float, y: Float): MemeLayer? {
        for (i in layers.indices.reversed()) {
            val l = layers[i]
            if (l is StrokeLayer) continue
            val rad = Math.toRadians((-l.rotation).toDouble())
            val dx = x - l.cx; val dy = y - l.cy
            val lx = ((dx * cos(rad) - dy * sin(rad)) / l.scale.coerceAtLeast(0.1f)).toFloat()
            val ly = ((dx * sin(rad) + dy * cos(rad)) / l.scale.coerceAtLeast(0.1f)).toFloat()
            val (hw, hh) = when (l) {
                is TextLayer -> {
                    fillP.typeface = memeTypeface; fillP.textSize = l.sizePx
                    val ls = l.text.split("\n")
                    ((ls.maxOfOrNull { fillP.measureText(it) } ?: 80f) / 2f + 26f) to (ls.size * l.sizePx * 0.65f + 26f)
                }
                is ImageLayer -> {
                    val base = min(width * 0.48f, 340f)
                    val sc = min(base / l.bmp.width.coerceAtLeast(1), base / l.bmp.height.coerceAtLeast(1))
                    (l.bmp.width * sc / 2f + 16f) to (l.bmp.height * sc / 2f + 16f)
                }
                is CircleLayer -> (l.radius + 32f) to (l.radius + 32f)
                is ArrowLayer -> (l.halfLen + 28f) to 56f
                else -> 0f to 0f
            }
            if (abs(lx) <= hw && abs(ly) <= hh) return l
        }
        return null
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                if (brushMode) {
                    val p = Path().apply { moveTo(e.x, e.y) }
                    curStroke = StrokeLayer(p, activeColor, activeStroke).also { layers.add(it) }
                    selected = null; invalidate(); return true
                }
                val hit = hitLayer(e.x, e.y)
                val now = System.currentTimeMillis()
                if (hit is TextLayer && hit === lastTapLayer && now - lastTapMs < 350L) {
                    selected = hit; onEditTextRequest?.invoke(hit); lastTapMs = 0L; invalidate(); return true
                }
                selected = hit; lastTapLayer = hit; lastTapMs = now
                lastX = e.x; lastY = e.y; isPinching = false; invalidate()
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (!brushMode && e.pointerCount == 2 && selected != null) {
                    isPinching = true
                    val dx = e.getX(1) - e.getX(0); val dy = e.getY(1) - e.getY(0)
                    lastSpan = hypot(dx, dy); lastAngle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (brushMode && curStroke != null) {
                    curStroke?.path?.lineTo(e.x, e.y); invalidate(); return true
                }
                val s = selected ?: return true
                if (e.pointerCount >= 2) {
                    val dx = e.getX(1) - e.getX(0); val dy = e.getY(1) - e.getY(0)
                    val span = hypot(dx, dy)
                    val ang = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                    if (lastSpan > 12f) s.scale = (s.scale * (span / lastSpan)).coerceIn(0.2f, 6f)
                    s.rotation += (ang - lastAngle)
                    lastSpan = span; lastAngle = ang; isPinching = true; invalidate()
                } else if (!isPinching) {
                    s.cx += e.x - lastX; s.cy += e.y - lastY
                    lastX = e.x; lastY = e.y; invalidate()
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val keep = if (e.actionIndex == 0) 1 else 0
                if (e.pointerCount > keep) { lastX = e.getX(keep); lastY = e.getY(keep) }
                isPinching = true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                curStroke = null; isPinching = false
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return true
    }

    fun setBaseBitmap(bmp: Bitmap?) { bgBitmap = bmp; invalidate() }
    fun setBgColor(hex: Int) { bgColor = hex; invalidate() }
    fun addImageLayer(bmp: Bitmap) {
        val l = ImageLayer(bmp, width / 2f, height / 2f)
        layers.add(l); selected = l; turnOffBrush(); invalidate()
    }
    fun addTextLayer(text: String) {
        val sz = max(44f, width * 0.11f)
        val l = TextLayer(text, activeColor, sz, width / 2f, height * 0.28f)
        layers.add(l); selected = l; turnOffBrush(); invalidate()
    }
    fun addRedCircle() {
        val l = CircleLayer(activeColor, max(10f, activeStroke), max(60f, width * 0.18f), width / 2f, height / 2f)
        layers.add(l); selected = l; turnOffBrush(); invalidate()
    }
    fun addArrow() {
        val l = ArrowLayer(activeColor, max(10f, activeStroke), max(70f, width * 0.20f), width / 2f, height / 2f)
        layers.add(l); selected = l; turnOffBrush(); invalidate()
    }
    fun updateActiveColor(hex: Int) {
        activeColor = hex
        when (val s = selected) {
            is TextLayer -> s.color = hex
            is CircleLayer -> s.color = hex
            is ArrowLayer -> s.color = hex
            else -> {}
        }
        invalidate()
    }
    fun updateActiveSize(strokeVal: Float, textFactor: Float) {
        activeStroke = strokeVal
        when (val s = selected) {
            is TextLayer -> s.sizePx = max(28f, width * textFactor)
            is CircleLayer -> s.strokeW = strokeVal
            is ArrowLayer -> s.strokeW = strokeVal
            else -> {}
        }
        invalidate()
    }
    fun undo() { if (layers.isNotEmpty()) { val r = layers.removeAt(layers.lastIndex); if (r === selected) selected = null; invalidate() } }
    fun bringSelectedToFront() { selected?.let { layers.remove(it); layers.add(it); invalidate() } }
    fun deleteSelected() { selected?.let { layers.remove(it); selected = null; invalidate() } }
    fun clearAll() { layers.clear(); selected = null; bgBitmap = null; invalidate() }
    private fun turnOffBrush() { if (brushMode) { brushMode = false; onBrushStateChanged?.invoke(false) } }

    fun renderBitmap(outSize: Int = 1024): Bitmap {
        val bmp = Bitmap.createBitmap(outSize, outSize, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val sc = if (width > 0) outSize.toFloat() / width.toFloat() else 1f
        c.scale(sc, sc); drawContent(c, false); return bmp
    }
}
