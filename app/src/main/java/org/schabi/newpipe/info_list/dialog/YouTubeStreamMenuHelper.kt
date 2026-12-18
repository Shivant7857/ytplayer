package org.schabi.newpipe.info_list.dialog

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.schedulers.Schedulers
import java.lang.ref.WeakReference
import org.schabi.newpipe.R
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.subscription.SubscriptionManager
import org.schabi.newpipe.util.ExtractorHelper
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.SparseItemUtil

object YouTubeStreamMenuHelper {

    private var lastAnchorRef: WeakReference<View>? = null

    @JvmStatic
    fun setLastAnchorView(view: View?) {
        lastAnchorRef = if (view != null) WeakReference(view) else null
    }

    fun showMenu(
        fragment: Fragment,
        item: StreamInfoItem,
        isSubscriptionsPage: Boolean = false,
        onSubscriptionChanged: (() -> Unit)? = null,
        onHide: (() -> Unit)? = null,
        onDontRecommendChannel: (() -> Unit)? = null
    ) {
        val context = fragment.context ?: return
        val anchor = lastAnchorRef?.get()
        lastAnchorRef = null

        val view = LayoutInflater.from(context).inflate(R.layout.dialog_yt_stream_menu, null)
        val density = context.resources.displayMetrics.density
        val widthPx = (264 * density).toInt()

        val popup = PopupWindow(
            view,
            widthPx,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        )
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        popup.elevation = 16 * density
        popup.isOutsideTouchable = true

        // 1. Play in background
        view.findViewById<View>(R.id.menu_play_background).setOnClickListener {
            popup.dismiss()
            StreamDialogDefaultEntry.START_HERE_ON_BACKGROUND.action.onClick(fragment, item)
        }

        // 2. Play next in queue
        view.findViewById<View>(R.id.menu_play_next).setOnClickListener {
            popup.dismiss()
            StreamDialogDefaultEntry.ENQUEUE_NEXT.action.onClick(fragment, item)
        }

        // 3. Play last in queue
        view.findViewById<View>(R.id.menu_play_last).setOnClickListener {
            popup.dismiss()
            StreamDialogDefaultEntry.ENQUEUE.action.onClick(fragment, item)
        }

        // 4. Save to Watch Later
        view.findViewById<View>(R.id.menu_watch_later).setOnClickListener {
            popup.dismiss()
            StreamDialogDefaultEntry.ENQUEUE.action.onClick(fragment, item)
            Toast.makeText(context, "Added to Watch Later", Toast.LENGTH_SHORT).show()
        }

        // 5. Save to playlist
        view.findViewById<View>(R.id.menu_save_playlist).setOnClickListener {
            popup.dismiss()
            StreamDialogDefaultEntry.APPEND_PLAYLIST.action.onClick(fragment, item)
        }

        // 6. Download
        view.findViewById<View>(R.id.menu_download).setOnClickListener {
            popup.dismiss()
            StreamDialogDefaultEntry.DOWNLOAD.action.onClick(fragment, item)
        }

        // 7. Share
        view.findViewById<View>(R.id.menu_share).setOnClickListener {
            popup.dismiss()
            StreamDialogDefaultEntry.SHARE.action.onClick(fragment, item)
        }

        // 8. Subscribe / Unsubscribe toggle
        val subToggleView = view.findViewById<View>(R.id.menu_subscribe_toggle)
        val subToggleText = view.findViewById<TextView>(R.id.menu_subscribe_toggle_text)
        val uploaderUrl = item.uploaderUrl
        if (uploaderUrl.isNullOrEmpty()) {
            subToggleView.visibility = View.GONE
        } else {
            subToggleView.visibility = View.VISIBLE
            var isSubscribed = isSubscriptionsPage
            subToggleText.text = if (isSubscribed) "Unsubscribe" else "Subscribe"

            val subManager = SubscriptionManager(context.applicationContext)
            subManager.subscriptionTable()
                .getSubscription(item.serviceId, uploaderUrl)
                .map { true }
                .defaultIfEmpty(false)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ subscribed ->
                    isSubscribed = subscribed
                    subToggleText.text = if (isSubscribed) "Unsubscribe" else "Subscribe"
                }, { })

