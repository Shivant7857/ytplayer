package org.schabi.newpipe.util

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import android.view.View
import android.widget.ImageButton
import android.widget.ProgressBar
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.Player
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.VideoStream

/**
 * Manages YouTube-style muted inline autoplay for the top visible video card in HomeFeedFragment.
 */
class HomeFeedAutoplayManager(
    private val context: Context,
    private val recyclerView: RecyclerView,
    private val itemsProvider: () -> List<StreamInfoItem>
) {
    private var exoPlayer: ExoPlayer? = null
    private var extractDisposable: Disposable? = null
    private var activePosition: Int = RecyclerView.NO_POSITION
    private var activeTextureView: TextureView? = null
    private var activeMuteBtn: ImageButton? = null
    private var activeProgressBar: ProgressBar? = null
    private var isMuted = true

    private val handler = Handler(Looper.getMainLooper())
    private val playTriggerRunnable = Runnable { playTopVisibleCard() }
    private val progressRunnable = object : Runnable {
        override fun run() {
            val player = exoPlayer
            val bar = activeProgressBar
            if (player != null && bar != null && player.duration > 0) {
                bar.max = 1000
                bar.progress = ((player.currentPosition * 1000L) / player.duration)
                    .toInt().coerceIn(0, 1000)
                handler.postDelayed(this, 400L)
            }
        }
    }

    private val scrollListener = object : RecyclerView.OnScrollListener() {
        override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
            if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                scheduleAutoplay()
            } else {
                handler.removeCallbacks(playTriggerRunnable)
                if (activePosition != RecyclerView.NO_POSITION) {
                    val lm = rv.layoutManager as? LinearLayoutManager
                    val first = lm?.findFirstVisibleItemPosition() ?: -1
                    val last = lm?.findLastVisibleItemPosition() ?: -1
                    if (activePosition !in first..last) {
                        stopCurrent()
                    }
                }
            }
        }
    }

    fun attach() {
        recyclerView.addOnScrollListener(scrollListener)
        scheduleAutoplay()
    }

    fun scheduleAutoplay() {
        handler.removeCallbacks(playTriggerRunnable)
        handler.postDelayed(playTriggerRunnable, 550L)
    }

    fun onPause() {
        handler.removeCallbacks(playTriggerRunnable)
        stopCurrent()
    }

    fun release() {
        recyclerView.removeOnScrollListener(scrollListener)
        handler.removeCallbacksAndMessages(null)
        stopCurrent()
        exoPlayer?.release()
        exoPlayer = null
    }

    private fun ensurePlayer(): ExoPlayer {
        val existing = exoPlayer
        if (existing != null) return existing
        return ExoPlayer.Builder(context.applicationContext).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            volume = if (isMuted) 0f else 1f
            addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    activeTextureView?.visibility = View.VISIBLE
                    activeMuteBtn?.visibility = View.VISIBLE
                    activeProgressBar?.visibility = View.VISIBLE
                    handler.removeCallbacks(progressRunnable)
                    handler.post(progressRunnable)
                }
            })
            exoPlayer = this
        }
    }

    private fun playTopVisibleCard() {
        val lm = recyclerView.layoutManager as? LinearLayoutManager ?: return
        val items = itemsProvider()
        if (items.isEmpty()) return

        var targetPos = lm.findFirstCompletelyVisibleItemPosition()
        if (targetPos == RecyclerView.NO_POSITION) {
            targetPos = lm.findFirstVisibleItemPosition()
        }
        if (targetPos !in items.indices) return
        if (targetPos == activePosition && exoPlayer?.isPlaying == true) return

        val holder = recyclerView.findViewHolderForAdapterPosition(targetPos) ?: return
        val textureView = holder.itemView.findViewById<TextureView>(R.id.yt_autoplay_texture_view)
            ?: return
        val muteBtn = holder.itemView.findViewById<ImageButton>(R.id.yt_autoplay_mute_btn)
        val progressBar = holder.itemView.findViewById<ProgressBar>(R.id.yt_autoplay_progress_bar)

        val item = items[targetPos]
        if (item.url.isNullOrEmpty()) return

        stopCurrent()
        activePosition = targetPos
        activeTextureView = textureView
        activeMuteBtn = muteBtn
        activeProgressBar = progressBar

        muteBtn?.setImageResource(if (isMuted) R.drawable.ic_volume_off else R.drawable.ic_volume_up)
        muteBtn?.setOnClickListener {
            isMuted = !isMuted
            exoPlayer?.volume = if (isMuted) 0f else 1f
            muteBtn.setImageResource(
                if (isMuted) R.drawable.ic_volume_off else R.drawable.ic_volume_up
            )
        }

        extractDisposable = ExtractorHelper.getStreamInfo(item.serviceId, item.url, false)
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ info ->
                if (activePosition != targetPos) return@subscribe
                val streamUrl = pickPreviewStreamUrl(info) ?: return@subscribe
                val player = ensurePlayer()
                player.setVideoTextureView(textureView)
                player.volume = if (isMuted) 0f else 1f
                player.setMediaItem(MediaItem.fromUri(streamUrl))
                player.prepare()
                player.playWhenReady = true
            }, {
                // Silently ignore extraction errors for inline preview
            })
    }

    private fun pickPreviewStreamUrl(info: StreamInfo): String? {
        val streams = ArrayList<VideoStream>()
        if (info.videoStreams != null) streams.addAll(info.videoStreams)
        if (streams.isEmpty() && info.videoOnlyStreams != null) {
            streams.addAll(info.videoOnlyStreams)
        }
        val preferred = streams
            .filter { !it.isUrl.not() && it.content != null }
            .sortedBy { stream ->
                val res = stream.resolution?.replace("p", "")?.toIntOrNull() ?: 9999
                if (res in 240..480) res else 1000 + res
            }
            .firstOrNull()
        return preferred?.content
    }

    private fun stopCurrent() {
        extractDisposable?.dispose()
        extractDisposable = null
        handler.removeCallbacks(progressRunnable)
        exoPlayer?.stop()
        exoPlayer?.clearVideoSurface()
        activeTextureView?.visibility = View.GONE
        activeMuteBtn?.visibility = View.GONE
        activeProgressBar?.visibility = View.GONE
        activeProgressBar?.progress = 0
        activePosition = RecyclerView.NO_POSITION
        activeTextureView = null
        activeMuteBtn = null
        activeProgressBar = null
    }
}
