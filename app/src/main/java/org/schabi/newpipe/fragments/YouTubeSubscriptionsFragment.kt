package org.schabi.newpipe.fragments

import android.content.Context
import android.graphics.Typeface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.time.OffsetDateTime
import org.schabi.newpipe.BaseFragment
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.stream.StreamWithState
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.info_list.InfoListAdapter
import org.schabi.newpipe.info_list.ItemViewMode
import org.schabi.newpipe.info_list.dialog.YouTubeStreamMenuHelper
import org.schabi.newpipe.local.feed.FeedDatabaseManager
import org.schabi.newpipe.local.feed.service.SmartFeedSyncManager
import org.schabi.newpipe.local.subscription.SubscriptionManager
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.OnClickGesture
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.StreamTypeUtil
import org.schabi.newpipe.util.ThemeHelper
import org.schabi.newpipe.util.image.CoilHelper

class YouTubeSubscriptionsFragment : BaseFragment() {

    private enum class SubFilter { ALL, TODAY, VIDEOS, LIVE, UNWATCHED }

    private data class ChannelCursor(
        val sub: SubscriptionEntity,
        var tabHandler: ListLinkHandler? = null,
        var nextPage: Page? = null,
        var initialized: Boolean = false,
        var exhausted: Boolean = false
    )

    private lateinit var channelsRecycler: RecyclerView
    private lateinit var feedRecycler: RecyclerView
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var emptyText: TextView
    private lateinit var infoListAdapter: InfoListAdapter
    private lateinit var allChannelsBtn: TextView

    private val disposables = CompositeDisposable()
    private var paginationDisposable: Disposable? = null
    private var channelFetchDisposable: Disposable? = null
    private var syncObserverDisposable: Disposable? = null

    private val hiddenUrls = HashSet<String>()
    private var subscriptionsList: List<SubscriptionEntity> = emptyList()
    private var allStreams: List<StreamWithState> = emptyList()
    private var selectedSubscription: SubscriptionEntity? = null
    private var currentFilter: SubFilter = SubFilter.ALL

    // Displayed items & deduplication for infinite scroll
    private val displayedItems = mutableListOf<StreamInfoItem>()
    private val displayedUrls = HashSet<String>()
    private var isLoadingMore = false
    private var hasMoreItems = true
    private var currentViewMode: ItemViewMode? = null
    private var currentSpanCount = 1

    // Single-channel live pagination state
    private var selectedChannelTabHandler: ListLinkHandler? = null
    private var selectedChannelNextPage: Page? = null
    private var selectedChannelLiveItems: List<StreamInfoItem> = emptyList()

    // "All" mode round-robin channel pagination cursors
    private val allModeCursors = mutableListOf<ChannelCursor>()
    private var allModeCursorIndex = 0