            subToggleView.setOnClickListener {
                popup.dismiss()
                if (isSubscribed) {
                    subManager.deleteSubscription(item.serviceId, uploaderUrl)
                        .subscribeOn(Schedulers.io())
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe({
                            Toast.makeText(
                                context,
                                "Unsubscribed from ${item.uploaderName ?: "channel"}",
                                Toast.LENGTH_SHORT
                            ).show()
                            onSubscriptionChanged?.invoke()
                        }, {
                            Toast.makeText(context, "Could not unsubscribe", Toast.LENGTH_SHORT).show()
                        })
                } else {
                    ExtractorHelper.getChannelInfo(item.serviceId, uploaderUrl, false)
                        .subscribeOn(Schedulers.io())
                        .doOnSuccess { info ->
                            subManager.insertSubscription(SubscriptionEntity.from(info))
                        }
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe({
                            Toast.makeText(
                                context,
                                "Subscribed to ${item.uploaderName ?: "channel"}",
                                Toast.LENGTH_SHORT
                            ).show()
                            onSubscriptionChanged?.invoke()
                        }, {
                            Toast.makeText(context, "Could not subscribe", Toast.LENGTH_SHORT).show()
                        })
                }
            }
        }

        // 9. Hide / Not interested
        val hideView = view.findViewById<View>(R.id.menu_hide)
        val hideText = view.findViewById<TextView>(R.id.menu_hide_text)
        if (onHide != null) {
            hideView.visibility = View.VISIBLE
            hideText.text = if (isSubscriptionsPage) "Hide" else "Not interested"
            hideView.setOnClickListener {
                popup.dismiss()
                onHide.invoke()
                Toast.makeText(
                    context,
                    if (isSubscriptionsPage) "Video hidden" else "Video removed from feed",
                    Toast.LENGTH_SHORT
                ).show()
            }
        } else {
            hideView.visibility = View.GONE
        }

        // 10. Don't recommend channel (Home page)
        val dontRecView = view.findViewById<View>(R.id.menu_dont_recommend)
        if (!isSubscriptionsPage && onDontRecommendChannel != null && !item.uploaderName.isNullOrEmpty()) {
            dontRecView.visibility = View.VISIBLE
            dontRecView.setOnClickListener {
                popup.dismiss()
                onDontRecommendChannel.invoke()
                Toast.makeText(
                    context,
                    "Won't recommend ${item.uploaderName}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        } else {
            dontRecView.visibility = View.GONE
        }

        if (anchor != null && anchor.isAttachedToWindow) {
            view.measure(
                View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            val popupHeight = view.measuredHeight
            val loc = IntArray(2)
            anchor.getLocationInWindow(loc)
            val screenHeight = context.resources.displayMetrics.heightPixels
            val yOffset = if (loc[1] + anchor.height + popupHeight > screenHeight - (64 * density)) {
                -(popupHeight + anchor.height)
            } else {
                0
            }
            popup.showAsDropDown(anchor, -(widthPx - anchor.width), yOffset, Gravity.START)
        } else {
            val rootView = fragment.view ?: return
            popup.showAtLocation(rootView, Gravity.CENTER, 0, 0)
        }
    }

    @JvmStatic
    fun playInBackground(context: Context?, item: StreamInfoItem?) {
        val ctx = context?.applicationContext ?: return
        if (item == null || item.streamType == StreamType.NONE) return
        SparseItemUtil.fetchItemInfoIfSparse(ctx, item) { singlePlayQueue ->
            NavigationHelper.playOnBackgroundPlayer(ctx, singlePlayQueue, true)
        }
    }

    @JvmStatic
    fun bindBgMusicButton(button: View?, item: StreamInfoItem?) {
        if (button == null) return
        if (item == null || item.streamType == StreamType.NONE) {
            button.visibility = View.GONE
            button.setOnClickListener(null)
            return
        }
        button.visibility = View.VISIBLE
        button.setOnClickListener { v ->
            playInBackground(v.context, item)
        }
    }
}
