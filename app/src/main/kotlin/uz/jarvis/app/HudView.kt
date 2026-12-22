package uz.jarvis.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import uz.jarvis.core.Look
import uz.jarvis.core.Mood
import uz.jarvis.core.Pen

private class CanvasPen : Pen {
    lateinit var c: Canvas
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val box = RectF()

    private fun set(color: Int, stroke: Float): Paint {
        paint.color = color
        paint.style = if (stroke > 0) Paint.Style.STROKE else Paint.Style.FILL
        paint.strokeWidth = stroke
        return paint
    }

    override fun circle(x: Float, y: Float, r: Float, color: Int, stroke: Float) = c.drawCircle(x, y, r, set(color, stroke))

    override fun arc(x: Float, y: Float, r: Float, start: Float, sweep: Float, color: Int, stroke: Float) {
        box.set(x - r, y - r, x + r, y + r)
        c.drawArc(box, start, sweep, false, set(color, stroke))
    }

    override fun line(x1: Float, y1: Float, x2: Float, y2: Float, color: Int, stroke: Float) = c.drawLine(x1, y1, x2, y2, set(color, stroke))

    override fun shape(xy: FloatArray, closed: Boolean, color: Int, stroke: Float) {
        path.rewind()
        path.moveTo(xy[0], xy[1])
        for (i in 1 until xy.size / 2) path.lineTo(xy[2 * i], xy[2 * i + 1])
        if (closed) path.close()
        c.drawPath(path, set(color, stroke))
    }
}

/** Jonli markaz. Ko'rinmay qolsa yoki tizimda animatsiya o'chirilgan bo'lsa, chizishni to'xtatadi. */
class HudView(context: Context, private val look: Look) : View(context) {
    private val pen = CanvasPen()
    private val born = SystemClock.uptimeMillis()
    private var shown = 0f
    private var clock = 0f
    private var lastFrame = 0L

    @Volatile var level = 0f
    var mood = Mood.IDLE
        set(v) {
            if (field == v) return
            field = v
            if (v != Mood.LISTENING && v != Mood.SPEAKING) level = 0f
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrame == 0L) .016f else ((now - lastFrame) / 1000f).coerceAtMost(.1f)
        lastFrame = now
        clock += dt
        // Balandlik silliq o'zgaradi: tez ko'tarilib, sekin tushadi.
        shown += (level - shown) * (if (level > shown) .45f else .12f)
        pen.c = canvas
        look.drawCore(pen, width.toFloat(), height.toFloat(), clock + (born % 1000) / 1000f, mood, shown)
        if (!ValueAnimator.areAnimatorsEnabled() || !isShown) {
            lastFrame = 0
            return
        }
        // Kutish holatida 25 kadr yetadi, batareya tejaladi.
        if (mood == Mood.IDLE || mood == Mood.LOCKED) postInvalidateDelayed(40) else postInvalidateOnAnimation()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) invalidate()
    }
}

/** O'zgarmas fon naqshi. */
class BackView(context: Context, private val look: Look) : View(context) {
    private val pen = CanvasPen()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(look.bg)
        pen.c = canvas
        look.drawBack(pen, width.toFloat(), height.toFloat())
    }
}