    private lateinit var visitChannelBtn: View
    private lateinit var chipAll: TextView
    private lateinit var chipToday: TextView
    private lateinit var chipVideos: TextView
    private lateinit var chipLive: TextView
    private lateinit var chipUnwatched: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(true)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_yt_subscriptions, container, false)

    override fun initViews(rootView: View, savedInstanceState: Bundle?) {
        super.initViews(rootView, savedInstanceState)
        channelsRecycler = rootView.findViewById(R.id.sub_channels_recycler)
        feedRecycler = rootView.findViewById(R.id.sub_feed_recycler)
        swipeRefresh = rootView.findViewById(R.id.sub_feed_swipe_refresh)
        emptyText = rootView.findViewById(R.id.sub_empty_text)
        visitChannelBtn = rootView.findViewById(R.id.sub_visit_channel_btn)
        allChannelsBtn = rootView.findViewById(R.id.sub_channels_all_btn)

        chipAll = rootView.findViewById(R.id.sub_chip_all)
        chipToday = rootView.findViewById(R.id.sub_chip_today)
        chipVideos = rootView.findViewById(R.id.sub_chip_videos)
        chipLive = rootView.findViewById(R.id.sub_chip_live)
        chipUnwatched = rootView.findViewById(R.id.sub_chip_unwatched)

        allChannelsBtn.setOnClickListener {
            if (selectedSubscription != null) {
                clearChannelSelection()
            } else {
                NavigationHelper.openSubscriptionFragment(fm)
            }
        }

        visitChannelBtn.setOnClickListener {
            val sub = selectedSubscription ?: return@setOnClickListener
            NavigationHelper.openChannelFragment(fm, sub.serviceId, sub.url, sub.name ?: "")
        }

        channelsRecycler.layoutManager =
            LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)

        infoListAdapter = InfoListAdapter(requireContext())
        infoListAdapter.setOnStreamSelectedListener(object : OnClickGesture<StreamInfoItem> {
            override fun selected(selectedItem: StreamInfoItem) {
                NavigationHelper.openVideoDetailFragment(
                    requireContext(),
                    fm,
                    selectedItem.serviceId,
                    selectedItem.url,
                    selectedItem.name,
                    null,
                    false
                )
            }

            override fun held(selectedItem: StreamInfoItem) {
                YouTubeStreamMenuHelper.showMenu(
                    fragment = this@YouTubeSubscriptionsFragment,
                    item = selectedItem,
                    isSubscriptionsPage = true,
                    onSubscriptionChanged = { loadData() },
                    onHide = {
                        selectedItem.url?.let { hiddenUrls.add(it) }
                        applyFilter()
                    }
                )
            }
        })

        feedRecycler.setHasFixedSize(true)
        feedRecycler.setItemViewCacheSize(20)
        feedRecycler.adapter = infoListAdapter
        applyItemViewMode(requireContext())
        feedRecycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                val scrolling = newState != RecyclerView.SCROLL_STATE_IDLE
                (activity as? org.schabi.newpipe.MainActivity)?.onFeedScrollStateChanged(scrolling)
            }

            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0) return
                val layoutManager = rv.layoutManager as? LinearLayoutManager ?: return
                val lastVisible = layoutManager.findLastVisibleItemPosition()
                val totalCount = infoListAdapter.itemCount
                if (!isLoadingMore && hasMoreItems && totalCount > 0 &&
                    lastVisible >= totalCount - 6
                ) {
                    loadMoreVideos()
                }
            }
        })

        setupChips()
        swipeRefresh.setOnRefreshListener {
            val ctx = context?.applicationContext ?: return@setOnRefreshListener
            disposables.add(
                SmartFeedSyncManager.pingNextBatch(ctx, batchSize = 8)
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe({
                        loadData()
                    }, {
                        loadData()
                    })
            )
        }

        syncObserverDisposable = SmartFeedSyncManager.observeNewVideos()
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ newCount ->
                if (newCount > 0 && isAdded) {
                    reloadDbStreamsSilently()
                }
            }, {})

        updateSelectionUi()
        loadData()
    }

    override fun onResume() {
        super.onResume()
        context?.let { ctx ->
            applyItemViewMode(ctx)
            SmartFeedSyncManager.startForegroundPings(ctx)
        }
    }

    private fun applyItemViewMode(ctx: Context) {
        val mode = ThemeHelper.getItemViewMode(ctx)
        val spanCount = if (mode == ItemViewMode.GRID) {
            ThemeHelper.getGridSpanCountStreams(ctx)
        } else {
            1
        }
        if (mode == currentViewMode && spanCount == currentSpanCount) {
            return
        }
        currentViewMode = mode
        currentSpanCount = spanCount
        feedRecycler.layoutManager = if (mode == ItemViewMode.GRID) {
            GridLayoutManager(ctx, spanCount).apply {
                this.spanSizeLookup = infoListAdapter.getSpanSizeLookup(spanCount)
            }
        } else {
            LinearLayoutManager(ctx)
        }
        infoListAdapter.setItemViewMode(mode)
        infoListAdapter.notifyDataSetChanged()
    }

    private fun clearChannelSelection() {
        selectedSubscription = null
        selectedChannelLiveItems = emptyList()
        selectedChannelTabHandler = null
        selectedChannelNextPage = null
        channelFetchDisposable?.dispose()
        updateSelectionUi()
        channelsRecycler.adapter?.notifyDataSetChanged()
        applyFilter()
    }

    private fun updateSelectionUi() {
        val isAll = selectedSubscription == null
        visitChannelBtn.visibility = if (isAll) View.GONE else View.VISIBLE
        allChannelsBtn.setTextColor(
            if (isAll) {
                0xFF3EA6FF.toInt()
            } else {
                ThemeHelper.resolveColorFromAttr(requireContext(), R.attr.yt_text_secondary)
            }
        )
        allChannelsBtn.setTypeface(null, if (isAll) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun setupChips() {
        val chipMap = listOf(
            chipAll to SubFilter.ALL,
            chipToday to SubFilter.TODAY,
            chipVideos to SubFilter.VIDEOS,
            chipLive to SubFilter.LIVE,
            chipUnwatched to SubFilter.UNWATCHED
        )
        for ((chipView, filter) in chipMap) {
            chipView.setOnClickListener {
                currentFilter = filter
                if (filter == SubFilter.ALL && selectedSubscription != null) {
                    selectedSubscription = null
                    selectedChannelLiveItems = emptyList()
                    selectedChannelTabHandler = null
                    selectedChannelNextPage = null
                    channelFetchDisposable?.dispose()
                    updateSelectionUi()
                    channelsRecycler.adapter?.notifyDataSetChanged()
                }
                val primaryText = ThemeHelper.resolveColorFromAttr(
                    requireContext(),
                    R.attr.yt_text_primary
                )
                val activeText = ThemeHelper.resolveColorFromAttr(
                    requireContext(),
                    R.attr.yt_chip_active_text
                )
                for ((c, _) in chipMap) {
                    c.setBackgroundResource(R.drawable.yt_chip_inactive_bg)
                    c.setTextColor(primaryText)
                    c.setTypeface(null, Typeface.NORMAL)
                }
                chipView.setBackgroundResource(R.drawable.yt_chip_active_bg)
                chipView.setTextColor(activeText)
                chipView.setTypeface(null, Typeface.BOLD)
                applyFilter()
            }
        }
    }

    private fun loadData() {
        val ctx = requireContext().applicationContext
        disposables.clear()

        disposables.add(
            SubscriptionManager(ctx)
                .getSubscriptions(FeedGroupEntity.GROUP_ALL_ID, "", false)
                .firstOrError()
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ subs ->
                    subscriptionsList = subs
                    resetAllModeCursors(subs)
                    channelsRecycler.adapter = ChannelStripAdapter(subs)
                }, { })
        )

        disposables.add(
            FeedDatabaseManager(ctx)
                .getStreams(FeedGroupEntity.GROUP_ALL_ID, true, true, false)
                .defaultIfEmpty(emptyList())
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ streams ->
                    swipeRefresh.isRefreshing = false
                    allStreams = streams
                    applyFilter()
                }, {
                    swipeRefresh.isRefreshing = false
                    emptyText.visibility = View.VISIBLE
                })
        )
    }

    private fun reloadDbStreamsSilently() {
        val ctx = context?.applicationContext ?: return
        disposables.add(
            FeedDatabaseManager(ctx)
                .getStreams(FeedGroupEntity.GROUP_ALL_ID, true, true, false)
                .defaultIfEmpty(emptyList())
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ streams ->
                    allStreams = streams
                    if (selectedSubscription == null) {
                        val lm = feedRecycler.layoutManager as? LinearLayoutManager
                        val firstVisible = lm?.findFirstVisibleItemPosition() ?: 0
                        if (firstVisible <= 2) {
                            applyFilter()
                        }
                    }
                }, { })
        )
    }

    private fun resetAllModeCursors(subs: List<SubscriptionEntity>) {
        allModeCursors.clear()
        subs.forEach { allModeCursors.add(ChannelCursor(it)) }
        allModeCursorIndex = 0
    }

    private fun itemTimestamp(item: StreamInfoItem): Long {
        return item.uploadDate?.offsetDateTime()?.toEpochSecond() ?: Long.MIN_VALUE
    }

    private fun matchesCurrentFilter(item: StreamInfoItem, nowMinus24h: OffsetDateTime, unwatchedCheck: Boolean): Boolean {
        val url = item.url ?: return false
        if (hiddenUrls.contains(url)) return false
        return when (currentFilter) {
            SubFilter.ALL -> true
            SubFilter.TODAY -> item.uploadDate?.offsetDateTime()?.isAfter(nowMinus24h) == true
            SubFilter.VIDEOS -> !StreamTypeUtil.isLiveStream(item.streamType)
            SubFilter.LIVE -> StreamTypeUtil.isLiveStream(item.streamType)
            SubFilter.UNWATCHED -> unwatchedCheck
        }
    }

    private fun applyFilter() {
        paginationDisposable?.dispose()
        isLoadingMore = false
        hasMoreItems = true
        infoListAdapter.showFooter(false)

        val nowMinus24h = OffsetDateTime.now().minusHours(24)

        // Strict newest-first sort for DB streams
        val dbFiltered = allStreams.asSequence()
            .filter { !hiddenUrls.contains(it.stream.url) }
            .filter { sws ->
                selectedSubscription == null ||
                    sws.stream.uploader.equals(selectedSubscription?.name, ignoreCase = true)
            }
            .filter { sws ->
                when (currentFilter) {
                    SubFilter.ALL -> true
                    SubFilter.TODAY -> sws.stream.uploadDate?.isAfter(nowMinus24h) == true
                    SubFilter.VIDEOS -> !StreamTypeUtil.isLiveStream(sws.stream.streamType)
                    SubFilter.LIVE -> StreamTypeUtil.isLiveStream(sws.stream.streamType)
                    SubFilter.UNWATCHED -> (sws.stateProgressMillis ?: 0L) <= 0L
                }
            }
            .sortedByDescending { it.stream.uploadDate?.toEpochSecond() ?: Long.MIN_VALUE }
            .map { it.stream.toStreamInfoItem() }
            .toList()

        val combined = if (selectedSubscription != null && selectedChannelLiveItems.isNotEmpty()) {
            val merged = LinkedHashMap<String, StreamInfoItem>()
            for (item in selectedChannelLiveItems) {
                val url = item.url ?: continue
                if (matchesCurrentFilter(item, nowMinus24h, true)) {
                    merged[url] = item
                }
            }
            for (item in dbFiltered) {
                val url = item.url ?: continue
                if (!merged.containsKey(url)) {
                    merged[url] = item
                }
            }
            merged.values.toList()
        } else {
            dbFiltered
        }

        displayedItems.clear()
        displayedUrls.clear()
        for (item in combined) {
            val u = item.url ?: continue
            if (displayedUrls.add(u)) {
                displayedItems.add(item)
            }
        }

        infoListAdapter.clearStreamItemList()
        infoListAdapter.addInfoItemList(displayedItems)
        emptyText.visibility = if (displayedItems.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun fetchSelectedChannelInitial(sub: SubscriptionEntity) {
        channelFetchDisposable?.dispose()
        selectedChannelLiveItems = emptyList()
        selectedChannelTabHandler = null
        selectedChannelNextPage = null
        hasMoreItems = true

        channelFetchDisposable = Single.fromCallable {
            val service = NewPipe.getService(sub.serviceId)
            val channelInfo = ChannelInfo.getInfo(service, sub.url)
            val videosTab = channelInfo.tabs.firstOrNull { tab ->
                tab.contentFilters.contains(ChannelTabs.VIDEOS) ||
                    tab.id.equals(ChannelTabs.VIDEOS, ignoreCase = true)
            } ?: channelInfo.tabs.firstOrNull()
            if (videosTab == null) {
                Triple<ListLinkHandler?, Page?, List<StreamInfoItem>>(null, null, emptyList())
            } else {
                val tabInfo = ChannelTabInfo.getInfo(service, videosTab)
                // YouTube's Videos tab is already ordered newest-first; keep native order
                // so items with null uploadDate are never pushed below 1-month-old DB items.
                val items = tabInfo.relatedItems.filterIsInstance<StreamInfoItem>()
                Triple(videosTab, tabInfo.nextPage, items)
            }
        }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ (tabHandler, nextPage, liveItems) ->
                if (selectedSubscription?.url != sub.url) return@subscribe
                selectedChannelTabHandler = tabHandler
                selectedChannelNextPage = nextPage
                selectedChannelLiveItems = liveItems
                applyFilter()
                hasMoreItems = (nextPage != null)
            }, { })
    }

    private fun loadMoreVideos() {
        val selected = selectedSubscription
        if (selected != null) {
            loadMoreForSelectedChannel(selected)
        } else {
            loadMoreForAllSubscriptions()
        }
    }

    private fun loadMoreForSelectedChannel(sub: SubscriptionEntity) {
        if (channelFetchDisposable?.isDisposed == false) {
            // Initial channel tab fetch is still in flight; don't mark exhausted
            return
        }
        val tabHandler = selectedChannelTabHandler
        val nextPage = selectedChannelNextPage
        if (tabHandler == null) {
            fetchSelectedChannelInitial(sub)
            return
        }
        if (nextPage == null) {
            hasMoreItems = false
            return
        }

        isLoadingMore = true
        infoListAdapter.showFooter(true)
        val nowMinus24h = OffsetDateTime.now().minusHours(24)

        paginationDisposable?.dispose()
        paginationDisposable = Single.fromCallable {
            val service = NewPipe.getService(sub.serviceId)
            val pageResult = ChannelTabInfo.getMoreItems(service, tabHandler, nextPage)
            val items = pageResult.items.filterIsInstance<StreamInfoItem>()
            items to pageResult.nextPage
        }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ (items, newNextPage) ->
                isLoadingMore = false
                infoListAdapter.showFooter(false)
                if (selectedSubscription?.url != sub.url) return@subscribe
                selectedChannelNextPage = newNextPage
                if (newNextPage == null) hasMoreItems = false

                val newVisible = items.filter { item ->
                    val u = item.url ?: return@filter false
                    matchesCurrentFilter(item, nowMinus24h, true) && displayedUrls.add(u)
                }
                if (newVisible.isNotEmpty()) {
                    displayedItems.addAll(newVisible)
                    infoListAdapter.addInfoItemList(newVisible)
                }
            }, {
                isLoadingMore = false
                infoListAdapter.showFooter(false)
            })
    }

    private fun loadMoreForAllSubscriptions() {
        if (allModeCursors.isEmpty()) {
            hasMoreItems = false
            return
        }
        isLoadingMore = true
        infoListAdapter.showFooter(true)
        val nowMinus24h = OffsetDateTime.now().minusHours(24)

        val batchCursors = mutableListOf<ChannelCursor>()
        var attempted = 0
        while (batchCursors.size < 4 && attempted < allModeCursors.size) {
            val cursor = allModeCursors[allModeCursorIndex % allModeCursors.size]
            allModeCursorIndex = (allModeCursorIndex + 1) % allModeCursors.size
            attempted++
            if (!cursor.exhausted) {
                batchCursors.add(cursor)
            }
        }

        if (batchCursors.isEmpty()) {
            isLoadingMore = false
            infoListAdapter.showFooter(false)
            hasMoreItems = false
            return
        }

        paginationDisposable?.dispose()
        paginationDisposable = io.reactivex.rxjava3.core.Observable.fromIterable(batchCursors)
            .flatMapSingle { cursor ->
                Single.fromCallable {
                    try {
                        val service = NewPipe.getService(cursor.sub.serviceId)
                        if (!cursor.initialized) {
                            cursor.initialized = true
                            val chInfo = ChannelInfo.getInfo(service, cursor.sub.url)
                            val tab = chInfo.tabs.firstOrNull {
                                it.contentFilters.contains(ChannelTabs.VIDEOS) ||
                                    it.id.equals(ChannelTabs.VIDEOS, ignoreCase = true)
                            } ?: chInfo.tabs.firstOrNull()
                            if (tab == null) {
                                cursor.exhausted = true
                                emptyList()
                            } else {
                                cursor.tabHandler = tab
                                val tabInfo = ChannelTabInfo.getInfo(service, tab)
                                cursor.nextPage = tabInfo.nextPage
                                if (tabInfo.nextPage == null) cursor.exhausted = true
                                tabInfo.relatedItems.filterIsInstance<StreamInfoItem>()
                            }
                        } else {
                            val tab = cursor.tabHandler
                            val page = cursor.nextPage
                            if (tab == null || page == null) {
                                cursor.exhausted = true
                                emptyList()
                            } else {
                                val more = ChannelTabInfo.getMoreItems(service, tab, page)
                                cursor.nextPage = more.nextPage
                                if (more.nextPage == null) cursor.exhausted = true
                                more.items.filterIsInstance<StreamInfoItem>()
                            }
                        }
                    } catch (_: Throwable) {
                        cursor.exhausted = true
                        emptyList()
                    }
                }
                    .timeout(6, java.util.concurrent.TimeUnit.SECONDS)
                    .subscribeOn(Schedulers.io())
                    .onErrorReturnItem(emptyList())
            }
            .toList()
            .map { lists ->
                val merged = lists.flatten()
                val allExhausted = allModeCursors.all { it.exhausted }
                merged.sortedByDescending { itemTimestamp(it) } to !allExhausted
            }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ (items, moreAvailable) ->
                isLoadingMore = false
                infoListAdapter.showFooter(false)
                hasMoreItems = moreAvailable
                if (selectedSubscription != null) return@subscribe

                val newVisible = items.filter { item ->
                    val u = item.url ?: return@filter false
                    matchesCurrentFilter(item, nowMinus24h, true) && displayedUrls.add(u)
                }
                if (newVisible.isNotEmpty()) {
                    displayedItems.addAll(newVisible)
                    infoListAdapter.addInfoItemList(newVisible)
                }
            }, {
                isLoadingMore = false
                infoListAdapter.showFooter(false)
            })
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.menu_main_fragment, menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.action_search) {
            NavigationHelper.openSearchFragment(
                fm,
                ServiceHelper.getSelectedServiceId(requireContext()),
                ""
            )
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    override fun onDestroyView() {
        paginationDisposable?.dispose()
        channelFetchDisposable?.dispose()
        syncObserverDisposable?.dispose()
        disposables.clear()
        super.onDestroyView()
    }

    private inner class ChannelStripAdapter(
        private val items: List<SubscriptionEntity>
    ) : RecyclerView.Adapter<ChannelStripAdapter.VH>() {

        inner class VH(view: View) : RecyclerView.ViewHolder(view) {
            val selectionRing: View = view.findViewById(R.id.sub_channel_selection_ring)
            val avatar: ImageView = view.findViewById(R.id.sub_channel_avatar)
            val dot: View = view.findViewById(R.id.sub_channel_unread_dot)
            val name: TextView = view.findViewById(R.id.sub_channel_name)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_yt_sub_channel, parent, false)
            return VH(v)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val sub = items[position]
            holder.name.text = sub.name
            val hasSelection = selectedSubscription != null
            val isSelected = hasSelection && selectedSubscription?.url == sub.url

            holder.selectionRing.visibility = if (isSelected) View.VISIBLE else View.GONE
            holder.avatar.alpha = if (!hasSelection || isSelected) 1.0f else 0.55f
            holder.name.setTextColor(
                ThemeHelper.resolveColorFromAttr(
                    holder.itemView.context,
                    if (isSelected) R.attr.yt_text_primary else R.attr.yt_text_secondary
                )
            )
            holder.name.setTypeface(null, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
            holder.dot.visibility = View.VISIBLE
            CoilHelper.loadAvatar(holder.avatar, sub.avatarUrl)

            holder.itemView.setOnClickListener {
                if (isSelected) {
                    clearChannelSelection()
                } else {
                    selectedSubscription = sub
                    updateSelectionUi()
                    notifyDataSetChanged()
                    applyFilter()
                    fetchSelectedChannelInitial(sub)
                }
            }
            holder.itemView.setOnLongClickListener {
                NavigationHelper.openChannelFragment(fm, sub.serviceId, sub.url, sub.name ?: "")
                true
            }
        }
    }
}
