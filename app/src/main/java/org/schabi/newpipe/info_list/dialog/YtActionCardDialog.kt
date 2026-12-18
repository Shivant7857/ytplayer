package org.schabi.newpipe.info_list.dialog

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.util.ThemeHelper
import org.schabi.newpipe.util.image.CoilHelper

/**
 * Shared rounded bottom-sheet card dialog used for triple-dot menus across
 * Playlists, Downloads, and InfoItemDialog so every menu matches the redesigned UI.
 */
object YtActionCardDialog {

    data class ActionItem @JvmOverloads constructor(
        val label: String,
        @DrawableRes val iconRes: Int,
        val isDestructive: Boolean = false,
        val onClick: () -> Unit
    )

    @JvmStatic
    fun show(
        context: Context,
        title: String,
        subtitle: String?,
        thumbnailUrl: String?,
        thumbnails: List<Image>?,
        @DrawableRes fallbackThumbRes: Int,
        actions: List<ActionItem>
    ): BottomSheetDialog {
        val dialog = BottomSheetDialog(context)
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_yt_action_card, null)

        val thumbView = view.findViewById<ImageView>(R.id.yt_card_thumb)
        val titleView = view.findViewById<TextView>(R.id.yt_card_title)
        val subtitleView = view.findViewById<TextView>(R.id.yt_card_subtitle)
        val actionsContainer = view.findViewById<LinearLayout>(R.id.yt_card_actions_container)

        titleView.text = title
        if (!subtitle.isNullOrBlank()) {
            subtitleView.text = subtitle
            subtitleView.visibility = View.VISIBLE
        } else {
            subtitleView.visibility = View.GONE
        }

        if (!thumbnails.isNullOrEmpty()) {
            CoilHelper.loadThumbnail(thumbView, thumbnails)
        } else if (!thumbnailUrl.isNullOrBlank()) {
            CoilHelper.loadThumbnail(thumbView, thumbnailUrl)
        } else if (fallbackThumbRes != 0) {
            thumbView.setImageResource(fallbackThumbRes)
        }

        val primaryColor = ThemeHelper.resolveColorFromAttr(context, R.attr.yt_text_primary)
        val destructiveColor = Color.parseColor("#FF453A")
        val inflater = LayoutInflater.from(context)

        for (action in actions) {
            val row = inflater.inflate(R.layout.item_yt_action_card_row, actionsContainer, false)
            val icon = row.findViewById<ImageView>(R.id.yt_action_icon)
            val label = row.findViewById<TextView>(R.id.yt_action_label)
            val tint = if (action.isDestructive) destructiveColor else primaryColor

            icon.setImageResource(action.iconRes)
            icon.setColorFilter(tint)
            label.text = action.label
            label.setTextColor(tint)

            row.setOnClickListener {
                dialog.dismiss()
                action.onClick()
            }
            actionsContainer.addView(row)
        }

        dialog.setContentView(view)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.setOnShowListener {
            val bottomSheet = dialog.findViewById<View>(
                com.google.android.material.R.id.design_bottom_sheet
            ) as? ViewGroup
            if (bottomSheet != null) {
                bottomSheet.setBackgroundColor(Color.TRANSPARENT)
                BottomSheetBehavior.from(bottomSheet).apply {
                    state = BottomSheetBehavior.STATE_EXPANDED
                    skipCollapsed = true
                }
            }
        }
        dialog.show()
        return dialog
    }

    @JvmStatic
    @DrawableRes
    fun iconForStringRes(@StringRes resId: Int): Int {
        return when (resId) {
            R.string.start_here_on_background -> R.drawable.ic_headset
            R.string.start_here_on_popup -> R.drawable.ic_picture_in_picture
            R.string.enqueue -> R.drawable.ic_playlist_add
            R.string.enqueue_next_stream -> R.drawable.ic_playlist_play
            R.string.add_to_playlist -> R.drawable.ic_playlist_add
            R.string.download -> R.drawable.ic_file_download
            R.string.share -> R.drawable.ic_share
            R.string.open_in_browser -> R.drawable.ic_public
            R.string.show_channel_details -> R.drawable.ic_person
            R.string.mark_as_watched -> R.drawable.ic_check
            R.string.set_as_playlist_thumbnail -> R.drawable.ic_movie
            R.string.delete, R.string.delete_file -> R.drawable.ic_delete
            else -> R.drawable.ic_info_outline
        }
    }

    @JvmStatic
    fun isDestructiveStringRes(@StringRes resId: Int): Boolean {
        return resId == R.string.delete || resId == R.string.delete_file
    }
}
