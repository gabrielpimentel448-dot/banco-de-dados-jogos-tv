package com.dadosgames.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator

/**
 * Logo neon |S| em Canvas vetorial de alta nitidez (estilo minimalista preto/azul/violeta).
 * Sem dependencia de arquivo externo — escala perfeitamente em qualquer tela.
 */
class BrandLogoView(context: Context) : View(context) {

    private var glowAlpha = 180
    private val animator = ValueAnimator.ofInt(125, 255).apply {
        duration = 1600L
        repeatMode = ValueAnimator.REVERSE
        repeatCount = ValueAnimator.INFINITE
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener {
            glowAlpha = it.animatedValue as Int
            invalidate()
        }
    }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#03050C") }
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val bladePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.MITER
    }
    private val sPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
        strokeJoin = Paint.Join.MITER
        strokeCap = Paint.Cap.SQUARE
    }
    private val rect = RectF()
    private val path = Path()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animator.isStarted) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val u = minOf(w, h)
        val ox = (w - u) / 2f
        val oy = (h - u) / 2f
        val pad = u * 0.08f
        val r = u * 0.16f

        rect.set(ox + pad, oy + pad, ox + u - pad, oy + u - pad)
        canvas.drawRoundRect(rect, r, r, bgPaint)

        framePaint.strokeWidth = (u * 0.028f).coerceAtLeast(2f)
        framePaint.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(Color.parseColor("#38BDF8"), Color.parseColor("#3B82F6"), Color.parseColor("#A855F7")),
            null, Shader.TileMode.CLAMP
        )
        framePaint.alpha = glowAlpha
        canvas.drawRoundRect(rect, r, r, framePaint)

        bladePaint.strokeWidth = (u * 0.026f).coerceAtLeast(2f)
        bladePaint.shader = LinearGradient(
            ox, oy + u * 0.18f, ox + u, oy + u * 0.84f,
            intArrayOf(Color.parseColor("#38BDF8"), Color.parseColor("#6366F1"), Color.parseColor("#A855F7")),
            null, Shader.TileMode.CLAMP
        )
        // Lamina esquerda
        path.reset()
        path.moveTo(ox + u * 0.22f, oy + u * 0.20f)
        path.lineTo(ox + u * 0.27f, oy + u * 0.26f)
        path.lineTo(ox + u * 0.31f, oy + u * 0.82f)
        path.lineTo(ox + u * 0.28f, oy + u * 0.78f)
        path.close()
        canvas.drawPath(path, bladePaint)

        // Lamina direita
        path.reset()
        path.moveTo(ox + u * 0.78f, oy + u * 0.20f)
        path.lineTo(ox + u * 0.73f, oy + u * 0.26f)
        path.lineTo(ox + u * 0.69f, oy + u * 0.82f)
        path.lineTo(ox + u * 0.72f, oy + u * 0.78f)
        path.close()
        canvas.drawPath(path, bladePaint)

        // S geometrico central
        sPaint.strokeWidth = (u * 0.032f).coerceAtLeast(2.2f)
        path.reset()
        path.moveTo(ox + u * 0.68f, oy + u * 0.29f)
        path.lineTo(ox + u * 0.43f, oy + u * 0.29f)
        path.lineTo(ox + u * 0.33f, oy + u * 0.39f)
        path.lineTo(ox + u * 0.33f, oy + u * 0.51f)
        path.lineTo(ox + u * 0.57f, oy + u * 0.57f)
        path.lineTo(ox + u * 0.57f, oy + u * 0.64f)
        path.lineTo(ox + u * 0.40f, oy + u * 0.64f)
        path.lineTo(ox + u * 0.32f, oy + u * 0.73f)
        path.lineTo(ox + u * 0.60f, oy + u * 0.73f)
        path.lineTo(ox + u * 0.67f, oy + u * 0.65f)
        path.lineTo(ox + u * 0.67f, oy + u * 0.53f)
        path.lineTo(ox + u * 0.42f, oy + u * 0.47f)
        path.lineTo(ox + u * 0.42f, oy + u * 0.40f)
        path.lineTo(ox + u * 0.61f, oy + u * 0.40f)
        path.close()
        canvas.drawPath(path, sPaint)
    }
}
