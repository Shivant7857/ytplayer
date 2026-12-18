package org.schabi.newpipe.fragments

import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.BaseFragment
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.history.model.StreamHistoryEntry
import org.schabi.newpipe.database.playlist.PlaylistMetadataEntry
import org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.info_list.dialog.YouTubeStreamMenuHelper
import org.schabi.newpipe.local.history.HistoryRecordManager
import org.schabi.newpipe.local.playlist.LocalPlaylistManager
import org.schabi.newpipe.local.playlist.RemotePlaylistManager
import org.schabi.newpipe.util.Localization
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.YouTubeAuthManager
import org.schabi.newpipe.util.YouTubeSyncManager
import org.schabi.newpipe.util.external_communication.ShareUtils
import org.schabi.newpipe.util.image.CoilHelper

class ProfileFragment : BaseFragment() {

    private lateinit var historyRecycler: RecyclerView
    private lateinit var historyEmpty: TextView
    private lateinit var playlistsRecycler: RecyclerView
    private lateinit var playlistsEmpty: TextView
    private val disposables = CompositeDisposable()

    private data class PlaylistRowItem(
        val title: String,
        val subtitle: String,
        val countText: String,
        val thumbnailUrl: String?,
        val localUid: Long? = null,
        val remoteServiceId: Int? = null,
        val remoteUrl: String? = null
    )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_profile, container, false)

    override fun initViews(rootView: View, savedInstanceState: Bundle?) {
        super.initViews(rootView, savedInstanceState)

        historyRecycler = rootView.findViewById(R.id.profile_history_recycler)
        historyEmpty = rootView.findViewById(R.id.profile_history_empty)
        playlistsRecycler = rootView.findViewById(R.id.profile_playlists_recycler)
        playlistsEmpty = rootView.findViewById(R.id.profile_playlists_empty)

        historyRecycler.layoutManager =
            LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        playlistsRecycler.layoutManager = LinearLayoutManager(requireContext())

        // YouTube Connect & Sync controls
        rootView.findViewById<View>(R.id.profile_accounts_btn).setOnClickListener {
            showConnectYouTubeDialog()
        }
        rootView.findViewById<View>(R.id.profile_view_channel_skeleton).setOnClickListener {
            if (YouTubeAuthManager.isConnected(requireContext())) {
                runYouTubeSync()
            } else {
                showConnectYouTubeDialog()
            }
        }
        rootView.findViewById<View>(R.id.profile_manage_account_skeleton).setOnClickListener {
            if (YouTubeAuthManager.isConnected(requireContext())) {
                runYouTubeSync()
            } else {
                Toast.makeText(
                    requireContext(),
                    "Connect YouTube first to sync",
                    Toast.LENGTH_SHORT
                ).show()
                showConnectYouTubeDialog()
            }
        }
        refreshAuthUi()

        // Top-right icons: Bell, Search, Settings Wheel
        rootView.findViewById<View>(R.id.profile_notifications_btn).setOnClickListener {
            NavigationHelper.openFeedFragment(fm)
        }
        rootView.findViewById<View>(R.id.profile_search_btn).setOnClickListener {
            NavigationHelper.openSearchFragment(
                fm,
                ServiceHelper.getSelectedServiceId(requireContext()),
                ""
            )
        }
        rootView.findViewById<View>(R.id.profile_settings_wheel_btn).setOnClickListener {
            NavigationHelper.openSettings(requireContext())
        }

        // History header -> full History page
        rootView.findViewById<View>(R.id.profile_history_header).setOnClickListener {
            NavigationHelper.openStatisticFragment(fm)
        }

        // Library chips
        rootView.findViewById<View>(R.id.profile_lib_recent).setOnClickListener {
            loadPlaylists()
        }
        rootView.findViewById<View>(R.id.profile_lib_downloaded).setOnClickListener {
            NavigationHelper.openDownloads(requireActivity())
        }
        rootView.findViewById<View>(R.id.profile_lib_playlists).setOnClickListener {
            NavigationHelper.openBookmarksFragment(fm)
        }

        loadHistory()
        loadPlaylists()
    }

    fun refreshAuthUi() {
        val root = view ?: return
        val ctx = context ?: return
        val info = YouTubeAuthManager.getProfileInfo(ctx)
        root.findViewById<TextView>(R.id.profile_name_text)?.text = info.name
        root.findViewById<TextView>(R.id.profile_handle_text)?.text = info.email
        val avatarView = root.findViewById<ImageView>(R.id.profile_avatar_skeleton)
        if (!info.avatarUrl.isNullOrEmpty() && avatarView != null) {
            CoilHelper.loadAvatar(avatarView, info.avatarUrl)
        }
        val connectBtn = root.findViewById<TextView>(R.id.profile_view_channel_skeleton)
        val syncBtn = root.findViewById<TextView>(R.id.profile_manage_account_skeleton)
        if (info.isConnected) {
            connectBtn?.text = "Sync YouTube"
            syncBtn?.text = "Account Connected"
        } else {
            connectBtn?.text = "Connect YouTube"
            syncBtn?.text = "Sync YouTube"
        }
    }

    private fun showConnectYouTubeDialog() {
        val ctx = requireContext()
        val isConnected = YouTubeAuthManager.isConnected(ctx)
        if (!isConnected) {
            try {
                YouTubeAuthManager.startBrowserLogin(ctx, YouTubeAuthManager.getClientId(ctx))
            } catch (e: Exception) {
                Toast.makeText(ctx, "Browser error: ${e.message}", Toast.LENGTH_LONG).show()
            }
            return
        }

        val info = YouTubeAuthManager.getProfileInfo(ctx)
        AlertDialog.Builder(ctx)
            .setTitle("YouTube Account")
            .setMessage("Connected as ${info.name}\n${info.email}")
            .setPositiveButton("Switch Account") { _, _ ->
                try {
                    YouTubeAuthManager.startBrowserLogin(ctx, YouTubeAuthManager.getClientId(ctx))
                } catch (e: Exception) {
                    Toast.makeText(ctx, "Browser error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
            .setNeutralButton("Disconnect") { _, _ ->
                YouTubeAuthManager.disconnect(ctx)
                refreshAuthUi()
                Toast.makeText(ctx, "Disconnected", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun runYouTubeSync() {
        val ctx = requireContext()
        Toast.makeText(ctx, "Syncing YouTube subscriptions & playlists...", Toast.LENGTH_SHORT).show()
        disposables.add(
            YouTubeSyncManager.syncYouTubeToLocal(ctx)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ res ->
                    Toast.makeText(
                        ctx,
                        "Synced ${res.channelsSynced} channels & ${res.playlistsSynced} playlists!",
                        Toast.LENGTH_LONG
                    ).show()
                    loadPlaylists()
                }, { err ->
                    Toast.makeText(
                        ctx,
                        "Sync failed: ${err.message}",
                        Toast.LENGTH_LONG
                    ).show()
                })
        )
    }

    private fun loadHistory() {
        val ctx = requireContext().applicationContext
        disposables.add(
            HistoryRecordManager(ctx)
                .getStreamHistorySortedById()
                .firstOrError()
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ entries ->
                    if (entries.isEmpty()) {
                        historyRecycler.visibility = View.GONE
                        historyEmpty.visibility = View.VISIBLE
                    } else {
                        historyRecycler.visibility = View.VISIBLE
                        historyEmpty.visibility = View.GONE
                        historyRecycler.adapter = HistoryCarouselAdapter(entries.take(15))
                    }
                }, {
                    historyRecycler.visibility = View.GONE
                    historyEmpty.visibility = View.VISIBLE
                })
        )
    }

    private fun loadPlaylists() {
        val ctx = requireContext().applicationContext
        val db = NewPipeDatabase.getInstance(ctx)

        val localSingle: Single<MutableList<PlaylistMetadataEntry>> = LocalPlaylistManager(db)
            .getPlaylists()
            .firstOrError()
            .onErrorReturnItem(mutableListOf())

        val remoteSingle: Single<MutableList<PlaylistRemoteEntity>> = RemotePlaylistManager(db)
            .playlists
            .firstOrError()
            .onErrorReturnItem(mutableListOf())

        disposables.add(
            Single.zip(
                localSingle.subscribeOn(Schedulers.io()),
                remoteSingle.subscribeOn(Schedulers.io())
            ) { localList, remoteList ->
                val rows = mutableListOf<PlaylistRowItem>()
                for (local in localList) {
                    rows.add(
                        PlaylistRowItem(
                            title = local.orderingName ?: "Playlist",
                            subtitle = "Local Playlist",
                            countText = "${local.streamCount} videos",
                            thumbnailUrl = local.thumbnailUrl,
                            localUid = local.uid
                        )
                    )
                }
                for (remote in remoteList) {
                    val count = remote.streamCount ?: 0L
                    rows.add(
                        PlaylistRowItem(
                            title = remote.orderingName ?: "Playlist",
                            subtitle = remote.uploader ?: "Bookmarked Playlist",
                            countText = "$count videos",
                            thumbnailUrl = remote.thumbnailUrl,
                            remoteServiceId = remote.serviceId,
                            remoteUrl = remote.url
                        )
                    )
                }
                rows
            }
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ rows ->
                    if (rows.isEmpty()) {
                        playlistsRecycler.visibility = View.GONE
                        playlistsEmpty.visibility = View.VISIBLE
                    } else {
                        playlistsRecycler.visibility = View.VISIBLE
                        playlistsEmpty.visibility = View.GONE
                        playlistsRecycler.adapter = PlaylistsAdapter(rows)
                    }
                }, {
                    playlistsRecycler.visibility = View.GONE
                    playlistsEmpty.visibility = View.VISIBLE
                })
        )
    }

    private fun showSettingsWheelSheet() {
        val ctx = requireContext()
        val dialog = BottomSheetDialog(ctx)
        val view = LayoutInflater.from(ctx).inflate(R.layout.dialog_yt_profile_settings, null)

        view.findViewById<View>(R.id.wheel_settings).setOnClickListener {
            dialog.dismiss()
            NavigationHelper.openSettings(ctx)
        }
        view.findViewById<View>(R.id.wheel_donate).setOnClickListener {
            dialog.dismiss()
            ShareUtils.openUrlInBrowser(ctx, getString(R.string.donation_url))
        }
        view.findViewById<View>(R.id.wheel_about).setOnClickListener {
            dialog.dismiss()
            NavigationHelper.openAbout(ctx)
        }

        val servicesContainer = view.findViewById<LinearLayout>(R.id.wheel_services_container)
        populateWheelServices(servicesContainer, dialog)

        dialog.setContentView(view)
        dialog.show()
    }

    private fun populateWheelServices(container: LinearLayout, dialog: BottomSheetDialog) {
        container.removeAllViews()
        val ctx = requireContext()
        val selectedId = ServiceHelper.getSelectedServiceId(ctx)
        val density = resources.displayMetrics.density
        val heightPx = (50 * density).toInt()
        val padPx = (16 * density).toInt()
        val iconPx = (22 * density).toInt()

        val services = ServiceList.all()
        for (i in services.indices) {
            val service = services[i]
            val isSelected = service.serviceId == selectedId

            val row = LinearLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    heightPx
                )
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(padPx, 0, padPx, 0)
                isClickable = true
                isFocusable = true
            }

            val icon = ImageView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(iconPx, iconPx).apply {
                    marginEnd = padPx
                }
                setImageResource(ServiceHelper.getIcon(service.serviceId))
                setColorFilter(
                    if (isSelected) {
                        ContextCompat.getColor(ctx, R.color.yt_red_accent)
                    } else {
                        org.schabi.newpipe.util.ThemeHelper.resolveColorFromAttr(ctx, R.attr.yt_text_primary)
                    }
                )
            }
            row.addView(icon)

            val name = TextView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                text = service.serviceInfo.name
                textSize = 15f
                setTextColor(
                    org.schabi.newpipe.util.ThemeHelper.resolveColorFromAttr(ctx, R.attr.yt_text_primary)
                )
                if (isSelected) setTypeface(null, Typeface.BOLD)
            }
            row.addView(name)

            if (isSelected) {
                val activeBadge = TextView(ctx).apply {
                    text = "Active"
                    textSize = 11f
                    setTextColor(
                        org.schabi.newpipe.util.ThemeHelper.resolveColorFromAttr(
                            ctx,
                            R.attr.yt_chip_active_text
                        )
                    )
                    setBackgroundResource(R.drawable.yt_chip_active_bg)
                    setPadding(
                        (8 * density).toInt(),
                        (2 * density).toInt(),
                        (8 * density).toInt(),
                        (2 * density).toInt()
                    )
                }
                row.addView(activeBadge)
            }

            row.setOnClickListener {
                ServiceHelper.setSelectedServiceId(ctx, service.serviceId)
                dialog.dismiss()
                (activity as? MainActivity)?.onServiceSwitched()
            }

            container.addView(row)

            if (i < services.size - 1) {
                val divider = View(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        (1 * density).toInt()
                    )
                    setBackgroundColor(0xFF333333.toInt())
                }
                container.addView(divider)
            }
        }
    }

    override fun onDestroyView() {
        disposables.clear()
        super.onDestroyView()
    }

    private inner class HistoryCarouselAdapter(
        private val items: List<StreamHistoryEntry>
    ) : RecyclerView.Adapter<HistoryCarouselAdapter.VH>() {

        inner class VH(view: View) : RecyclerView.ViewHolder(view) {
            val thumb: ImageView = view.findViewById(R.id.history_item_thumb)
            val duration: TextView = view.findViewById(R.id.history_item_duration)
            val title: TextView = view.findViewById(R.id.history_item_title)
            val channel: TextView = view.findViewById(R.id.history_item_channel)
            val more: View = view.findViewById(R.id.history_item_more)
            val bgMusic: View? = view.findViewById(R.id.history_item_bg_music)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_yt_profile_history, parent, false)
            return VH(v)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val entity = items[position].streamEntity
            val infoItem = entity.toStreamInfoItem()
            holder.title.text = entity.title
            holder.channel.text = entity.uploader
            if (entity.duration > 0) {
                holder.duration.visibility = View.VISIBLE
                holder.duration.text = Localization.getDurationString(entity.duration)
            } else {
                holder.duration.visibility = View.GONE
            }
            CoilHelper.loadThumbnail(holder.thumb, entity.thumbnailUrl)
            YouTubeStreamMenuHelper.bindBgMusicButton(holder.bgMusic, infoItem)

            holder.itemView.setOnClickListener {
                NavigationHelper.openVideoDetailFragment(
                    requireContext(),
                    fm,
                    entity.serviceId,
                    entity.url,
                    entity.title,
                    null,
                    false
                )
            }
            holder.more.setOnClickListener { v ->
                YouTubeStreamMenuHelper.setLastAnchorView(v)
                YouTubeStreamMenuHelper.showMenu(
                    fragment = this@ProfileFragment,
                    item = infoItem,
                    isSubscriptionsPage = false
                )
            }
        }
    }

    private inner class PlaylistsAdapter(
        private val items: List<PlaylistRowItem>
    ) : RecyclerView.Adapter<PlaylistsAdapter.VH>() {

        inner class VH(view: View) : RecyclerView.ViewHolder(view) {
            val thumb: ImageView = view.findViewById(R.id.playlist_item_thumb)
            val count: TextView = view.findViewById(R.id.playlist_item_count)
            val title: TextView = view.findViewById(R.id.playlist_item_title)
            val subtitle: TextView = view.findViewById(R.id.playlist_item_subtitle)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_yt_profile_playlist, parent, false)
            return VH(v)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val row = items[position]
            holder.title.text = row.title
            holder.subtitle.text = row.subtitle
            holder.count.text = row.countText
            CoilHelper.loadThumbnail(holder.thumb, row.thumbnailUrl)

            holder.itemView.setOnClickListener {
                if (row.localUid != null) {
                    NavigationHelper.openLocalPlaylistFragment(fm, row.localUid, row.title)
                } else if (row.remoteServiceId != null && row.remoteUrl != null) {
                    NavigationHelper.openPlaylistFragment(
                        fm,
                        row.remoteServiceId,
                        row.remoteUrl,
                        row.title
                    )
                }
            }
        }
    }
}
