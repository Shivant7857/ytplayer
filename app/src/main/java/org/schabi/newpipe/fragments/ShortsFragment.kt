package org.schabi.newpipe.fragments

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.ui.PlayerView
import com.google.android.exoplayer2.upstream.DefaultBandwidthMeter
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.R
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.VideoStream
import org.schabi.newpipe.fragments.detail.VideoDetailSheetFragment
import org.schabi.newpipe.local.dialog.PlaylistDialog
import org.schabi.newpipe.local.subscription.SubscriptionManager
import org.schabi.newpipe.player.helper.PlayerDataSource
import org.schabi.newpipe.player.playqueue.SinglePlayQueue
import org.schabi.newpipe.player.resolver.VideoPlaybackResolver
import org.schabi.newpipe.util.ListHelper
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.YouTubeShortsEngine
import org.schabi.newpipe.util.YouTubeShortsEngine.FeedMode
import org.schabi.newpipe.util.external_communication.ShareUtils
import org.schabi.newpipe.util.image.CoilHelper
import java.util.Locale

/**
 * Full-screen vertical YouTube Shorts player fragment with smooth swipe transitions,
 * background StreamInfo preloading, real-time ExoPlayer playback, and native channel/comment/save actions.
 */
class ShortsFragment : Fragment() {

    private val disposables = CompositeDisposable()
    private val loadDisposable = CompositeDisposable()
    private val progressHandler = Handler(Looper.getMainLooper())

    private lateinit var viewPager: ViewPager2
    private lateinit var loadingView: ProgressBar
    private lateinit var emptyState: View
    private lateinit var emptyText: TextView
    private lateinit var retryBtn: View
    private lateinit var muteBtn: ImageButton
    private lateinit var searchBtn: ImageButton
    private lateinit var moreBtn: ImageButton
    private lateinit var chipAll: TextView
    private lateinit var chipSubs: TextView
    private lateinit var chipLive: TextView

    private val items = ArrayList<StreamInfoItem>()
    private lateinit var adapter: ShortsPagerAdapter

    private var exoPlayer: ExoPlayer? = null
    private var videoResolver: VideoPlaybackResolver? = null
    private var currentMode: FeedMode = FeedMode.ALL
    private var currentPosition: Int = 0
    private var isMuted: Boolean = false
    private var isLoadingMore: Boolean = false
    private val serviceId: Int = 0

    private val progressRunnable = object : Runnable {
        override fun run() {
            val player = exoPlayer
            val holder = findHolder(currentPosition)
            if (player != null && holder != null) {
                val dur = player.duration
                val pos = player.currentPosition
                if (dur > 0 && !holder.isSeeking) {
                    val progress = ((pos.toDouble() / dur.toDouble()) * 1000.0)
                        .toInt().coerceIn(0, 1000)
                    holder.progressBar.progress = progress
                }
            }
            if (isResumed && !isHidden) {
                progressHandler.postDelayed(this, 100L)
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_shorts, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        viewPager = view.findViewById(R.id.shorts_view_pager)
        loadingView = view.findViewById(R.id.shorts_loading)
        emptyState = view.findViewById(R.id.shorts_empty_state)
        emptyText = view.findViewById(R.id.shorts_empty_text)
        retryBtn = view.findViewById(R.id.shorts_retry_btn)
        muteBtn = view.findViewById(R.id.shorts_mute_btn)
        searchBtn = view.findViewById(R.id.shorts_search_btn)
        moreBtn = view.findViewById(R.id.shorts_more_btn)
        chipAll = view.findViewById(R.id.shorts_chip_all)
        chipSubs = view.findViewById(R.id.shorts_chip_subscriptions)
        chipLive = view.findViewById(R.id.shorts_chip_live)

        initPlayer()

        adapter = ShortsPagerAdapter()
        viewPager.adapter = adapter
        viewPager.offscreenPageLimit = 1
        viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                super.onPageSelected(position)
                onShortSelected(position)
            }
        })

