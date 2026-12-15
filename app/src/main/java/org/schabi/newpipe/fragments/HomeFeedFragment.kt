package org.schabi.newpipe.fragments

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.disposables.CompositeDisposable
import org.schabi.newpipe.BaseFragment
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.info_list.InfoListAdapter
import org.schabi.newpipe.info_list.ItemViewMode
import org.schabi.newpipe.info_list.dialog.YouTubeStreamMenuHelper
import org.schabi.newpipe.util.HomeFeedAutoplayManager
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.OnClickGesture
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.ThemeHelper
import org.schabi.newpipe.util.YouTubeFeedEngine

class HomeFeedFragment : BaseFragment() {

    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var recyclerView: RecyclerView
    private lateinit var loadingProgress: View
    private lateinit var infoListAdapter: InfoListAdapter
    private val disposables = CompositeDisposable()
    private var currentFeedItems: List<StreamInfoItem> = emptyList()
    private var lastPrefetchedEnd = -1
    private var isLoadingMore = false
    private var hasMoreFeed = true
    private var autoplayManager: HomeFeedAutoplayManager? = null
    private var currentViewMode: ItemViewMode? = null
    private var currentSpanCount = 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(true)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_home_feed, container, false)

    override fun initViews(rootView: View, savedInstanceState: Bundle?) {
        super.initViews(rootView, savedInstanceState)
        swipeRefresh = rootView.findViewById(R.id.home_swipe_refresh)
        recyclerView = rootView.findViewById(R.id.home_recycler_view)
        loadingProgress = rootView.findViewById(R.id.home_loading_progress)

        infoListAdapter = InfoListAdapter(requireContext())
        infoListAdapter.setOnStreamSelectedListener(object : OnClickGesture<StreamInfoItem> {
            override fun selected(selectedItem: StreamInfoItem) {
                YouTubeFeedEngine.markDirty()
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
                    fragment = this@HomeFeedFragment,
                    item = selectedItem,
                    isSubscriptionsPage = false,
                    onHide = {
                        YouTubeFeedEngine.hideVideo(requireContext(), selectedItem.url)
                        refreshDisplayedFeed()
                    },
                    onDontRecommendChannel = {
                        YouTubeFeedEngine.blockChannel(requireContext(), selectedItem.uploaderName)
                        refreshDisplayedFeed()
                    }
                )
            }
        })

        recyclerView.setHasFixedSize(true)
        recyclerView.setItemViewCacheSize(20)
        recyclerView.adapter = infoListAdapter
        applyItemViewMode(requireContext())

        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                val scrolling = newState != RecyclerView.SCROLL_STATE_IDLE
                (activity as? org.schabi.newpipe.MainActivity)?.onFeedScrollStateChanged(scrolling)
            }

            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                val layoutManager = rv.layoutManager as? LinearLayoutManager ?: return
                val firstVisible = layoutManager.findFirstVisibleItemPosition()
                val lastVisible = layoutManager.findLastVisibleItemPosition()
                if (firstVisible >= 0 && lastVisible >= firstVisible) {
                    org.schabi.newpipe.util.StreamPrefetchManager.prefetchStreams(
                        currentFeedItems,
                        firstVisible,
                        lastVisible
                    )
                }
                if (dy <= 0) return
                if (lastVisible >= 0 && lastVisible + 6 > lastPrefetchedEnd) {
                    val start = (lastVisible + 1).coerceAtLeast(lastPrefetchedEnd + 1)
                    if (start < currentFeedItems.size) {
                        context?.let {
                            YouTubeFeedEngine.prefetchImages(it, currentFeedItems, start, 8)
                        }
                        lastPrefetchedEnd = (start + 7).coerceAtMost(currentFeedItems.size - 1)
                    }
                }
                val totalCount = infoListAdapter.itemCount
                if (!isLoadingMore && hasMoreFeed && totalCount > 0 &&
                    lastVisible >= totalCount - 8
                ) {
                    loadMoreFeed()
                }
            }
        })

        swipeRefresh.setOnRefreshListener { loadSmartFeed(forceReload = true) }

        // Instant Stale-While-Revalidate: show cached feed in 0ms
        val serviceId = ServiceHelper.getSelectedServiceId(requireContext())
        val cached = YouTubeFeedEngine.getCachedFeed(serviceId)
        if (cached.isNotEmpty()) {
            currentFeedItems = cached
            refreshDisplayedFeed()
            loadingProgress.visibility = View.GONE
        }

        autoplayManager = HomeFeedAutoplayManager(requireContext(), recyclerView) {
            currentFeedItems
        }.also { it.attach() }

        if (YouTubeFeedEngine.isCacheStale(serviceId)) {
            loadSmartFeed(forceReload = false)
        }
    }

    override fun onResume() {
        super.onResume()
        val ctx = context ?: return
        applyItemViewMode(ctx)
        org.schabi.newpipe.local.feed.service.SmartFeedSyncManager.startForegroundPings(ctx)
        val serviceId = ServiceHelper.getSelectedServiceId(ctx)
        if (YouTubeFeedEngine.isCacheStale(serviceId)) {
            loadSmartFeed(forceReload = false)
        }
        autoplayManager?.scheduleAutoplay()
    }

    override fun onPause() {
        autoplayManager?.onPause()
        super.onPause()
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

    private fun loadSmartFeed(forceReload: Boolean) {
        if (!swipeRefresh.isRefreshing && infoListAdapter.itemCount == 0) {
            org.schabi.newpipe.views.YtSkeletonHelper.show(loadingProgress)
        }
        if (forceReload) {
            hasMoreFeed = true
            isLoadingMore = false
            infoListAdapter.showFooter(false)
        }

        val ctx = requireContext().applicationContext
        val serviceId = ServiceHelper.getSelectedServiceId(ctx)

        disposables.clear()
        disposables.add(
            YouTubeFeedEngine.buildHomeFeed(ctx, serviceId, forceReload)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ rankedFeed ->
                    org.schabi.newpipe.views.YtSkeletonHelper.hide(loadingProgress)
                    swipeRefresh.isRefreshing = false
                    currentFeedItems = rankedFeed
                    lastPrefetchedEnd = 9.coerceAtMost(rankedFeed.size - 1)
                    refreshDisplayedFeed()
                }, {
                    org.schabi.newpipe.views.YtSkeletonHelper.hide(loadingProgress)
                    swipeRefresh.isRefreshing = false
                })
        )
    }

    private fun loadMoreFeed() {
        val ctx = context?.applicationContext ?: return
        val serviceId = ServiceHelper.getSelectedServiceId(ctx)
        isLoadingMore = true
        infoListAdapter.showFooter(true)

        disposables.add(
            YouTubeFeedEngine.loadMoreHomeFeed(ctx, serviceId)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ nextBatch ->
                    isLoadingMore = false
                    infoListAdapter.showFooter(false)
                    if (nextBatch.isEmpty()) {
                        return@subscribe
                    }
                    val visibleNew = YouTubeFeedEngine.filterNegativeSignals(ctx, nextBatch)
                    currentFeedItems = currentFeedItems + visibleNew
                    if (visibleNew.isNotEmpty()) {
                        infoListAdapter.addInfoItemList(visibleNew)
                    }
                }, {
                    isLoadingMore = false
                    infoListAdapter.showFooter(false)
                })
        )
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
        recyclerView.layoutManager = if (mode == ItemViewMode.GRID) {
            GridLayoutManager(ctx, spanCount).apply {
                this.spanSizeLookup = infoListAdapter.getSpanSizeLookup(spanCount)
            }
        } else {
            LinearLayoutManager(ctx).apply {
                initialPrefetchItemCount = 6
            }
        }
        infoListAdapter.setItemViewMode(mode)
        infoListAdapter.notifyDataSetChanged()
    }

    private fun refreshDisplayedFeed() {
        val ctx = context ?: return
        val visible = YouTubeFeedEngine.filterNegativeSignals(ctx, currentFeedItems)
        infoListAdapter.clearStreamItemList()
        infoListAdapter.addInfoItemList(visible)
        autoplayManager?.scheduleAutoplay()
    }

    override fun onDestroyView() {
        autoplayManager?.release()
        autoplayManager = null
        disposables.clear()
        super.onDestroyView()
    }
}
