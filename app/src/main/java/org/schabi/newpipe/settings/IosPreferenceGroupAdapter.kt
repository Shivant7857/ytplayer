package org.schabi.newpipe.settings

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceGroupAdapter
import androidx.preference.PreferenceScreen
import androidx.preference.PreferenceViewHolder
import androidx.preference.TwoStatePreference
import org.schabi.newpipe.R
import org.schabi.newpipe.settings.custom.NotificationActionsPreference
import org.schabi.newpipe.util.ThemeHelper

@SuppressLint("RestrictedApi")
class IosPreferenceGroupAdapter(
    preferenceScreen: PreferenceScreen
) : PreferenceGroupAdapter(applyIosLayouts(preferenceScreen)) {

    override fun onBindViewHolder(holder: PreferenceViewHolder, position: Int) {
        super.onBindViewHolder(holder, position)
        val item = getItem(position) ?: return
        val ctx = holder.itemView.context
        val isLight = ThemeHelper.getSettingsThemeStyle(ctx) == R.style.LightSettingsTheme
        val isBlack = ThemeHelper.getSettingsThemeStyle(ctx) == R.style.BlackSettingsTheme

        if (item is PreferenceCategory) {
            val catTitle = holder.itemView.findViewById<TextView>(android.R.id.title)
            catTitle?.setTextColor(if (isLight) 0xFF6E6E73.toInt() else 0xFF8E8E93.toInt())
            return
        }
        if (item is NotificationActionsPreference) {
            return
        }

        val iconTile = holder.itemView.findViewById<View>(R.id.ios_icon_tile) ?: return
        val card = holder.itemView
        val iconView = holder.itemView.findViewById<ImageView>(android.R.id.icon)
        val titleView = holder.itemView.findViewById<TextView>(android.R.id.title)
        val summaryView = holder.itemView.findViewById<TextView>(android.R.id.summary)
        val chevron = holder.itemView.findViewById<ImageView>(R.id.ios_chevron)
        val divider = holder.itemView.findViewById<View>(R.id.ios_row_divider)

        val prevIsRow = position > 0 && getItem(position - 1).let {
            it != null && it !is PreferenceCategory && it !is NotificationActionsPreference
        }
        val nextIsRow = position < itemCount - 1 && getItem(position + 1).let {
            it != null && it !is PreferenceCategory && it !is NotificationActionsPreference
        }

        val density = card.resources.displayMetrics.density
        val r = 16f * density
        val topLeft = if (!prevIsRow) r else 0f
        val topRight = if (!prevIsRow) r else 0f
        val botLeft = if (!nextIsRow) r else 0f
        val botRight = if (!nextIsRow) r else 0f

        val cardFill = when {
            isLight -> 0xFFFFFFFF.toInt()
            isBlack -> 0xFF161618.toInt()
            else -> 0xFF1C1C1E.toInt()
        }
        val rippleColor = if (isLight) 0x16000000 else 0x26FFFFFF
        val cardShape = GradientDrawable().apply {
            setShape(GradientDrawable.RECTANGLE)
            setColor(cardFill)
            cornerRadii = floatArrayOf(
                topLeft,
                topLeft,
                topRight,
                topRight,
                botRight,
                botRight,
                botLeft,
                botLeft
            )
            if (isLight) {
                setStroke((0.75f * density).toInt(), 0x10000000)
            }
        }
        card.background = RippleDrawable(ColorStateList.valueOf(rippleColor), cardShape, cardShape)

        val lp = card.layoutParams as? ViewGroup.MarginLayoutParams
        if (lp != null) {
            val topMargin = if (!prevIsRow && position == 0) {
                (8 * density).toInt()
            } else if (!prevIsRow) {
                (10 * density).toInt()
            } else {
                0
            }
            val bottomMargin = if (position == itemCount - 1) (24 * density).toInt() else 0
            lp.topMargin = topMargin
            lp.bottomMargin = bottomMargin
            card.layoutParams = lp
        }

        titleView?.setTextColor(if (isLight) 0xFF0F0F0F.toInt() else Color.WHITE)
        summaryView?.setTextColor(if (isLight) 0xFF6E6E73.toInt() else 0xFF8E8E93.toInt())

        val (fallbackIconRes, tileColor) = resolveIconAndColor(ctx, item)
        if (iconTile != null) {
            iconTile.visibility = View.VISIBLE
            val tileBg = GradientDrawable().apply {
                setShape(GradientDrawable.RECTANGLE)
                cornerRadius = 9f * density
                setColor(tileColor)
            }
            iconTile.background = tileBg
            if (iconView != null) {
                if (item.icon == null) {
                    iconView.setImageDrawable(ContextCompat.getDrawable(ctx, fallbackIconRes))
                }
                iconView.visibility = View.VISIBLE
                ImageViewCompat.setImageTintList(iconView, ColorStateList.valueOf(Color.WHITE))
            }
        }

        if (chevron != null) {
            val showChevron = item !is TwoStatePreference && item.isSelectable
            chevron.visibility = if (showChevron) View.VISIBLE else View.GONE
            ImageViewCompat.setImageTintList(
                chevron,
                ColorStateList.valueOf(if (isLight) 0xFFAEAEB2.toInt() else 0xFF8E8E93.toInt())
            )
        }

        if (divider != null) {
            divider.visibility = if (nextIsRow) View.VISIBLE else View.GONE
            divider.setBackgroundColor(if (isLight) 0xFFE5E5EA.toInt() else 0x26FFFFFF)
            val divLp = divider.layoutParams as? ViewGroup.MarginLayoutParams
            if (divLp != null) {
                divLp.marginStart = (62 * density).toInt()
                divider.layoutParams = divLp
            }
        }
    }

    private fun resolveIconAndColor(ctx: Context, pref: Preference): Pair<Int, Int> {
        val key = (pref.key ?: "").lowercase()
        val title = (pref.title?.toString() ?: "").lowercase()
        val k = "$key $title"

        @DrawableRes val iconRes = when {
            k.contains("service") || k.contains("platform") -> R.drawable.ic_language
            k.contains("theme") && k.contains("night") -> R.drawable.ic_sleep_timer
            k.contains("theme") || k.contains("appearance") || k.contains("color") -> R.drawable.ic_palette
            k.contains("tablet") || k.contains("portrait") -> R.drawable.ic_crop_portrait
            k.contains("list_view") || k.contains("list view") -> R.drawable.ic_list
            k.contains("caption") || k.contains("subtitle") -> R.drawable.ic_subtitles
            k.contains("tab") || k.contains("home") || k.contains("main_page") -> R.drawable.ic_home
            k.contains("popup") && !k.contains("resolution") -> R.drawable.ic_picture_in_picture
            k.contains("resolution") || k.contains("4k") || k.contains("screen") -> R.drawable.ic_tv
            k.contains("data") || k.contains("network") || k.contains("meter") -> R.drawable.ic_trending_up
            k.contains("audio") || k.contains("headset") || k.contains("music") -> R.drawable.ic_headset
            k.contains("external") || k.contains("kodi") || k.contains("exoplayer") -> R.drawable.ic_smart_display
            k.contains("seek") || k.contains("fast") || k.contains("buffer") -> R.drawable.ic_play_seek_triangle
            k.contains("autoplay") || k.contains("auto_queue") || k.contains("queue") -> R.drawable.ic_playlist_play
            k.contains("gesture") || k.contains("brightness") -> R.drawable.ic_brightness_high
            k.contains("volume") || k.contains("sound") || k.contains("mute") -> R.drawable.ic_volume_up
            k.contains("download") || k.contains("storage") || k.contains("saf") || k.contains("folder") -> R.drawable.ic_file_download
            k.contains("thread") || k.contains("count") -> R.drawable.ic_timer
            k.contains("language") || k.contains("locale") -> R.drawable.ic_language
            k.contains("country") || k.contains("region") || k.contains("peertube") -> R.drawable.ic_public
            k.contains("comment") -> R.drawable.ic_comment
            k.contains("description") || k.contains("meta") || k.contains("thumbnail") -> R.drawable.ic_checklist
            k.contains("subscription") || k.contains("feed") || k.contains("channel") -> R.drawable.ic_subscriptions
            k.contains("search") || k.contains("suggestion") -> R.drawable.ic_search
            k.contains("history") || k.contains("playback_state") || k.contains("cache") -> R.drawable.ic_history
            k.contains("delete") || k.contains("clear") || k.contains("reset") -> R.drawable.ic_delete
            k.contains("notification") || k.contains("stream") -> R.drawable.ic_notifications
            k.contains("export") || k.contains("import") || k.contains("backup") || k.contains("restore") -> R.drawable.ic_settings_backup_restore
            k.contains("update") -> R.drawable.ic_refresh
            k.contains("debug") || k.contains("crash") || k.contains("leak") || k.contains("error") -> R.drawable.ic_bug_report
            k.contains("restrict") || k.contains("age") || k.contains("lock") -> R.drawable.ic_lock_screen
            k.contains("donate") -> R.drawable.ic_favorite
            k.contains("about") -> R.drawable.ic_info_outline
            k.contains("hold") || k.contains("tip") || k.contains("highlight") -> R.drawable.ic_stars
            else -> R.drawable.ic_settings_gear
        }

        val tileColor = when {
            k.contains("appearance") || k.contains("theme") || k.contains("palette") || k.contains("list_view") -> Color.parseColor("#FF375F")

            k.contains("night") || k.contains("sleep") || k.contains("lock") || k.contains("restrict") -> Color.parseColor("#5E5CE6")

            k.contains("video") || k.contains("player") || k.contains("exoplayer") || k.contains("resolution") -> Color.parseColor("#0A84FF")

            k.contains("audio") || k.contains("headset") || k.contains("volume") -> Color.parseColor("#FF2D55")

            k.contains("download") || k.contains("storage") || k.contains("saf") -> Color.parseColor("#30D158")

            k.contains("content") || k.contains("language") || k.contains("country") || k.contains("peertube") -> Color.parseColor("#FF9F0A")

            k.contains("history") || k.contains("cache") || k.contains("search") -> Color.parseColor("#AF52DE")

            k.contains("delete") || k.contains("clear") || k.contains("reset") -> Color.parseColor("#FF453A")

            k.contains("notification") -> Color.parseColor("#FF453A")

            k.contains("backup") || k.contains("restore") || k.contains("export") || k.contains("import") -> Color.parseColor("#32ADE6")

            k.contains("debug") || k.contains("crash") || k.contains("leak") -> Color.parseColor("#FF9500")

            k.contains("update") -> Color.parseColor("#0A84FF")

            k.contains("caption") || k.contains("subtitle") -> Color.parseColor("#5AC8FA")

            k.contains("donate") -> Color.parseColor("#FF2D55")

            k.contains("service") || k.contains("platform") || k.contains("about") -> Color.parseColor("#0A84FF")

            else -> {
                val palette = intArrayOf(
                    0xFF0A84FF.toInt(),
                    0xFFFF375F.toInt(),
                    0xFF30D158.toInt(),
                    0xFFFF9F0A.toInt(),
                    0xFF5E5CE6.toInt(),
                    0xFFAF52DE.toInt(),
                    0xFF32ADE6.toInt()
                )
                palette[(k.hashCode() and 0x7FFFFFFF) % palette.size]
            }
        }
        return iconRes to tileColor
    }

    companion object {
        private fun applyIosLayouts(group: PreferenceGroup): PreferenceGroup {
            for (i in 0 until group.preferenceCount) {
                val pref = group.getPreference(i)
                pref.isIconSpaceReserved = false
                if (pref is PreferenceCategory) {
                    pref.layoutResource = R.layout.ios_preference_category
                    applyIosLayouts(pref)
                } else if (pref !is NotificationActionsPreference) {
                    pref.layoutResource = R.layout.ios_preference_row
                    if (pref is TwoStatePreference) {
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
