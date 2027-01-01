package com.nitin.jarvis

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

object UiTheme {
    @JvmField var isDark: Boolean = true
    @JvmField var BG = 0xFF080C14.toInt()
    @JvmField var CARD = 0xFF101725.toInt()
    @JvmField var CODE_BG = 0xFF0A0F1A.toInt()
    @JvmField var SOFT_RED = 0xFF28131B.toInt()
    @JvmField var BORDER = 0xFF23304A.toInt()
    @JvmField var RED = 0xFFE11D48.toInt()
    @JvmField var RED_LIGHT = 0xFFFB7185.toInt()
    @JvmField var RED_DARK = 0xFF881337.toInt()
    @JvmField var CYAN = 0xFF22D3EE.toInt()
    @JvmField var EMERALD = 0xFF10B981.toInt()
    @JvmField var EMERALD_BG = 0xFF0C2A21.toInt()
    @JvmField var AMBER = 0xFFF59E0B.toInt()
    @JvmField var AMBER_BG = 0xFF2A1D0A.toInt()
    @JvmField var INK = 0xFFF1F5F9.toInt()
    @JvmField var MUTED = 0xFF94A3B8.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()

    fun applyPalette(dark: Boolean) {
        isDark = dark
        if (dark) {
            BG = 0xFF080C14.toInt()
            CARD = 0xFF101725.toInt()
            CODE_BG = 0xFF0A0F1A.toInt()
            SOFT_RED = 0xFF28131B.toInt()
            BORDER = 0xFF23304A.toInt()
            RED = 0xFFE11D48.toInt()
            RED_LIGHT = 0xFFFB7185.toInt()
            RED_DARK = 0xFF881337.toInt()
            EMERALD = 0xFF10B981.toInt()
            EMERALD_BG = 0xFF0C2A21.toInt()
            AMBER = 0xFFF59E0B.toInt()
            AMBER_BG = 0xFF2A1D0A.toInt()
            INK = 0xFFF1F5F9.toInt()
            MUTED = 0xFF94A3B8.toInt()
        } else {
            BG = 0xFFFFF5F7.toInt()
            CARD = 0xFFFFFFFF.toInt()
            CODE_BG = 0xFFFDF0F3.toInt()
            SOFT_RED = 0xFFFCE6EB.toInt()
            BORDER = 0xFFF1CFD7.toInt()
            RED = 0xFFD7193F.toInt()
            RED_LIGHT = 0xFFFF3860.toInt()
            RED_DARK = 0xFF8C0D29.toInt()
            EMERALD = 0xFF12805C.toInt()
            EMERALD_BG = 0xFFE3F5EE.toInt()
            AMBER = 0xFFC96A0A.toInt()
            AMBER_BG = 0xFFFEF3E2.toInt()
            INK = 0xFF26161A.toInt()
            MUTED = 0xFF70535A.toInt()
        }
    }

    fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density).toInt()

    fun round(c: Context, fill: Int, r: Int = 18, stroke: Int? = null, strokeDp: Int = 1): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(c, r).toFloat()
            if (stroke != null) setStroke(dp(c, strokeDp), stroke)
        }

    fun gradientRound(
        c: Context,
        start: Int,
        end: Int,
        r: Int = 20,
        orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TL_BR
    ): GradientDrawable = GradientDrawable(orientation, intArrayOf(start, end)).apply {
        cornerRadius = dp(c, r).toFloat()
    }

    fun iconView(c: Context, resId: Int, tint: Int, sizeDp: Int = 20): ImageView =
        ImageView(c).apply {
            setImageResource(resId)
            setColorFilter(tint)
            layoutParams = LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp))
        }

    fun segmentedPills(
        c: Context,
        labels: List<String>,
        selectedIndex: Int,
        onSelect: (Int) -> Unit
    ): LinearLayout {
        val row = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            background = round(c, BG, 14, BORDER, 1)
            setPadding(dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3))
        }
        val views = ArrayList<TextView>()
        fun paint(sel: Int) {
            views.forEachIndexed { idx, tv ->
                if (idx == sel) {
                    tv.background = gradientRound(c, RED_LIGHT, RED, 11)
                    tv.setTextColor(WHITE)
                    tv.typeface = Typeface.DEFAULT_BOLD
                } else {
                    tv.background = null
                    tv.setTextColor(MUTED)
                    tv.typeface = Typeface.DEFAULT
                }
            }
        }
        labels.forEachIndexed { idx, label ->
            val tv = TextView(c).apply {
                text = label
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(dp(c, 8), dp(c, 8), dp(c, 8), dp(c, 8))
                setOnClickListener {
                    paint(idx)
                    onSelect(idx)
                }
            }
            views.add(tv)
            row.addView(tv, LinearLayout.LayoutParams(0, -2, 1f))
        }
        paint(selectedIndex.coerceIn(0, (labels.size - 1).coerceAtLeast(0)))
        return row
    }

    @Suppress("DEPRECATION")
    fun switchRow(
        c: Context,
        title: String,
        subtitle: String,
        initial: Boolean,
        onChange: (Boolean) -> Unit
    ): Pair<LinearLayout, Switch> {
        val row = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(c, 8), 0, dp(c, 4))
        }
        val textCol = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        TextView(c).apply {
            text = title
            textSize = 13.5f
            setTextColor(INK)
            typeface = Typeface.DEFAULT_BOLD
            textCol.addView(this)
        }
        TextView(c).apply {
            text = subtitle
            textSize = 11.5f
            setTextColor(MUTED)
            textCol.addView(this)
        }
        val sw = Switch(c).apply {
            isChecked = initial
            setOnCheckedChangeListener { _, checked -> onChange(checked) }
        }
        row.addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(sw, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(c, 8) })
        return row to sw
    }
}

// Mini custom Sarvesh geometric S-core emblem for toolbar & hero card
class BrandMarkView(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sPath = Path()
    private val sparkPath = Path()

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = minOf(w, h) * 0.48f
        val cx = w / 2f
        val cy = h / 2f

        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, 0f, w, h, UiTheme.RED_LIGHT, UiTheme.RED_DARK, Shader.TileMode.CLAMP)
        cv.drawRoundRect(RectF(cx - r, cy - r, cx + r, cy + r), r * 0.56f, r * 0.56f, p)
        p.shader = null

        val sc = r * 0.04f
        p.style = Paint.Style.STROKE
        p.color = UiTheme.WHITE
        p.strokeWidth = 3.2f * sc
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        sPath.reset()
        sPath.moveTo(cx + 6f * sc, cy - 8f * sc)
        sPath.cubicTo(cx + 6f * sc, cy - 12f * sc, cx - 7f * sc, cy - 12f * sc, cx - 7f * sc, cy - 5.5f * sc)
        sPath.cubicTo(cx - 7f * sc, cy + 0.5f * sc, cx + 7f * sc, cy - 0.5f * sc, cx + 7f * sc, cy + 6.5f * sc)
        sPath.cubicTo(cx + 7f * sc, cy + 12f * sc, cx - 6f * sc, cy + 12f * sc, cx - 6f * sc, cy + 8.5f * sc)
        cv.drawPath(sPath, p)

        // Warm gold AI spark
        val sx = cx + 8.5f * sc
        val sy = cy - 8.5f * sc
        val sr = 4.2f * sc
        p.style = Paint.Style.FILL
        p.color = 0xFFFFE082.toInt()
        sparkPath.reset()
        sparkPath.moveTo(sx, sy - sr)
        sparkPath.lineTo(sx + sr * 0.28f, sy - sr * 0.28f)
        sparkPath.lineTo(sx + sr, sy)
        sparkPath.lineTo(sx + sr * 0.28f, sy + sr * 0.28f)
        sparkPath.lineTo(sx, sy + sr)
        sparkPath.lineTo(sx - sr * 0.28f, sy + sr * 0.28f)
        sparkPath.lineTo(sx - sr, sy)
        sparkPath.lineTo(sx - sr * 0.28f, sy - sr * 0.28f)
        sparkPath.close()
        cv.drawPath(sparkPath, p)
    }
}

