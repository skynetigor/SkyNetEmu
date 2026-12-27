package com.winlator.cmod.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import androidx.core.view.ViewCompat
import com.google.android.material.bottomnavigation.BottomNavigationView

class WinZBottomNavigationView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = com.google.android.material.R.attr.bottomNavigationStyle
) : BottomNavigationView(context, attrs, defStyleAttr) {
    private val counts = HashMap<Int, Int>()
    private val density = resources.displayMetrics.density
    private val bubble = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E5484D") }
    private val digits = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD; textSize = 11f * density
    }

    init {
        ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
            view.setPadding(0, 0, 0, 0)
            insets
        }
        setPadding(0, 0, 0, 0)
        setWillNotDraw(false)
    }

    /** A small count over an item's icon (nothing for 0). Drawn here because Material's own badge needs a Material Components theme, which the app does not use. */
    fun setCount(itemId: Int, count: Int) {
        val old = counts[itemId] ?: 0
        if (count > 0) counts[itemId] = count else counts.remove(itemId)
        if (old != count) invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        for ((id, count) in counts) {
            val item = findViewById<View>(id) ?: continue
            val parent = item.parent as? View
            val left = item.left + (if (parent != null && parent !== this) parent.left else 0)
            val top = item.top + (if (parent != null && parent !== this) parent.top else 0)
            val cx = left + item.width / 2f + 11f * density
            val cy = top + 11f * density
            val text = if (count > 9) "9+" else count.toString()
            val radius = 8.5f * density
            canvas.drawCircle(cx, cy, radius, bubble)
            canvas.drawText(text, cx, cy - (digits.descent() + digits.ascent()) / 2f, digits)
        }
    }
}
