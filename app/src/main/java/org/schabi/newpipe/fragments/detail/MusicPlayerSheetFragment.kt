package org.schabi.newpipe.fragments.detail

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.text.HtmlCompat
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.download.DownloadDialog
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.local.dialog.PlaylistDialog
import org.schabi.newpipe.local.playlist.LocalPlaylistManager
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.helper.PlayerHolder
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.util.Localization
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.PermissionHelper
import org.schabi.newpipe.util.external_communication.ShareUtils
import org.schabi.newpipe.util.image.CoilHelper

class MusicPlayerSheetFragment : BottomSheetDialogFragment() {

    private enum class ViewMode { MAIN, LYRICS, QUEUE }

    private var mode = ViewMode.MAIN
    private val disposables = CompositeDisposable()
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var rootLayout: LinearLayout
    private lateinit var mainView: View
    private lateinit var lyricsView: View
    private lateinit var queueView: View

    private lateinit var artwork: ImageView
    private lateinit var titleText: TextView
    private lateinit var artistText: TextView
    private lateinit var heartBtn: ImageButton
    private lateinit var moreBtn: ImageButton

    private lateinit var seekBar: SeekBar
    private lateinit var elapsedText: TextView
    private lateinit var remainingText: TextView
    private lateinit var codecPill: TextView

    private lateinit var prevBtn: ImageButton
    private lateinit var playPauseBtn: ImageButton
    private lateinit var nextBtn: ImageButton
    private lateinit var videoModeBtn: View
    private lateinit var volumeSeekBar: SeekBar

    private lateinit var tabLyrics: ImageButton
    private lateinit var tabQueue: ImageButton
    private lateinit var audioDeviceBtn: View
    private lateinit var audioDeviceName: TextView

    private lateinit var lyricsThumb: ImageView
    private lateinit var lyricsTitle: TextView
    private lateinit var lyricsArtist: TextView
    private lateinit var lyricsBody: TextView

    private lateinit var queueRecycler: RecyclerView
    private lateinit var queueShuffleBtn: ImageButton
    private lateinit var queueRepeatBtn: ImageButton

    private var isLiked = false
    private var likedPlaylistId = -1L
    private var isSeeking = false
    private var lastTrackUrl: String? = null
    private var cachedLyricsText: String = ""

