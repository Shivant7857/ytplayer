package org.schabi.newpipe.util

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import androidx.recyclerview.widget.RecyclerView

/**
 * Draws a subtle highlight overlay and circular check badge over selected RecyclerView items
 * so Playlists and Downloads share uniform multi-select feedback without duplicating XML layouts.
 */
class MultiSelectHighlightDecoration(
    private val isSelectedAt: (RecyclerView.ViewHolder) -> Boolean
) : RecyclerView.ItemDecoration() {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(38, 255, 59, 48)
        style = Paint.Style.FILL
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF3B30")
        style = Paint.Style.FILL
    }
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val checkPath = Path()

    override fun onDrawOver(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        val density = parent.resources.displayMetrics.density
        val radius = 10f * density
        checkPaint.strokeWidth = 2.0f * density

        for (i in 0 until parent.childCount) {
            val child = parent.getChildAt(i)
            val vh = parent.getChildViewHolder(child) ?: continue
            if (!isSelectedAt(vh)) continue

            c.drawRect(
                child.left.toFloat(),
                child.top.toFloat(),
                child.right.toFloat(),
                child.bottom.toFloat(),
                bgPaint
            )

            val cx = child.left + 16f * density
            val cy = child.top + 16f * density
            c.drawCircle(cx, cy, radius, badgePaint)

            checkPath.reset()
            checkPath.moveTo(cx - 4.2f * density, cy + 0.3f * density)
            checkPath.lineTo(cx - 1.2f * density, cy + 3.4f * density)
            checkPath.lineTo(cx + 4.4f * density, cy - 3.0f * density)
            c.drawPath(checkPath, checkPaint)
        }
    }
}
