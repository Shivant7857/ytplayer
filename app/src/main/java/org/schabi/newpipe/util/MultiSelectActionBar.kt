package org.schabi.newpipe.util

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import org.schabi.newpipe.R

/**
 * Shared floating horizontal multi-select action bar for Playlist and Downloads tabs.
 */
class MultiSelectActionBar(private val root: View) {

    data class DrawerAction @JvmOverloads constructor(
        val label: String,
        @DrawableRes val iconRes: Int,
        val isDestructive: Boolean = false,
        val onClick: () -> Unit
    )

    private val countText: TextView = root.findViewById(R.id.multi_select_count_text)
    private val closeBtn: View = root.findViewById(R.id.multi_select_close_btn)
    private val selectAllBtn: TextView = root.findViewById(R.id.multi_select_all_btn)
    private val actionsRow: LinearLayout = root.findViewById(R.id.multi_select_actions_row)

    fun bind(
        visible: Boolean,
        selectedCount: Int,
        allSelected: Boolean,
        onClose: () -> Unit,
        onToggleSelectAll: () -> Unit,
        actions: List<DrawerAction>
    ) {
        if (!visible || selectedCount <= 0) {
            root.visibility = View.GONE
            return
        }
        root.visibility = View.VISIBLE
        countText.text = "$selectedCount selected"
        selectAllBtn.text = if (allSelected) "Clear" else "Select All"
        closeBtn.setOnClickListener { onClose() }
        selectAllBtn.setOnClickListener { onToggleSelectAll() }

        val context = root.context
        val primaryColor = ThemeHelper.resolveColorFromAttr(context, R.attr.yt_text_primary)
        val destructiveColor = Color.parseColor("#FF453A")
        val dp = context.resources.displayMetrics.density

        actionsRow.removeAllViews()
        for (action in actions) {
            val tint = if (action.isDestructive) destructiveColor else primaryColor
            val itemLayout = buildActionPill(context, dp, action, tint)
            actionsRow.addView(itemLayout)
        }
    }

    private fun buildActionPill(
        context: Context,
        dp: Float,
        action: DrawerAction,
        tintColor: Int
    ): View {
        val outValue = TypedValue()
        context.theme.resolveAttribute(
            android.R.attr.selectableItemBackgroundBorderless,
            outValue,
            true
        )

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setBackgroundResource(outValue.resourceId)
            setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = (4 * dp).toInt()
            }
            minimumWidth = (68 * dp).toInt()
            setOnClickListener { action.onClick() }
        }

        val icon = ImageView(context).apply {
            setImageResource(action.iconRes)
            setColorFilter(tintColor)
            layoutParams = LinearLayout.LayoutParams((22 * dp).toInt(), (22 * dp).toInt())
        }

        val label = TextView(context).apply {
            text = action.label
            setTextColor(tintColor)
            textSize = 11f
            gravity = Gravity.CENTER
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (4 * dp).toInt()
            }
        }

        container.addView(icon)
        container.addView(label)
        return container
    }
}
