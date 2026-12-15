package org.schabi.newpipe.settings

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceGroupAdapter
import androidx.preference.PreferenceScreen
import androidx.preference.PreferenceViewHolder
import androidx.preference.SwitchPreferenceCompat
import androidx.preference.TwoStatePreference
import org.schabi.newpipe.R

@SuppressLint("RestrictedApi")
class IosPreferenceGroupAdapter(
    preferenceScreen: PreferenceScreen
) : PreferenceGroupAdapter(applyIosLayouts(preferenceScreen)) {

    override fun onBindViewHolder(holder: PreferenceViewHolder, position: Int) {
        super.onBindViewHolder(holder, position)
        val item = getItem(position) ?: return
        if (item is PreferenceCategory) {
            return
        }

        val card = holder.itemView.findViewById<View>(R.id.ios_row_card) ?: return
        val iconTile = holder.itemView.findViewById<View>(R.id.ios_icon_tile)
        val iconView = holder.itemView.findViewById<ImageView>(android.R.id.icon)
        val chevron = holder.itemView.findViewById<View>(R.id.ios_chevron)
        val divider = holder.itemView.findViewById<View>(R.id.ios_row_divider)

        val prevIsRow = position > 0 && getItem(position - 1) !is PreferenceCategory
        val nextIsRow = position < itemCount - 1 && getItem(position + 1) !is PreferenceCategory

        val bgRes = when {
            !prevIsRow && !nextIsRow -> R.drawable.bg_ios_card_single
            !prevIsRow && nextIsRow -> R.drawable.bg_ios_card_top
            prevIsRow && nextIsRow -> R.drawable.bg_ios_card_middle
            else -> R.drawable.bg_ios_card_bottom
        }
        card.setBackgroundResource(bgRes)

        val lp = card.layoutParams as? ViewGroup.MarginLayoutParams
        if (lp != null) {
            val density = card.resources.displayMetrics.density
            val topMargin = if (!prevIsRow && position == 0) {
                (14 * density).toInt()
            } else if (!prevIsRow) {
                (12 * density).toInt()
            } else {
                0
            }
            val bottomMargin = if (position == itemCount - 1) (24 * density).toInt() else 0
            lp.topMargin = topMargin
            lp.bottomMargin = bottomMargin
            card.layoutParams = lp
        }

        val hasIcon = item.icon != null
        if (iconTile != null) {
            iconTile.visibility = if (hasIcon) View.VISIBLE else View.GONE
            if (hasIcon) {
                val tileBg = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 8f * card.resources.displayMetrics.density
                    setColor(resolveIconTileColor(item))
                }
                iconTile.background = tileBg
                iconView?.setColorFilter(Color.WHITE)
            }
        }

        if (chevron != null) {
            val showChevron = item !is TwoStatePreference && item.isSelectable
            chevron.visibility = if (showChevron) View.VISIBLE else View.GONE
        }

        if (divider != null) {
            divider.visibility = if (nextIsRow) View.VISIBLE else View.GONE
            val divLp = divider.layoutParams as? ViewGroup.MarginLayoutParams
            if (divLp != null) {
                val density = divider.resources.displayMetrics.density
                divLp.marginStart = ((if (hasIcon) 60 else 16) * density).toInt()
                divider.layoutParams = divLp
            }
        }
    }

    private fun resolveIconTileColor(pref: Preference): Int {
        val key = (pref.key ?: "").lowercase()
        val title = (pref.title?.toString() ?: "").lowercase()
        return when {
            key.contains("service") || title.contains("platform") -> Color.parseColor("#0A84FF")
            title.contains("video") || title.contains("player") -> Color.parseColor("#FF375F")
            title.contains("download") -> Color.parseColor("#30D158")
            title.contains("appearance") || title.contains("theme") -> Color.parseColor("#5E5CE6")
            title.contains("history") || title.contains("cache") -> Color.parseColor("#64D2FF")
            title.contains("content") -> Color.parseColor("#FF9F0A")
            title.contains("notification") -> Color.parseColor("#FF453A")
            title.contains("update") -> Color.parseColor("#8E8E93")
            title.contains("backup") || title.contains("restore") -> Color.parseColor("#32ADE6")
            title.contains("debug") -> Color.parseColor("#BF5AF2")
            title.contains("donate") -> Color.parseColor("#FF2D55")
            title.contains("about") -> Color.parseColor("#0A84FF")
            else -> Color.parseColor("#0A84FF")
        }
    }

    companion object {
        private fun applyIosLayouts(group: PreferenceGroup): PreferenceGroup {
            for (i in 0 until group.preferenceCount) {
                val pref = group.getPreference(i)
                if (pref is PreferenceCategory) {
                    pref.layoutResource = R.layout.ios_preference_category
                    applyIosLayouts(pref)
                } else {
                    pref.layoutResource = R.layout.ios_preference_row
                    if (pref is SwitchPreferenceCompat) {
                        pref.widgetLayoutResource = R.layout.ios_preference_switch_widget
                    }
                    if (pref is PreferenceGroup) {
                        applyIosLayouts(pref)
                    }
                }
            }
            return group
        }
    }
}