        muteBtn.setOnClickListener {
            isMuted = !isMuted
            exoPlayer?.volume = if (isMuted) 0f else 1f
            muteBtn.setImageResource(
                if (isMuted) R.drawable.ic_volume_off else R.drawable.ic_volume_up
            )
        }
        searchBtn.setOnClickListener {
            NavigationHelper.openSearch(requireContext(), serviceId, "#shorts")
        }
        moreBtn.setOnClickListener { anchor ->
            showMoreMenu(anchor)
        }
        retryBtn.setOnClickListener { loadShorts(forceReload = true) }

        chipAll.setOnClickListener { switchFeedMode(FeedMode.ALL) }
        chipSubs.setOnClickListener { switchFeedMode(FeedMode.SUBSCRIPTIONS) }
        chipLive.setOnClickListener { switchFeedMode(FeedMode.LIVE) }

        updateChipStyles()
        loadShorts(forceReload = false)
    }

    private fun initPlayer() {
        val ctx = requireContext().applicationContext
        val dataSource = PlayerDataSource(ctx, DefaultBandwidthMeter.Builder(ctx).build())
        videoResolver = VideoPlaybackResolver(
            ctx,
            dataSource,
            object : VideoPlaybackResolver.QualityResolver {
                override fun getDefaultResolutionIndex(sortedVideos: List<VideoStream>): Int {
                    return ListHelper.getDefaultResolutionIndex(ctx, sortedVideos)
                }

                override fun getOverrideResolutionIndex(
                    sortedVideos: List<VideoStream>,
                    playbackQuality: String?
                ): Int = -1
            }
        )

        exoPlayer = ExoPlayer.Builder(ctx).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            volume = if (isMuted) 0f else 1f
            addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    val pos = this@ShortsFragment.currentPosition
                    findHolder(pos)?.thumbnailView?.animate()
                        ?.alpha(0f)
                        ?.setDuration(140L)
                        ?.withEndAction {
                            findHolder(pos)?.thumbnailView?.visibility = View.GONE
                        }
                        ?.start()
                }

                override fun onPositionDiscontinuity(
                    oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo,
                    reason: Int
                ) {
                    if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                        val currentItem = items.getOrNull(this@ShortsFragment.currentPosition)
                            ?: return
                        YouTubeShortsEngine.recordEngagement(
                            ctx,
                            currentItem,
                            watchRatio = 1f,
                            loopCompleted = true
                        )
                    }
                }
            })
        }
    }

    private fun switchFeedMode(mode: FeedMode) {
        if (currentMode == mode) return
        currentMode = mode
        updateChipStyles()
        loadShorts(forceReload = false)
    }

    private fun updateChipStyles() {
        applyChipStyle(chipAll, currentMode == FeedMode.ALL)
        applyChipStyle(chipSubs, currentMode == FeedMode.SUBSCRIPTIONS)
        applyChipStyle(chipLive, currentMode == FeedMode.LIVE)
    }

    private fun applyChipStyle(chip: TextView, selected: Boolean) {
        chip.setBackgroundResource(
            if (selected) R.drawable.bg_shorts_white_pill else R.drawable.bg_shorts_glass_pill
        )
        chip.setTextColor(if (selected) 0xFF0F0F0F.toInt() else Color.WHITE)
    }

    private fun loadShorts(forceReload: Boolean) {
        val cached = if (!forceReload) YouTubeShortsEngine.getCachedFeed(currentMode) else emptyList()
        if (cached.isNotEmpty()) {
            applyFeed(cached)
            return
        }

        loadingView.visibility = View.VISIBLE
        emptyState.visibility = View.GONE
        loadDisposable.clear()
        loadDisposable.add(
            YouTubeShortsEngine.buildShortsFeed(requireContext(), serviceId, currentMode, forceReload)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ fetched ->
                    loadingView.visibility = View.GONE
                    applyFeed(fetched)
                }, {
                    loadingView.visibility = View.GONE
                    if (items.isEmpty()) {
                        emptyState.visibility = View.VISIBLE
                    }
                })
        )
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun applyFeed(newItems: List<StreamInfoItem>) {
        items.clear()
        items.addAll(newItems)
        adapter.notifyDataSetChanged()
        if (items.isEmpty()) {
            emptyState.visibility = View.VISIBLE
            emptyText.text = if (currentMode == FeedMode.SUBSCRIPTIONS) {
                getString(R.string.no_videos)
            } else {
                getString(R.string.no_videos)
            }
            exoPlayer?.stop()
        } else {
            emptyState.visibility = View.GONE
            viewPager.setCurrentItem(0, false)
            viewPager.post { onShortSelected(0) }
        }
    }

    private fun onShortSelected(position: Int) {
        if (position < 0 || position >= items.size) return

        // Record engagement for previous short before switching
        val prevPos = currentPosition
        if (prevPos != position && prevPos in items.indices) {
            val prevPlayer = exoPlayer
            val ratio = if (prevPlayer != null && prevPlayer.duration > 0) {
                (prevPlayer.currentPosition.toFloat() / prevPlayer.duration.toFloat())
                    .coerceIn(0f, 1f)
            } else 0.5f
            YouTubeShortsEngine.recordEngagement(
                requireContext(),
                items[prevPos],
                watchRatio = ratio,
                loopCompleted = false
            )
            findHolder(prevPos)?.let { prevHolder ->
                prevHolder.playerView.player = null
                prevHolder.thumbnailView.alpha = 1f
                prevHolder.thumbnailView.visibility = View.VISIBLE
                prevHolder.playPauseIndicator.visibility = View.GONE
            }
        }

        currentPosition = position
        val currentItem = items[position]
        val holder = findHolder(position)
        val player = exoPlayer ?: return

        if (holder != null) {
            holder.playerView.player = player
            holder.thumbnailView.alpha = 1f
            holder.thumbnailView.visibility = View.VISIBLE
            holder.playPauseIndicator.visibility = View.GONE
        }

        player.playWhenReady = false
        player.stop()

        // Preload StreamInfo for next 1-2 Shorts in background
        preloadAround(position)

        // Load more Shorts smoothly when approaching the end
        if (!isLoadingMore && position >= items.size - 4) {
            loadMoreShorts(currentItem.url)
        }

        loadDisposable.add(
            YouTubeShortsEngine.preloadStreamInfo(serviceId, currentItem.url)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ streamInfo ->
                    if (!isAdded || currentPosition != position) return@subscribe
                    findHolder(position)?.bindResolvedInfo(streamInfo)
                    val mediaSource = videoResolver?.resolve(streamInfo)
                    if (mediaSource != null) {
                        player.setMediaSource(mediaSource)
                        player.prepare()
                        player.playWhenReady = isResumed && !isHidden
                    }
                }, {
                    if (isAdded && currentPosition == position) {
                        Toast.makeText(
                            requireContext(),
                            R.string.content_not_available,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                })
        )
    }

    private fun preloadAround(position: Int) {
        for (offset in 1..2) {
            val idx = position + offset
            if (idx < items.size) {
                val url = items[idx].url
                if (!url.isNullOrBlank()) {
                    disposables.add(
                        YouTubeShortsEngine.preloadStreamInfo(serviceId, url)
                            .subscribe({}, {})
                    )
                }
            }
        }
    }

    private fun loadMoreShorts(seedUrl: String?) {
        isLoadingMore = true
        disposables.add(
            YouTubeShortsEngine.loadMoreFromShort(requireContext(), serviceId, currentMode, seedUrl)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ extra ->
                    isLoadingMore = false
                    if (extra.isNotEmpty()) {
                        val start = items.size
                        items.addAll(extra)
                        adapter.notifyItemRangeInserted(start, extra.size)
                    }
                }, {
                    isLoadingMore = false
                })
        )
    }

    private fun showMoreMenu(anchor: View) {
        val menu = PopupMenu(requireContext(), anchor)
        menu.menu.add(0, 1, 0, "Open in full player")
        menu.menu.add(0, 2, 1, "Refresh Shorts")
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> {
                    val shortItem = items.getOrNull(currentPosition)
                    if (shortItem != null) {
                        exoPlayer?.playWhenReady = false
                        NavigationHelper.openVideoDetailFragment(
                            requireContext(),
                            parentFragmentManager,
                            shortItem.serviceId,
                            shortItem.url,
                            shortItem.name ?: "",
                            SinglePlayQueue(shortItem),
                            false
                        )
                    }
                    true
                }

                2 -> {
                    loadShorts(forceReload = true)
                    true
                }

                else -> false
            }
        }
        menu.show()
    }

    private fun findHolder(position: Int): ShortPageViewHolder? {
        val recycler = viewPager.getChildAt(0) as? RecyclerView ?: return null
        return recycler.findViewHolderForAdapterPosition(position) as? ShortPageViewHolder
    }

    override fun onResume() {
        super.onResume()
        if (!isHidden) {
            if (exoPlayer != null && items.isNotEmpty()) {
                val holder = findHolder(currentPosition)
                if (holder != null && holder.playerView.player == null) {
                    holder.playerView.player = exoPlayer
                }
                exoPlayer?.playWhenReady = true
            }
            progressHandler.removeCallbacks(progressRunnable)
            progressHandler.post(progressRunnable)
        }
    }

    override fun onPause() {
        super.onPause()
        progressHandler.removeCallbacks(progressRunnable)
        exoPlayer?.playWhenReady = false
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (hidden) {
            progressHandler.removeCallbacks(progressRunnable)
            exoPlayer?.playWhenReady = false
        } else if (isResumed) {
            exoPlayer?.playWhenReady = true
            progressHandler.removeCallbacks(progressRunnable)
            progressHandler.post(progressRunnable)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        progressHandler.removeCallbacks(progressRunnable)
        loadDisposable.clear()
        disposables.clear()
        exoPlayer?.release()
        exoPlayer = null
    }

    private inner class ShortsPagerAdapter : RecyclerView.Adapter<ShortPageViewHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ShortPageViewHolder {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_short_page, parent, false)
            return ShortPageViewHolder(v)
        }

        override fun onBindViewHolder(holder: ShortPageViewHolder, position: Int) {
            holder.bind(items[position])
        }

        override fun getItemCount(): Int = items.size
    }

    private inner class ShortPageViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val playerView: PlayerView = itemView.findViewById(R.id.short_player_view)
        val thumbnailView: ImageView = itemView.findViewById(R.id.short_thumbnail_view)
        val playPauseIndicator: ImageView = itemView.findViewById(R.id.short_play_pause_indicator)
        private val likeBtn: ImageButton = itemView.findViewById(R.id.short_like_btn)
        private val likeCountText: TextView = itemView.findViewById(R.id.short_like_count)
        private val dislikeBtn: ImageButton = itemView.findViewById(R.id.short_dislike_btn)
        private val commentBtn: ImageButton = itemView.findViewById(R.id.short_comment_btn)
        private val commentCountText: TextView = itemView.findViewById(R.id.short_comment_count)
        private val saveBtn: ImageButton = itemView.findViewById(R.id.short_save_btn)
        private val shareBtn: ImageButton = itemView.findViewById(R.id.short_share_btn)
        private val soundThumb: ImageView = itemView.findViewById(R.id.short_sound_thumb)
        private val channelAvatar: ImageView = itemView.findViewById(R.id.short_channel_avatar)
        private val channelHandle: TextView = itemView.findViewById(R.id.short_channel_handle)
        private val subscribeBtn: TextView = itemView.findViewById(R.id.short_subscribe_btn)
        private val titleView: TextView = itemView.findViewById(R.id.short_title_view)
        val progressBar: SeekBar = itemView.findViewById(R.id.short_progress_bar)

        var isSeeking: Boolean = false
        private var boundItem: StreamInfoItem? = null
        private var resolvedInfo: StreamInfo? = null
        private var isDisliked: Boolean = false
        private var isSubscribed: Boolean = false

        init {
            itemView.setOnClickListener {
                val player = exoPlayer ?: return@setOnClickListener
                val nowPlaying = !player.playWhenReady
                player.playWhenReady = nowPlaying
                showPlayPauseFeedback(!nowPlaying)
            }

            progressBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val player = exoPlayer ?: return
                        if (player.duration > 0) {
                            player.seekTo((player.duration * (progress / 1000.0)).toLong())
                        }
                    }
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {
                    isSeeking = true
                }

                override fun onStopTrackingTouch(sb: SeekBar?) {
                    isSeeking = false
                }
            })
        }

        fun bind(item: StreamInfoItem) {
            boundItem = item
            resolvedInfo = YouTubeShortsEngine.getCachedStreamInfo(item.url)
            isDisliked = false
            progressBar.progress = 0
            thumbnailView.alpha = 1f
            thumbnailView.visibility = View.VISIBLE
            playPauseIndicator.visibility = View.GONE
            CoilHelper.loadThumbnail(thumbnailView, item.thumbnails)

            val uploader = item.uploaderName ?: ""
            channelHandle.text = if (uploader.startsWith("@")) {
                uploader
            } else {
                "@${uploader.replace(" ", "")}"
            }
            titleView.text = item.name ?: ""

            CoilHelper.loadAvatar(channelAvatar, item.uploaderAvatars)
            CoilHelper.loadThumbnail(soundThumb, item.thumbnails)

            updateLikeUi(YouTubeShortsEngine.isUrlLiked(itemView.context, item.url))
            updateDislikeUi(false)
            commentCountText.text = "Comments"

            resolvedInfo?.let { bindResolvedInfo(it) }

            val openChannel = View.OnClickListener {
                val chUrl = resolvedInfo?.uploaderUrl ?: item.uploaderUrl
                if (!chUrl.isNullOrBlank()) {
                    exoPlayer?.playWhenReady = false
                    NavigationHelper.openChannelFragment(
                        parentFragmentManager,
                        item.serviceId,
                        chUrl,
                        uploader
                    )
                }
            }
            channelAvatar.setOnClickListener(openChannel)
            channelHandle.setOnClickListener(openChannel)
            soundThumb.setOnClickListener(openChannel)

            likeBtn.setOnClickListener {
                val liked = YouTubeShortsEngine.toggleLike(itemView.context, item)
                if (liked) isDisliked = false
                updateLikeUi(liked)
                updateDislikeUi(isDisliked)
            }
            dislikeBtn.setOnClickListener {
                isDisliked = !isDisliked
                updateDislikeUi(isDisliked)
                if (isDisliked && YouTubeShortsEngine.isUrlLiked(itemView.context, item.url)) {
                    YouTubeShortsEngine.toggleLike(itemView.context, item)
                    updateLikeUi(false)
                }
            }
            commentBtn.setOnClickListener {
                VideoDetailSheetFragment.newCommentsInstance(
                    getString(R.string.comments_tab_description),
                    item.serviceId,
                    item.url,
                    item.name ?: ""
                ).show(childFragmentManager, "shorts_comments")
            }
            saveBtn.setOnClickListener {
                val ctx = itemView.context
                disposables.add(
                    PlaylistDialog.createCorrespondingDialog(ctx, listOf(StreamEntity(item))) { dialog ->
                        dialog.show(childFragmentManager, "shorts_playlist_dialog")
                    }
                )
            }
            shareBtn.setOnClickListener {
                ShareUtils.shareText(itemView.context, item.name ?: "", item.url ?: "", item.thumbnails)
            }

            checkSubscriptionState(item)
            subscribeBtn.setOnClickListener {
                toggleSubscription(item)
            }
        }

        fun bindResolvedInfo(info: StreamInfo) {
            if (boundItem?.url != info.url) return
            resolvedInfo = info
            if (info.uploaderAvatars.isNotEmpty()) {
                CoilHelper.loadAvatar(channelAvatar, info.uploaderAvatars)
            }
            updateLikeUi(YouTubeShortsEngine.isUrlLiked(itemView.context, info.url))
            if (info.likeCount > 0) {
                likeCountText.text = formatShortNumber(info.likeCount)
            }
        }

        private fun updateLikeUi(liked: Boolean) {
            likeBtn.imageTintList = ColorStateList.valueOf(
                if (liked) 0xFFFF2D55.toInt() else Color.WHITE
            )
            val baseLikes = resolvedInfo?.likeCount ?: -1L
            likeCountText.text = when {
                baseLikes > 0 -> formatShortNumber(baseLikes + if (liked) 1 else 0)
                liked -> "1"
                else -> "Like"
            }
        }

        private fun updateDislikeUi(disliked: Boolean) {
            dislikeBtn.imageTintList = ColorStateList.valueOf(
                if (disliked) 0xFF3EA6FF.toInt() else Color.WHITE
            )
        }

        private fun checkSubscriptionState(item: StreamInfoItem) {
            val chUrl = item.uploaderUrl
            if (chUrl.isNullOrBlank()) {
                isSubscribed = false
                renderSubscribeButton(false)
                return
            }
            val mgr = SubscriptionManager(itemView.context)
            disposables.add(
                Single.fromCallable {
                    mgr.subscriptionTable().getSubscription(item.serviceId, chUrl)
                        .blockingGet() != null
                }
                    .subscribeOn(Schedulers.io())
                    .observeOn(AndroidSchedulers.mainThread())
                    .onErrorReturnItem(false)
                    .subscribe({ subbed ->
                        if (boundItem?.url == item.url) {
                            isSubscribed = subbed
                            renderSubscribeButton(subbed)
                        }
                    }, {})
            )
        }

        private fun toggleSubscription(item: StreamInfoItem) {
            val chUrl = resolvedInfo?.uploaderUrl ?: item.uploaderUrl
            if (chUrl.isNullOrBlank()) {
                Toast.makeText(itemView.context, R.string.content_not_available, Toast.LENGTH_SHORT)
                    .show()
                return
            }
            val nextState = !isSubscribed
            isSubscribed = nextState
            renderSubscribeButton(nextState)

            val mgr = SubscriptionManager(itemView.context.applicationContext)
            if (!nextState) {
                disposables.add(
                    mgr.deleteSubscription(item.serviceId, chUrl).subscribe({}, {})
                )
            } else {
                disposables.add(
                    Single.fromCallable {
                        val info = ChannelInfo.getInfo(NewPipe.getService(item.serviceId), chUrl)
                        mgr.insertSubscription(SubscriptionEntity.from(info))
                        true
                    }
                        .subscribeOn(Schedulers.io())
                        .subscribe({}, {})
                )
            }
        }

        private fun renderSubscribeButton(subscribed: Boolean) {
            if (subscribed) {
                subscribeBtn.setText(R.string.subscribed_button_title)
                subscribeBtn.setBackgroundResource(R.drawable.bg_shorts_glass_pill)
                subscribeBtn.setTextColor(Color.WHITE)
            } else {
                subscribeBtn.setText(R.string.subscribe_button_title)
                subscribeBtn.setBackgroundResource(R.drawable.bg_shorts_white_pill)
                subscribeBtn.setTextColor(0xFF0F0F0F.toInt())
            }
        }

        private fun showPlayPauseFeedback(isPausedNow: Boolean) {
            playPauseIndicator.animate().cancel()
            playPauseIndicator.setImageResource(
                if (isPausedNow) R.drawable.ic_pause else R.drawable.ic_play_arrow
            )
            playPauseIndicator.alpha = 1f
            playPauseIndicator.scaleX = 0.85f
            playPauseIndicator.scaleY = 0.85f
            playPauseIndicator.visibility = View.VISIBLE
            if (isPausedNow) {
                playPauseIndicator.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(150L)
                    .start()
            } else {
                playPauseIndicator.animate()
                    .scaleX(1.1f)
                    .scaleY(1.1f)
                    .alpha(0f)
                    .setDuration(320L)
                    .withEndAction { playPauseIndicator.visibility = View.GONE }
                    .start()
            }
        }

        private fun formatShortNumber(count: Long): String {
            return when {
                count >= 1_000_000L -> String.format(Locale.US, "%.1fM", count / 1_000_000.0)
                count >= 1_000L -> String.format(Locale.US, "%.1fK", count / 1_000.0)
                else -> count.toString()
            }
        }
    }
}