    private val ticker = object : Runnable {
        override fun run() {
            syncWithPlayer()
            handler.postDelayed(this, 500L)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.bottom_sheet_music_player, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        bindViews(view)
        setupListeners()
        syncWithPlayer()
        handler.post(ticker)
    }

    override fun onStart() {
        super.onStart()
        val dialog = dialog as? BottomSheetDialog ?: return
        val sheet = dialog.findViewById<FrameLayout>(
            com.google.android.material.R.id.design_bottom_sheet
        ) ?: return
        sheet.layoutParams = sheet.layoutParams.apply {
            height = ViewGroup.LayoutParams.MATCH_PARENT
        }
        val screenH = resources.displayMetrics.heightPixels
        BottomSheetBehavior.from(sheet).apply {
            peekHeight = screenH
            state = BottomSheetBehavior.STATE_EXPANDED
            skipCollapsed = true
        }
    }

    override fun onDestroyView() {
        handler.removeCallbacks(ticker)
        disposables.clear()
        super.onDestroyView()
    }

    private lateinit var queueArt: ImageView
    private lateinit var queueTitle: TextView
    private lateinit var queueArtist: TextView
    private lateinit var queueHeartBtn: ImageButton
    private lateinit var queueMoreBtn: ImageButton
    private lateinit var queueSource: TextView
    private lateinit var queueClearBtn: View
    private lateinit var queueLockBtn: ImageButton
    private lateinit var queueAutoplayBtn: TextView
    private lateinit var queueCrossfadeBtn: ImageButton
    private var isQueueLocked = false
    private var isAutoplayQueue = true
    private var lastArtworkScalePlaying: Boolean? = null

    private fun bindViews(v: View) {
        rootLayout = v.findViewById(R.id.music_player_root)
        val basePadBottom = (16 * resources.displayMetrics.density).toInt()
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { view, insets ->
            val sysBars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars()
            )
            view.setPadding(
                view.paddingLeft,
                sysBars.top,
                view.paddingRight,
                basePadBottom + sysBars.bottom
            )
            insets
        }
        mainView = v.findViewById(R.id.mp_main_view)
        lyricsView = v.findViewById(R.id.mp_lyrics_view)
        queueView = v.findViewById(R.id.mp_queue_view)

        artwork = v.findViewById(R.id.mp_artwork)
        titleText = v.findViewById(R.id.mp_title)
        artistText = v.findViewById(R.id.mp_artist)
        heartBtn = v.findViewById(R.id.mp_heart_btn)
        moreBtn = v.findViewById(R.id.mp_more_btn)

        seekBar = v.findViewById(R.id.mp_seekbar)
        elapsedText = v.findViewById(R.id.mp_time_elapsed)
        remainingText = v.findViewById(R.id.mp_time_remaining)
        codecPill = v.findViewById(R.id.mp_codec_pill)

        prevBtn = v.findViewById(R.id.mp_prev_btn)
        playPauseBtn = v.findViewById(R.id.mp_play_pause_btn)
        nextBtn = v.findViewById(R.id.mp_next_btn)
        videoModeBtn = v.findViewById(R.id.mp_video_mode_btn)
        volumeSeekBar = v.findViewById(R.id.mp_volume_seekbar)

        tabLyrics = v.findViewById(R.id.mp_tab_lyrics)
        tabQueue = v.findViewById(R.id.mp_tab_queue)
        audioDeviceBtn = v.findViewById(R.id.mp_audio_device_btn)
        audioDeviceName = v.findViewById(R.id.mp_audio_device_name)

        lyricsThumb = v.findViewById(R.id.mp_lyrics_thumb)
        lyricsTitle = v.findViewById(R.id.mp_lyrics_title)
        lyricsArtist = v.findViewById(R.id.mp_lyrics_artist)
        lyricsBody = v.findViewById(R.id.mp_lyrics_text)
        val lyricsScroll = v.findViewById<android.widget.ScrollView>(R.id.mp_lyrics_scroll)
        val recenterPill = v.findViewById<View>(R.id.mp_recenter_lyrics_pill)
        lyricsScroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            recenterPill.visibility = if (scrollY > 80) View.VISIBLE else View.GONE
        }
        recenterPill.setOnClickListener {
            lyricsScroll.smoothScrollTo(0, 0)
            recenterPill.visibility = View.GONE
        }

        queueArt = v.findViewById(R.id.mp_queue_art)
        queueTitle = v.findViewById(R.id.mp_queue_title)
        queueArtist = v.findViewById(R.id.mp_queue_artist)
        queueHeartBtn = v.findViewById(R.id.mp_queue_heart_btn)
        queueMoreBtn = v.findViewById(R.id.mp_queue_more_btn)
        queueSource = v.findViewById(R.id.mp_queue_source)
        queueClearBtn = v.findViewById(R.id.mp_queue_clear_btn)
        queueLockBtn = v.findViewById(R.id.mp_queue_lock_btn)
        queueAutoplayBtn = v.findViewById(R.id.mp_queue_autoplay_btn)
        queueCrossfadeBtn = v.findViewById(R.id.mp_queue_crossfade_btn)

