package org.schabi.newpipe.fragments.list.channel

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.evernote.android.state.State
import com.evernote.android.state.StateSaver
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentChannelHomeBinding
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.info_list.dialog.YouTubeStreamMenuHelper
import org.schabi.newpipe.local.history.HistoryRecordManager
import org.schabi.newpipe.util.ExtractorHelper
import org.schabi.newpipe.util.Localization
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.image.CoilHelper

class ChannelHomeFragment : Fragment() {

    @State
    @JvmField
    var serviceId: Int = -1

    @State
    @JvmField
    var channelName: String = ""

    @State
    @JvmField
    var videosTabHandler: ListLinkHandler? = null

    @State
    @JvmField
    var playlistsTabHandler: ListLinkHandler? = null

    private var binding: FragmentChannelHomeBinding? = null
    private val disposables = CompositeDisposable()
    private var historyRecordManager: HistoryRecordManager? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        StateSaver.restoreInstanceState(this, savedInstanceState)
        context?.let { historyRecordManager = HistoryRecordManager(it) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        StateSaver.saveInstanceState(this, outState)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val b = FragmentChannelHomeBinding.inflate(inflater, container, false)
        binding = b
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = binding ?: return

        b.ytHomeForYouRecycler.layoutManager =
            LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)

        val switchToVideosLatest = View.OnClickListener {
            (parentFragment as? ChannelFragment)?.openVideosTab(0)
        }
        val switchToVideosPopular = View.OnClickListener {
            (parentFragment as? ChannelFragment)?.openVideosTab(1)
        }
        b.ytHomeVideosHeader.setOnClickListener(switchToVideosLatest)
        b.ytHomeVideosExpand.setOnClickListener(switchToVideosLatest)
        b.ytHomePopularHeader.setOnClickListener(switchToVideosPopular)
        b.ytHomePopularExpand.setOnClickListener(switchToVideosPopular)

