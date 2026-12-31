package local.glasstv.v2

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.widget.ImageButton
import kotlin.math.roundToInt

/** The bottom marker identifies the open section even when the remote focuses another control. */
internal class SectionButton(context: Context, label: String, icon: Int, private val unit: Float) :
    ImageButton(context) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    init {
        id = View.generateViewId()
        background = null
        stateListAnimator = null
        defaultFocusHighlightEnabled = false
        contentDescription = label
        isFocusable = true
        isClickable = true
        scaleType = ScaleType.FIT_CENTER
        setImageResource(icon)
        setPadding(px(14), px(7), px(14), px(11))
    }

    private fun px(value: Int) = (unit * value).roundToInt()

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val inset = 2.5f * unit
        val radius = 15f * unit
        rect.set(inset, inset, width - inset, height - inset)
        pen.style = Paint.Style.FILL
        pen.color = when {
            isPressed -> 0xEA324F4A.toInt()
            isSelected -> 0xCF234039.toInt()
            else -> 0x780F1A20
        }
        canvas.drawRoundRect(rect, radius, radius, pen)
        super.onDraw(canvas)
        if (isSelected) {
            pen.color = 0xFFD2FFE9.toInt()
            val x = width * .5f
            val y = height - 7f * unit
            canvas.drawRoundRect(x - 6f * unit, y, x + 6f * unit, y + 2.5f * unit, unit * 1.25f, unit * 1.25f, pen)
        }
        if (isFocused) {
            pen.style = Paint.Style.STROKE
            pen.color = 0xB2182828.toInt()
            pen.strokeWidth = 4.4f * unit
            canvas.drawRoundRect(rect, radius, radius, pen)
            pen.color = Color.WHITE
            pen.strokeWidth = 2.3f * unit
            canvas.drawRoundRect(rect, radius, radius, pen)
        }
    }
}
