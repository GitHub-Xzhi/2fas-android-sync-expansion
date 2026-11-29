package com.twofasapp.syncxhook.hook

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable

// 注入区块用到的线条图标。
// 宿主进程读不到模块资源里的 drawable，因此在代码里直接绘制。
internal object SyncxIcons {

    fun cloud(color: Int): Drawable = CloudDrawable(color)

    fun gear(color: Int): Drawable = GearDrawable(color)

    private class CloudDrawable(private val tint: Int) : Drawable() {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun draw(canvas: Canvas) {
            val rect = bounds
            val width = rect.width().toFloat()
            val height = rect.height().toFloat()
            paint.strokeWidth = width * 0.085f

            val path = Path().apply {
                moveTo(rect.left + width * 0.20f, rect.top + height * 0.70f)
                cubicTo(
                    rect.left + width * 0.02f, rect.top + height * 0.70f,
                    rect.left + width * 0.02f, rect.top + height * 0.42f,
                    rect.left + width * 0.22f, rect.top + height * 0.42f,
                )
                cubicTo(
                    rect.left + width * 0.24f, rect.top + height * 0.16f,
                    rect.left + width * 0.66f, rect.top + height * 0.14f,
                    rect.left + width * 0.70f, rect.top + height * 0.44f,
                )
                cubicTo(
                    rect.left + width * 0.92f, rect.top + height * 0.40f,
                    rect.left + width * 0.92f, rect.top + height * 0.70f,
                    rect.left + width * 0.74f, rect.top + height * 0.70f,
                )
                close()
            }
            canvas.drawPath(path, paint)

            // 云下向上的同步箭头
            val centerX = rect.centerX().toFloat()
            val arrowTop = rect.top + height * 0.74f
            val arrowBottom = rect.top + height * 0.98f
            canvas.drawLine(centerX, arrowBottom, centerX, arrowTop, paint)

            val head = width * 0.07f
            canvas.drawLine(centerX - head, arrowTop + head, centerX, arrowTop, paint)
            canvas.drawLine(centerX + head, arrowTop + head, centerX, arrowTop, paint)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class GearDrawable(private val tint: Int) : Drawable() {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }

        override fun draw(canvas: Canvas) {
            val rect = bounds
            val width = rect.width().toFloat()
            val height = rect.height().toFloat()
            val radius = minOf(width, height) / 2f * 0.62f
            paint.strokeWidth = width * 0.075f

            val centerX = rect.centerX().toFloat()
            val centerY = rect.centerY().toFloat()

            canvas.drawCircle(centerX, centerY, radius, paint)

            val toothLength = radius * 0.34f
            val toothWidth = radius * 0.26f
            val box = RectF(
                centerX - toothWidth / 2f,
                centerY - radius - toothLength,
                centerX + toothWidth / 2f,
                centerY - radius + toothLength * 0.1f,
            )

            for (index in 0 until 8) {
                val degrees = index * 45f
                canvas.save()
                canvas.rotate(degrees, centerX, centerY)
                canvas.drawRect(box, paint)
                canvas.restore()
            }
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