        loadHomeData()
    }

    private fun loadHomeData() {
        val vHandler = videosTabHandler
        val pHandler = playlistsTabHandler

        if (vHandler != null) {
            disposables.add(
                ExtractorHelper.getChannelTab(serviceId, vHandler, false)
                    .subscribeOn(Schedulers.io())
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe({ tabInfo ->
                        val streams = tabInfo.relatedItems.filterIsInstance<StreamInfoItem>()
                        bindVideosSections(streams)
                    }, {
                        binding?.ytHomeLoading?.visibility = View.GONE
                    })
            )
        }

        if (pHandler != null) {
            disposables.add(
                ExtractorHelper.getChannelTab(serviceId, pHandler, false)
                    .subscribeOn(Schedulers.io())
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe({ tabInfo ->
                        val playlists = tabInfo.relatedItems.filterIsInstance<PlaylistInfoItem>()
                        val firstPlaylist = playlists.firstOrNull()
                        if (firstPlaylist != null) {
                            loadPlaylistShelf(firstPlaylist)
                        }
                    }, {
                        // Ignore playlist shelf errors silently
                    })
            )
        }

        if (vHandler == null && pHandler == null) {
            binding?.ytHomeLoading?.visibility = View.GONE
        }
    }

    private fun bindVideosSections(streams: List<StreamInfoItem>) {
        val b = binding ?: return
        b.ytHomeLoading.visibility = View.GONE
        if (streams.isEmpty()) return

        // For you: horizontal carousel of up to 8 videos
        val forYouList = streams.take(8)
        b.ytHomeForYouSection.visibility = View.VISIBLE
        b.ytHomeForYouRecycler.adapter = ForYouAdapter(forYouList)

        // Videos: top 4 latest videos
        val latestList = streams.take(4)
        b.ytHomeVideosSection.visibility = View.VISIBLE
        populateVideoRows(b.ytHomeVideosContainer, latestList)

        // Popular videos: top 4 sorted by viewCount descending
        val popularList = streams
            .filter { it.viewCount >= 0 }
            .sortedByDescending { it.viewCount }
            .take(4)
        if (popularList.isNotEmpty()) {
            b.ytHomePopularSection.visibility = View.VISIBLE
            populateVideoRows(b.ytHomePopularContainer, popularList)
        }
    }

    private fun loadPlaylistShelf(playlist: PlaylistInfoItem) {
        disposables.add(
            ExtractorHelper.getPlaylistInfo(serviceId, playlist.url, false)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ info ->
                    val b = binding ?: return@subscribe
                    val streams = info.relatedItems.filterIsInstance<StreamInfoItem>().take(4)
                    if (streams.isEmpty()) return@subscribe
                    b.ytHomePlaylistSection.visibility = View.VISIBLE
                    b.ytHomePlaylistTitle.text = playlist.name
                    b.ytHomePlaylistHeader.setOnClickListener {
                        NavigationHelper.openPlaylistFragment(
                            parentFragmentManager,
                            serviceId,
                            playlist.url,
                            playlist.name
                        )
                    }
                    populateVideoRows(b.ytHomePlaylistContainer, streams)
                }, {
                    // Ignore silently
                })
        )
    }

    private fun populateVideoRows(container: LinearLayout, items: List<StreamInfoItem>) {
        val inflater = LayoutInflater.from(requireContext())
        container.removeAllViews()
        for (item in items) {
            val row = inflater.inflate(R.layout.item_yt_channel_video, container, false)
            bindVideoItemView(
                item = item,
                root = row,
                thumb = row.findViewById(R.id.yt_row_thumbnail),
                duration = row.findViewById(R.id.yt_row_duration),
                progress = row.findViewById(R.id.yt_row_progress),
                title = row.findViewById(R.id.yt_row_title),
                meta = row.findViewById(R.id.yt_row_meta),
                moreBtn = row.findViewById(R.id.yt_row_more),
                showPlayIconInMeta = false
            )
            container.addView(row)
        }
    }

    private fun bindVideoItemView(
        item: StreamInfoItem,
        root: View,
        thumb: ImageView,
        duration: TextView,
        progress: ProgressBar,
        title: TextView,
        meta: TextView,
        moreBtn: ImageButton,
        showPlayIconInMeta: Boolean
    ) {
        title.text = item.name
        CoilHelper.loadThumbnail(thumb, item.thumbnails)

        if (item.duration > 0) {
            duration.text = Localization.getDurationString(item.duration)
            duration.visibility = View.VISIBLE
        } else {
            duration.visibility = View.GONE
        }

        val ctx = context ?: return
        val views = if (item.viewCount >= 0) {
            Localization.shortViewCount(ctx, item.viewCount)
                .replace(" views", "")
                .replace(" view", "")
                .trim()
        } else {
            ""
        }
        val date = item.textualUploadDate?.takeIf { it.isNotBlank() } ?: ""
        val metaText = when {
            views.isNotEmpty() && date.isNotEmpty() -> {
                if (showPlayIconInMeta) "$views  $date" else "$views • $date"
            }

            views.isNotEmpty() -> views

            else -> date
        }
        meta.text = if (showPlayIconInMeta && metaText.isNotEmpty()) "▷ $metaText" else metaText

        // Load watch progress if available
        progress.visibility = View.GONE
        val mgr = historyRecordManager
        if (mgr != null && item.duration > 0) {
            disposables.add(
                mgr.loadStreamState(item)
                    .subscribeOn(Schedulers.io())
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe({ state ->
                        if (state.progressMillis > 0) {
                            val pct = ((state.progressMillis / 1000.0) / item.duration * 100.0)
                                .toInt()
                                .coerceIn(1, 100)
                            progress.progress = pct
                            progress.visibility = View.VISIBLE
                        }
                    }, { })
            )
        }

        root.setOnClickListener {
            NavigationHelper.openVideoDetailFragment(
                requireContext(),
                parentFragmentManager,
                item.serviceId,
                item.url,
                item.name,
                null,
                false
            )
        }

        moreBtn.setOnClickListener { anchor ->
            YouTubeStreamMenuHelper.setLastAnchorView(anchor)
            YouTubeStreamMenuHelper.showMenu(this, item)
        }
    }

    private inner class ForYouAdapter(
        private val items: List<StreamInfoItem>
    ) : RecyclerView.Adapter<ForYouAdapter.VH>() {

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val thumb: ImageView = v.findViewById(R.id.yt_card_thumbnail)
            val duration: TextView = v.findViewById(R.id.yt_card_duration)
            val progress: ProgressBar = v.findViewById(R.id.yt_card_progress)
            val title: TextView = v.findViewById(R.id.yt_card_title)
            val meta: TextView = v.findViewById(R.id.yt_card_meta)
            val more: ImageButton = v.findViewById(R.id.yt_card_more)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_yt_channel_home_card, parent, false)
            return VH(v)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            bindVideoItemView(
                item = items[position],
                root = holder.itemView,
                thumb = holder.thumb,
                duration = holder.duration,
                progress = holder.progress,
                title = holder.title,
                meta = holder.meta,
                moreBtn = holder.more,
                showPlayIconInMeta = true
            )
        }

        override fun getItemCount(): Int = items.size
    }

    override fun onDestroyView() {
        super.onDestroyView()
        disposables.clear()
        binding = null
    }

    companion object {
        fun getInstance(
            serviceId: Int,
            channelName: String,
            videosTabHandler: ListLinkHandler?,
            playlistsTabHandler: ListLinkHandler?
        ): ChannelHomeFragment {
            return ChannelHomeFragment().apply {
                this.serviceId = serviceId
                this.channelName = channelName
                this.videosTabHandler = videosTabHandler
                this.playlistsTabHandler = playlistsTabHandler
            }
        }
    }
}