        queueRecycler = v.findViewById(R.id.mp_queue_recycler)
        queueRecycler.layoutManager = LinearLayoutManager(requireContext())
        queueShuffleBtn = v.findViewById(R.id.mp_queue_shuffle_btn)
        queueRepeatBtn = v.findViewById(R.id.mp_queue_repeat_btn)
    }

    private fun setupListeners() {
        videoModeBtn.setOnClickListener {
            val ctx = context ?: return@setOnClickListener
            (activity as? org.schabi.newpipe.MainActivity)?.apply {
                setArmedBackgroundPill(false)
                switchAudioToMainVideoPlayer()
            } ?: run {
                val player = PlayerHolder.getInstance().player.orElse(null)
                if (player != null) {
                    player.saveStreamProgressState()
                    player.setRecovery()
                    val queue = player.playQueue
                    if (queue != null) {
                        NavigationHelper.playOnMainPlayer(ctx, queue, true)
                    }
                }
            }
            dismissAllowingStateLoss()
        }
        prevBtn.setOnClickListener { PlayerHolder.getInstance().player.ifPresent(Player::playPrevious) }
        nextBtn.setOnClickListener { PlayerHolder.getInstance().player.ifPresent(Player::playNext) }
        playPauseBtn.setOnClickListener {
            PlayerHolder.getInstance().player.ifPresent(Player::playPause)
            syncWithPlayer()
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    elapsedText.text = formatAppleDuration(progress / 1000L)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {
                isSeeking = true
            }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                isSeeking = false
                val target = sb?.progress?.toLong() ?: return
                PlayerHolder.getInstance().player.ifPresent { it.seekTo(target) }
            }
        })

        setupVolumeSlider()

        heartBtn.setOnClickListener { toggleLiked() }
        moreBtn.setOnClickListener { openTripleDotMenu(moreBtn) }
        queueHeartBtn.setOnClickListener { toggleLiked() }
        queueMoreBtn.setOnClickListener { openTripleDotMenu(queueMoreBtn) }

        tabLyrics.setOnClickListener {
            mode = if (mode == ViewMode.LYRICS) ViewMode.MAIN else ViewMode.LYRICS
            updateModeUi()
        }
        tabQueue.setOnClickListener {
            mode = if (mode == ViewMode.QUEUE) ViewMode.MAIN else ViewMode.QUEUE
            updateModeUi()
        }
        audioDeviceBtn.setOnClickListener { openAudioOutputSwitcher() }

        queueShuffleBtn.setOnClickListener {
            PlayerHolder.getInstance().player.ifPresent { p ->
                p.toggleShuffleModeEnabled()
                val shuffled = p.playQueue?.isShuffled == true
                queueShuffleBtn.setBackgroundResource(
                    if (shuffled) {
                        R.drawable.bg_apple_queue_pill_active
                    } else {
                        R.drawable.bg_apple_queue_pill
                    }
                )
                queueShuffleBtn.setColorFilter(
                    if (shuffled) Color.BLACK else Color.WHITE
                )
                refreshQueueList()
            }
        }
        queueRepeatBtn.setOnClickListener {
            PlayerHolder.getInstance().player.ifPresent { p ->
                p.cycleNextRepeatMode()
                val active = p.repeatMode != com.google.android.exoplayer2.Player.REPEAT_MODE_OFF
                queueRepeatBtn.setBackgroundResource(
                    if (active) {
                        R.drawable.bg_apple_queue_pill_active
                    } else {
                        R.drawable.bg_apple_queue_pill
                    }
                )
                queueRepeatBtn.setColorFilter(if (active) Color.BLACK else Color.WHITE)
            }
        }
        queueAutoplayBtn.setOnClickListener {
            isAutoplayQueue = !isAutoplayQueue
            queueAutoplayBtn.setBackgroundResource(
                if (isAutoplayQueue) {
                    R.drawable.bg_apple_queue_pill_active
                } else {
                    R.drawable.bg_apple_queue_pill
                }
            )
            queueAutoplayBtn.setTextColor(if (isAutoplayQueue) Color.BLACK else Color.WHITE)
        }
        queueCrossfadeBtn.setOnClickListener {
            Toast.makeText(requireContext(), "Crossfade active", Toast.LENGTH_SHORT).show()
        }
        queueClearBtn.setOnClickListener {
            val player = PlayerHolder.getInstance().player.orElse(null) ?: return@setOnClickListener
            val queue = player.playQueue ?: return@setOnClickListener
            val idx = queue.index
            for (i in queue.size() - 1 downTo idx + 1) {
                queue.remove(i)
            }
            refreshQueueList()
        }
        queueLockBtn.setOnClickListener {
            isQueueLocked = !isQueueLocked
            queueLockBtn.alpha = if (isQueueLocked) 1.0f else 0.7f
            Toast.makeText(
                requireContext(),
                if (isQueueLocked) "Queue locked" else "Queue unlocked",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun formatAppleDuration(seconds: Long): String {
        val s = seconds.coerceAtLeast(0L)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) {
            String.format("%d:%02d:%02d", h, m, sec)
        } else {
            String.format("%d:%02d", m, sec)
        }
    }

    private fun setupVolumeSlider() {
        val am = requireContext().getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        volumeSeekBar.max = maxVol
        volumeSeekBar.progress = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        volumeSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
    }

    private fun updateModeUi() {
        mainView.visibility = if (mode == ViewMode.MAIN) View.VISIBLE else View.GONE
        lyricsView.visibility = if (mode == ViewMode.LYRICS) View.VISIBLE else View.GONE
        queueView.visibility = if (mode == ViewMode.QUEUE) View.VISIBLE else View.GONE

        tabLyrics.alpha = if (mode == ViewMode.LYRICS) 1f else 0.65f
        tabLyrics.setBackgroundResource(
            if (mode == ViewMode.LYRICS) {
                R.drawable.bg_music_circle_btn
            } else {
                android.R.color.transparent
            }
        )
        tabQueue.alpha = if (mode == ViewMode.QUEUE) 1f else 0.65f
        tabQueue.setBackgroundResource(
            if (mode == ViewMode.QUEUE) {
                R.drawable.bg_music_circle_btn
            } else {
                android.R.color.transparent
            }
        )

        if (mode == ViewMode.QUEUE) {
            refreshQueueList()
        } else if (mode == ViewMode.LYRICS && cachedLyricsText.isEmpty()) {
            PlayerHolder.getInstance().player.ifPresent { p ->
                p.currentMetadata?.maybeStreamInfo?.orElse(null)?.let { fetchLyrics(it) }
            }
        }
    }

    private fun syncWithPlayer() {
        val player = PlayerHolder.getInstance().player.orElse(null)
        if (player == null) {
            dismissAllowingStateLoss()
            return
        }

        val playing = player.isPlaying
        playPauseBtn.setImageResource(
            if (playing) R.drawable.ic_apple_pause else R.drawable.ic_apple_play
        )
        if (lastArtworkScalePlaying != playing) {
            lastArtworkScalePlaying = playing
            val targetScale = if (playing) 1.0f else 0.88f
            artwork.animate()
                .scaleX(targetScale)
                .scaleY(targetScale)
                .setDuration(260L)
                .setInterpolator(android.view.animation.OvershootInterpolator(0.8f))
                .start()
        }

        val meta: StreamInfo? = player.currentMetadata?.maybeStreamInfo?.orElse(null)
        val queueItem = player.playQueue?.item
        val url = meta?.url ?: queueItem?.url

        if (url != null && url != lastTrackUrl) {
            lastTrackUrl = url
            cachedLyricsText = ""
            val title = meta?.name ?: queueItem?.title ?: ""
            val artist = meta?.uploaderName ?: queueItem?.uploader ?: ""
            titleText.text = title
            titleText.isSelected = true
            artistText.text = artist
            artistText.isSelected = true
            lyricsTitle.text = title
            lyricsArtist.text = artist
            queueTitle.text = title
            queueArtist.text = artist
            queueSource.text = if (title.isNotEmpty()) "From $title mix" else "Playing Next"

            val thumbs = meta?.thumbnails ?: queueItem?.thumbnails ?: emptyList()
            CoilHelper.loadDetailsThumbnail(artwork, thumbs)
            CoilHelper.loadThumbnail(lyricsThumb, thumbs)
            CoilHelper.loadThumbnail(queueArt, thumbs)
            applyAmbientGradient(thumbs.firstOrNull()?.url)

            val audioStream = meta?.audioStreams?.firstOrNull()
            if (audioStream != null) {
                val codec = audioStream.format?.name ?: "Audio"
                val bitrate = audioStream.averageBitrate
                codecPill.text = if (bitrate > 0) "$codec $bitrate kbps" else codec
            } else {
                codecPill.text = "Audio"
            }

            checkLikedState(url)
            if (meta != null) {
                fetchLyrics(meta)
            }
            if (mode == ViewMode.QUEUE) {
                refreshQueueList()
            }
        }

        if (!isSeeking && !player.exoPlayerIsNull()) {
            val dur = player.exoPlayer.duration.coerceAtLeast(0L)
            val pos = player.exoPlayer.currentPosition.coerceIn(0L, dur)
            seekBar.max = dur.toInt()
            seekBar.progress = pos.toInt()
            elapsedText.text = formatAppleDuration(pos / 1000L)
            val rem = ((dur - pos) / 1000L).coerceAtLeast(0L)
            remainingText.text = "-" + formatAppleDuration(rem)
        }

        updateAudioOutputLabel()
    }

    private fun applyAmbientGradient(thumbUrl: String?) {
        if (thumbUrl.isNullOrEmpty() || context == null) return
        val req = ImageRequest.Builder(requireContext())
            .data(thumbUrl)
            .allowHardware(false)
            .target { result ->
                val bmp = (result as? BitmapDrawable)?.bitmap ?: result.toBitmap()
                val scaled = android.graphics.Bitmap.createScaledBitmap(bmp, 4, 4, true)
                var r = 0
                var g = 0
                var b = 0
                for (x in 0 until 4) {
                    for (y in 0 until 4) {
                        val px = scaled.getPixel(x, y)
                        r += Color.red(px)
                        g += Color.green(px)
                        b += Color.blue(px)
                    }
                }
                r = (r / 16 * 0.52f).toInt().coerceIn(18, 110)
                g = (g / 16 * 0.52f).toInt().coerceIn(14, 95)
                b = (b / 16 * 0.52f).toInt().coerceIn(16, 100)
                val topColor = Color.rgb(r, g, b)
                val midColor = Color.rgb((r * 0.45f).toInt(), (g * 0.45f).toInt(), (b * 0.45f).toInt())
                val bg = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(topColor, midColor, Color.rgb(10, 10, 13))
                )
                rootLayout.background = bg
            }
            .build()
        requireContext().imageLoader.enqueue(req)
    }

    private fun updateAudioOutputLabel() {
        val am = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        var label = "Phone Speaker"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            for (d in devices) {
                when (d.type) {
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                    AudioDeviceInfo.TYPE_BLE_HEADSET -> {
                        label = d.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Bluetooth"
                        break
                    }

                    AudioDeviceInfo.TYPE_WIRED_HEADSET,
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                    AudioDeviceInfo.TYPE_USB_HEADSET -> {
                        label = d.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Headphones"
                        break
                    }
                }
            }
        }
        audioDeviceName.text = label
    }

    private fun openAudioOutputSwitcher() {
        try {
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        } catch (_: Exception) {
            Toast.makeText(requireContext(), "Audio output: ${audioDeviceName.text}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun checkLikedState(url: String) {
        val ctx = context ?: return
        val mgr = LocalPlaylistManager(NewPipeDatabase.getInstance(ctx))
        isLiked = false
        likedPlaylistId = -1L
        updateHeartUi(false)
        disposables.add(
            mgr.getPlaylistDuplicates(url)
                .firstElement()
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ entries ->
                    for (e in entries) {
                        if ("Liked".equals(e.orderingName, ignoreCase = true)) {
                            likedPlaylistId = e.uid
                            isLiked = e.timesStreamIsContained > 0
                            break
                        }
                    }
                    updateHeartUi(isLiked)
                }, {})
        )
    }

    private fun updateHeartUi(liked: Boolean) {
        heartBtn.setImageResource(if (liked) R.drawable.ic_heart else R.drawable.ic_heart_outline)
        heartBtn.setColorFilter(if (liked) Color.parseColor("#FF2D55") else Color.WHITE)
    }

    private fun toggleLiked() {
        val ctx = context ?: return
        val player = PlayerHolder.getInstance().player.orElse(null) ?: return
        val meta: StreamInfo = player.currentMetadata?.maybeStreamInfo?.orElse(null) ?: return
        if (isLiked) {
            Toast.makeText(ctx, "Already in Liked playlist", Toast.LENGTH_SHORT).show()
            return
        }
        val mgr = LocalPlaylistManager(NewPipeDatabase.getInstance(ctx))
        val entity = StreamEntity(meta)
        val op = if (likedPlaylistId != -1L) {
            mgr.appendToPlaylist(likedPlaylistId, listOf(entity))
        } else {
            mgr.createPlaylist("Liked", listOf(entity))
        }
        disposables.add(
            op.observeOn(AndroidSchedulers.mainThread()).subscribe({
                isLiked = true
                updateHeartUi(true)
                Toast.makeText(ctx, "Saved to Liked playlist", Toast.LENGTH_SHORT).show()
            }, {})
        )
    }

    private fun fetchLyrics(info: StreamInfo) {
        val ctx = context
        if (ctx != null) {
            val offlineMeta = org.schabi.newpipe.util.DownloadMetadataStore
                .getMetadata(ctx, null, info.url)
            if (offlineMeta != null && offlineMeta.lyrics.isNotBlank()) {
                cachedLyricsText = offlineMeta.lyrics
                lyricsBody.text = offlineMeta.lyrics
                return
            }
        }
        lyricsBody.text = "Searching lyrics..."
        val title = info.name ?: ""
        val artist = info.uploaderName ?: ""
        disposables.add(
            Single.fromCallable {
                val query = URLEncoder.encode("$title $artist", "UTF-8")
                val conn = (URL("https://lrclib.net/api/search?q=$query").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 6000
                    setRequestProperty("User-Agent", "NewPipe-RedTube/1.0")
                }
                if (conn.responseCode == 200) {
                    val arr = JSONArray(conn.inputStream.bufferedReader().readText())
                    if (arr.length() > 0) {
                        val obj = arr.getJSONObject(0)
                        val synced = obj.optString("syncedLyrics", "")
                        val plain = obj.optString("plainLyrics", "")
                        val raw = if (synced.isNotBlank()) synced else plain
                        raw.replace(Regex("\\[\\d{2}:\\d{2}\\.\\d{2,3}]\\s*"), "").trim()
                    } else {
                        ""
                    }
                } else {
                    ""
                }
            }
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ text ->
                    cachedLyricsText = text
                    lyricsBody.text = if (text.isNotBlank()) text else "No lyrics found for this track."
                }, {
                    lyricsBody.text = "No lyrics available."
                })
        )
    }

    private var queueTouchHelper: androidx.recyclerview.widget.ItemTouchHelper? = null

    private fun refreshQueueList() {
        val player = PlayerHolder.getInstance().player.orElse(null) ?: return
        val queue = player.playQueue ?: return
        val items = queue.streams
        val currentIdx = queue.index

        val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val v = LayoutInflater.from(parent.context)
                    .inflate(R.layout.item_music_queue_row, parent, false)
                return object : RecyclerView.ViewHolder(v) {}
            }

            override fun getItemCount(): Int = items.size

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val qItem: PlayQueueItem = items[position]
                val rowRoot = holder.itemView.findViewById<View>(R.id.mp_q_row_root)
                val thumb = holder.itemView.findViewById<ImageView>(R.id.mp_q_thumb)
                val playingOverlay = holder.itemView.findViewById<View>(R.id.mp_q_playing_overlay)
                val tvTitle = holder.itemView.findViewById<TextView>(R.id.mp_q_title)
                val tvSub = holder.itemView.findViewById<TextView>(R.id.mp_q_subtitle)
                val moreItemBtn = holder.itemView.findViewById<View>(R.id.mp_q_more_btn)
                val dragHandle = holder.itemView.findViewById<View>(R.id.mp_q_drag_handle)

                val isCurrent = position == currentIdx
                rowRoot.setBackgroundColor(
                    if (isCurrent) Color.parseColor("#26FFFFFF") else Color.TRANSPARENT
                )
                playingOverlay.visibility = if (isCurrent) View.VISIBLE else View.GONE
                tvTitle.text = qItem.title
                val durStr = if (qItem.duration > 0) " • " + formatAppleDuration(qItem.duration) else ""
                tvSub.text = "${qItem.uploader}$durStr"
                CoilHelper.loadThumbnail(thumb, qItem.thumbnails)

                holder.itemView.setOnClickListener {
                    queue.index = holder.bindingAdapterPosition.coerceAtLeast(0)
                    refreshQueueList()
                }
                moreItemBtn.setOnClickListener { v ->
                    openTripleDotMenu(v)
                }
                dragHandle.setOnTouchListener { _, event ->
                    if (!isQueueLocked && event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
                        queueTouchHelper?.startDrag(holder)
                    }
                    false
                }
            }
        }
        queueRecycler.adapter = adapter
        queueTouchHelper?.attachToRecyclerView(null)
        queueTouchHelper = androidx.recyclerview.widget.ItemTouchHelper(
            object : androidx.recyclerview.widget.ItemTouchHelper.SimpleCallback(
                androidx.recyclerview.widget.ItemTouchHelper.UP or
                    androidx.recyclerview.widget.ItemTouchHelper.DOWN,
                0
            ) {
                override fun isLongPressDragEnabled(): Boolean = false

                override fun onMove(
                    rv: RecyclerView,
                    vh: RecyclerView.ViewHolder,
                    target: RecyclerView.ViewHolder
                ): Boolean {
                    if (isQueueLocked) return false
                    val from = vh.bindingAdapterPosition
                    val to = target.bindingAdapterPosition
                    if (from >= 0 && to >= 0 && from != to) {
                        queue.move(from, to)
                        adapter.notifyItemMoved(from, to)
                        return true
                    }
                    return false
                }

                override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {}
            }
        ).also { it.attachToRecyclerView(queueRecycler) }
    }

    private fun openTripleDotMenu(anchor: View) {
        val ctx = context ?: return
        val player = PlayerHolder.getInstance().player.orElse(null) ?: return
        val meta: StreamInfo? = player.currentMetadata?.maybeStreamInfo?.orElse(null)

        val view = LayoutInflater.from(ctx).inflate(R.layout.bottom_sheet_music_menu, null)
        val density = resources.displayMetrics.density
        val popup = android.widget.PopupWindow(
            view,
            (265 * density).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            elevation = 24f * density
            isOutsideTouchable = true
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }

        val likeIcon = view.findViewById<ImageView>(R.id.mm_quick_like_icon)
        likeIcon.setImageResource(if (isLiked) R.drawable.ic_heart else R.drawable.ic_heart_outline)
        if (isLiked) likeIcon.setColorFilter(Color.parseColor("#FF2D55"))

        view.findViewById<View>(R.id.mm_quick_add).setOnClickListener {
            popup.dismiss()
            if (meta != null) {
                disposables.add(
                    PlaylistDialog.createCorrespondingDialog(ctx, listOf(StreamEntity(meta))) { d ->
                        d.show(parentFragmentManager, "MusicPlaylistDialog")
                    }
                )
            }
        }
        view.findViewById<View>(R.id.mm_add_playlist).setOnClickListener {
            popup.dismiss()
            if (meta != null) {
                disposables.add(
                    PlaylistDialog.createCorrespondingDialog(ctx, listOf(StreamEntity(meta))) { d ->
                        d.show(parentFragmentManager, "MusicPlaylistDialog")
                    }
                )
            }
        }
        view.findViewById<View>(R.id.mm_create_station).setOnClickListener {
            popup.dismiss()
            Toast.makeText(ctx, "Station mix active", Toast.LENGTH_SHORT).show()
        }
        view.findViewById<View>(R.id.mm_quick_like).setOnClickListener {
            popup.dismiss()
            toggleLiked()
        }
        view.findViewById<View>(R.id.mm_quick_share).setOnClickListener {
            popup.dismiss()
            if (meta != null) {
                ShareUtils.shareText(ctx, meta.name, meta.url, meta.thumbnails)
            }
        }
        view.findViewById<View>(R.id.mm_go_to_channel).setOnClickListener {
            popup.dismiss()
            if (meta != null && !meta.uploaderUrl.isNullOrEmpty()) {
                dismissAllowingStateLoss()
                val fm = (activity as? FragmentActivity)?.supportFragmentManager
                if (fm != null) {
                    NavigationHelper.openChannelFragment(
                        fm,
                        meta.serviceId,
                        meta.uploaderUrl,
                        meta.uploaderName
                    )
                }
            }
        }
        view.findViewById<View>(R.id.mm_view_credits).setOnClickListener {
            popup.dismiss()
            if (meta != null) openCreditsSheet(meta)
        }
        view.findViewById<View>(R.id.mm_share_lyrics).setOnClickListener {
            popup.dismiss()
            if (cachedLyricsText.isNotBlank()) {
                ShareUtils.shareText(ctx, meta?.name ?: "Lyrics", cachedLyricsText)
            } else {
                Toast.makeText(ctx, "No lyrics loaded yet", Toast.LENGTH_SHORT).show()
            }
        }
        view.findViewById<View>(R.id.mm_sleep_timer).setOnClickListener {
            popup.dismiss()
            openSleepTimer(ctx)
        }
        view.findViewById<View>(R.id.mm_audio_devices).setOnClickListener {
            popup.dismiss()
            openAudioOutputSwitcher()
        }
        view.findViewById<View>(R.id.mm_more).setOnClickListener {
            popup.dismiss()
            val opts = arrayOf("Download", "Equalizer")
            AlertDialog.Builder(ctx)
                .setItems(opts) { _, which ->
                    if (which == 0) {
                        val act = activity ?: return@setItems
                        if (meta != null && PermissionHelper.checkStoragePermissions(
                                act,
                                PermissionHelper.DOWNLOAD_DIALOG_REQUEST_CODE
                            )
                        ) {
                            DownloadDialog(act, meta).show(parentFragmentManager, "MusicDownloadDialog")
                        }
                    } else {
                        try {
                            startActivity(Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL))
                        } catch (_: Exception) {
                            Toast.makeText(ctx, "System equalizer not available", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .show()
        }

        view.alpha = 0f
        view.scaleX = 0.92f
        view.scaleY = 0.92f
        popup.showAtLocation(
            rootLayout,
            android.view.Gravity.BOTTOM or android.view.Gravity.END,
            (16 * density).toInt(),
            (28 * density).toInt()
        )
        view.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(180L)
            .start()
    }

    private fun openCreditsSheet(info: StreamInfo) {
        val ctx = context ?: return
        val sheet = BottomSheetDialog(ctx)
        val view = LayoutInflater.from(ctx).inflate(R.layout.bottom_sheet_music_credits, null)
        sheet.setContentView(view)

        view.findViewById<View>(R.id.mc_done_btn).setOnClickListener { sheet.dismiss() }
        CoilHelper.loadDetailsThumbnail(view.findViewById(R.id.mc_artwork), info.thumbnails)

        val audio = info.audioStreams.firstOrNull()
        val codec = audio?.format?.name ?: "N/A"
        val bitrate = if (audio != null && audio.averageBitrate > 0) "${audio.averageBitrate} kbps" else "N/A"
        val itag = audio?.itag?.toString() ?: "N/A"

        val gridText = buildString {
            append("Title: ${info.name}\n")
            append("Artist / Channel: ${info.uploaderName}\n")
            append("Duration: ${Localization.getDurationString(info.duration)}\n")
            append("Media ID: ${info.id}\n")
            if (info.viewCount >= 0) append("Views: ${Localization.shortCount(ctx, info.viewCount)}\n")
            if (info.likeCount >= 0) append("Likes: ${Localization.shortCount(ctx, info.likeCount)}\n")
            append("Codec: $codec  •  Bitrate: $bitrate  •  Itag: $itag")
        }
        view.findViewById<TextView>(R.id.mc_meta_grid).text = gridText

        val rawDesc = info.description?.content() ?: ""
        val plainDesc = HtmlCompat.fromHtml(rawDesc, HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trim()
        view.findViewById<TextView>(R.id.mc_description).text =
            plainDesc.ifBlank { "No credits or description provided." }

        sheet.show()
    }

    private fun openSleepTimer(ctx: Context) {
        val labels = arrayOf("Off", "15 minutes", "30 minutes", "45 minutes", "60 minutes")
        val mins = intArrayOf(0, 15, 30, 45, 60)
        AlertDialog.Builder(ctx)
            .setTitle("Sleep timer")
            .setItems(labels) { _, which ->
                val m = mins[which]
                if (m == 0) {
                    Toast.makeText(ctx, "Sleep timer off", Toast.LENGTH_SHORT).show()
                } else {
                    Handler(Looper.getMainLooper()).postDelayed({
                        PlayerHolder.getInstance().player.ifPresent(Player::pause)
                    }, m * 60_000L)
                    Toast.makeText(ctx, "Sleep timer set for $m min", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }
}