// Live equalizer bar used during inline chat microphone recording
class WaveformView(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = UiTheme.RED
        style = Paint.Style.FILL
    }
    private var phase = 0f
    @Volatile private var smoothRms = 0.15f
    @Volatile private var targetRms = 0.15f

    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 900L
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            phase = it.animatedValue as Float
            smoothRms += (targetRms - smoothRms) * 0.28f
            invalidate()
        }
    }

    fun setRms(norm: Float) {
        targetRms = norm.coerceIn(0.08f, 1f)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(cv: Canvas) {
        val count = 14
        val w = width.toFloat()
        val h = height.toFloat()
        val gap = w / (count * 2f)
        val barW = gap * 1.15f
        val rect = RectF()
        for (i in 0 until count) {
            val wave = (sin((phase * 2f * PI) + i * 0.55) * 0.5 + 0.5).toFloat()
            val env = sin((i + 0.5f) / count * PI).toFloat()
            val barH = maxOf(h * 0.18f, h * (0.18f + 0.78f * smoothRms * (0.35f + 0.65f * wave) * (0.45f + 0.55f * env)))
            val cx = gap + i * gap * 2f
            rect.set(cx - barW / 2f, (h - barH) / 2f, cx + barW / 2f, (h + barH) / 2f)
            p.alpha = (165 + (90 * env)).toInt().coerceIn(120, 255)
            cv.drawRoundRect(rect, barW / 2f, barW / 2f, p)
        }
    }
}

// Audio-reactive glowing voice orb with orbiting ring for Voice Mode
class OrbView(c: Context) : View(c) {
    var mode = 0
        set(v) { field = v; invalidate() }
    @Volatile private var targetRms = 0f
    private var smoothRms = 0f
    private var t = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1600L
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            t = it.animatedValue as Float
            smoothRms += (targetRms - smoothRms) * 0.25f
            invalidate()
        }
    }

    fun setRms(norm: Float) {
        targetRms = norm.coerceIn(0f, 1f)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(cv: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val base = minOf(width, height) * 0.19f
        val color = when (mode) {
            1 -> UiTheme.RED
            2 -> UiTheme.AMBER
            3 -> UiTheme.EMERALD
            else -> 0xFFB08E96.toInt()
        }
        val amp = when (mode) { 1 -> 0.08f + smoothRms * 0.30f; 2 -> 0.06f; 3 -> 0.20f; else -> 0.03f }
        val spd = if (mode == 2) 3f else 1f
        val s = sin(t * spd * 2 * PI).toFloat()
        val r = base * (1f + amp * (0.45f + 0.55f * s))

        // Concentric glowing aura
        paint.style = Paint.Style.FILL
        for (i in 3 downTo 1) {
            paint.color = color
            paint.alpha = 20 + (3 - i) * 18
            cv.drawCircle(cx, cy, r * (1f + 0.26f * i), paint)
        }

        // Orbiting radar ring & dot
        val orbitR = base * 1.62f
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        paint.color = color
        paint.alpha = 85
        cv.drawCircle(cx, cy, orbitR, paint)
        val angle = t * 2 * PI * (if (mode == 2) 2.0 else 1.0)
        paint.style = Paint.Style.FILL
        paint.alpha = 210
        cv.drawCircle(cx + (cos(angle) * orbitR).toFloat(), cy + (sin(angle) * orbitR).toFloat(), 10f, paint)

        // Core sphere with subtle diagonal gradient
        paint.shader = LinearGradient(cx - r, cy - r, cx + r, cy + r, color, UiTheme.RED_DARK.let {
            if (mode == 1) it else color
        }, Shader.TileMode.CLAMP)
        paint.alpha = 255
        cv.drawCircle(cx, cy, r, paint)
        paint.shader = null

        // Inner pulse ring
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 4f
        paint.color = UiTheme.WHITE
        paint.alpha = 180
        cv.drawCircle(cx, cy, r * 0.42f, paint)
    }
}
