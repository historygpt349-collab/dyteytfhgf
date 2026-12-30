package dev.freedive

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// Native Liquid Glass design helpers for Android 12+ (API 31+):
// translucent frosted surfaces, top-edge specular sheen, luminous hairline borders,
// blurred drifting aurora orbs, and spring press physics.
internal fun glassCard(context: Context, dark: Boolean, radiusDp: Int = 24): Drawable {
    val d = context.resources.displayMetrics.density
    val r = radiusDp * d
    val base = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        if (dark) intArrayOf(0x6B4B3A54, 0x4E302438) else intArrayOf(0xCCFFFFFF.toInt(), 0x99FFF2F6.toInt())
    ).apply {
        cornerRadius = r
        setStroke((1.2f * d).toInt().coerceAtLeast(1), if (dark) 0x52FFFFFF else 0xC8FFFFFF.toInt())
    }
    val sheen = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        if (dark) intArrayOf(0x28FFFFFF, 0x04FFFFFF, 0x00000000)
        else intArrayOf(0x88FFFFFF.toInt(), 0x18FFFFFF, 0x00FFFFFF)
    ).apply {
        cornerRadius = r
    }
    val layer = LayerDrawable(arrayOf(base, sheen))
    val rippleColor = if (dark) 0x2EFFFFFF else 0x1FB23660
    return RippleDrawable(ColorStateList.valueOf(rippleColor), layer, GradientDrawable().apply {
        setColor(Color.WHITE)
        cornerRadius = r
    })
}

internal fun glassPill(context: Context, accent: Int, dark: Boolean, radiusDp: Int = 28): Drawable {
    val d = context.resources.displayMetrics.density
    val r = radiusDp * d
    val lighter = blendWhite(accent, if (dark) 0.18f else 0.24f)
    val base = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(lighter, accent)
    ).apply {
        cornerRadius = r
        setStroke((1.2f * d).toInt().coerceAtLeast(1), if (dark) 0x66FFFFFF else 0x88FFFFFF.toInt())
    }
    val sheen = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0x50FFFFFF, 0x0CFFFFFF, 0x00FFFFFF)
    ).apply {
        cornerRadius = r
    }
    val layer = LayerDrawable(arrayOf(base, sheen))
    return RippleDrawable(ColorStateList.valueOf(0x38FFFFFF), layer, GradientDrawable().apply {
        setColor(Color.WHITE)
        cornerRadius = r
    })
}

private fun blendWhite(color: Int, factor: Float): Int {
    val r = (Color.red(color) + (255 - Color.red(color)) * factor).toInt().coerceIn(0, 255)
    val g = (Color.green(color) + (255 - Color.green(color)) * factor).toInt().coerceIn(0, 255)
    val b = (Color.blue(color) + (255 - Color.blue(color)) * factor).toInt().coerceIn(0, 255)
    return Color.argb(Color.alpha(color), r, g, b)
}

@SuppressLint("ClickableViewAccessibility")
internal fun View.attachGlassPress(scaleDown: Float = 0.955f) {
    setOnTouchListener { view, event ->
        if (!ValueAnimator.areAnimatorsEnabled()) return@setOnTouchListener false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> view.animate()
                .scaleX(scaleDown).scaleY(scaleDown)
                .setDuration(90L)
                .setInterpolator(DecelerateInterpolator())
                .start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.animate()
                .scaleX(1f).scaleY(1f)
                .setDuration(260L)
                .setInterpolator(OvershootInterpolator(1.6f))
                .start()
        }
        false
    }
}

internal fun View.glassEnter(delayMs: Long = 0L, offsetDp: Float = 14f) {
    if (!ValueAnimator.areAnimatorsEnabled()) return
    val d = resources.displayMetrics.density
    alpha = 0f
    translationY = offsetDp * d
    animate()
        .alpha(1f)
        .translationY(0f)
        .setStartDelay(delayMs)
        .setDuration(380L)
        .setInterpolator(DecelerateInterpolator(1.8f))
        .start()
}

// Softly drifting iridescent aurora orbs blurred by Android 12+ RenderEffect for a liquid glass backdrop.
@SuppressLint("ViewConstructor")
internal class LiquidBackdropView(context: Context, private val dark: Boolean) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var phase = 0f
    private val orbColors = if (dark) {
        intArrayOf(0x52B23660, 0x466366F1, 0x3D14B8A6, 0x42F472B6)
    } else {
        intArrayOf(0x3DFFB2C9, 0x30C7D2FE, 0x2F99F6E4, 0x33FDE68A)
    }
    private val anim = ValueAnimator.ofFloat(0f, (2.0 * PI).toFloat()).apply {
        duration = 16000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = false
        isFocusable = false
        setRenderEffect(RenderEffect.createBlurEffect(68f, 68f, Shader.TileMode.CLAMP))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (ValueAnimator.areAnimatorsEnabled()) anim.start()
    }

    override fun onDetachedFromWindow() {
        anim.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val base = minOf(w, h)

        drawOrb(canvas, w * (0.20f + 0.14f * cos(phase)), h * (0.18f + 0.08f * sin(phase)), base * 0.56f, orbColors[0])
        drawOrb(canvas, w * (0.82f - 0.12f * sin(phase * 0.8f)), h * (0.28f + 0.11f * cos(phase)), base * 0.52f, orbColors[1])
        drawOrb(canvas, w * (0.30f + 0.15f * sin(phase)), h * (0.76f - 0.09f * cos(phase * 0.9f)), base * 0.54f, orbColors[2])
        drawOrb(canvas, w * (0.78f - 0.10f * cos(phase * 1.1f)), h * (0.82f + 0.07f * sin(phase)), base * 0.46f, orbColors[3])
    }

    private fun drawOrb(canvas: Canvas, cx: Float, cy: Float, radius: Float, color: Int) {
        paint.shader = RadialGradient(cx, cy, radius, color, color and 0x00FFFFFF, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, radius, paint)
    }
}
