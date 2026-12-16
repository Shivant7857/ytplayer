package org.schabi.newpipe.util

import android.content.Context
import android.util.Log
import android.util.LruCache
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.history.HistoryRecordManager
import org.schabi.newpipe.local.subscription.SubscriptionManager
import java.util.Collections
import java.util.concurrent.TimeUnit

/**
 * Fetches, ranks (TubeHaus-style local scoring + every-4th discovery slot),
 * and preloads YouTube Shorts streams for [org.schabi.newpipe.fragments.ShortsFragment].
 */
object YouTubeShortsEngine {

    enum class FeedMode {
        ALL,
        SUBSCRIPTIONS,
        LIVE
    }

    private const val PREFS_NAME = "yt_shorts_engine_prefs"
    private const val KEY_CHANNEL_AFFINITY = "channel_affinity_"
    private const val KEY_LIKED_URLS = "liked_short_urls"
    private const val CACHE_TTL_MS = 8 * 60 * 1000L

    private val streamInfoCache = LruCache<String, StreamInfo>(16)
    private val seenUrls = Collections.synchronizedSet(HashSet<String>())

    @Volatile
    private var cachedMode: FeedMode? = null

    @Volatile
    private var cachedShorts: List<StreamInfoItem> = emptyList()

    @Volatile
    private var cachedAtMs: Long = 0L

    private val discoveryQueries = listOf(
        "#shorts",
        "trending youtube shorts",
        "viral shorts today",
        "gaming shorts",
        "tech shorts"
    )

    fun isShortItem(item: StreamInfoItem?): Boolean {
        if (item == null) return false
        val url = item.url ?: return false
        if (url.contains("/shorts/") || item.isShortFormContent) return true
        return item.streamType == StreamType.VIDEO_STREAM && item.duration in 1..64
    }

    fun getCachedFeed(mode: FeedMode): List<StreamInfoItem> {
        val valid = cachedMode == mode
            && cachedShorts.isNotEmpty()
            && (System.currentTimeMillis() - cachedAtMs) < CACHE_TTL_MS
        return if (valid) cachedShorts else emptyList()
    }

    fun getCachedStreamInfo(url: String?): StreamInfo? {
        if (url.isNullOrBlank()) return null
        return synchronized(streamInfoCache) { streamInfoCache.get(url) }
    }

    fun preloadStreamInfo(serviceId: Int, url: String?): Single<StreamInfo> {
        if (url.isNullOrBlank()) {
            return Single.error(IllegalArgumentException("Blank Short URL"))
        }
        val cached = getCachedStreamInfo(url)
        if (cached != null) {
            return Single.just(cached)
        }
        return Single.fromCallable {
            val service = NewPipe.getService(serviceId)
            val info = StreamInfo.getInfo(service, url)
            synchronized(streamInfoCache) {
                streamInfoCache.put(url, info)
            }
            info
        }.subscribeOn(Schedulers.io())
    }

    fun isUrlLiked(context: Context, url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val set = prefs.getStringSet(KEY_LIKED_URLS, emptySet()) ?: emptySet()
        return set.contains(url)
    }

    fun toggleLike(context: Context, item: StreamInfoItem): Boolean {
        val url = item.url ?: return false
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val set = HashSet(prefs.getStringSet(KEY_LIKED_URLS, emptySet()) ?: emptySet())
        val nowLiked = !set.contains(url)
        if (nowLiked) set.add(url) else set.remove(url)
        prefs.edit().putStringSet(KEY_LIKED_URLS, set).apply()
        recordChannelAffinity(context, item.uploaderName, if (nowLiked) 3.5f else -1.5f)
        return nowLiked
    }

    fun recordEngagement(
        context: Context,
        item: StreamInfoItem,
        watchRatio: Float,
        loopCompleted: Boolean
    ) {
        val delta = when {
            loopCompleted -> 2.5f
            watchRatio >= 0.7f -> 1.5f
            watchRatio < 0.25f -> -1.0f
            else -> 0.2f
        }
        recordChannelAffinity(context, item.uploaderName, delta)
    }

    private fun recordChannelAffinity(context: Context, channelName: String?, delta: Float) {
        val keyName = channelName?.lowercase()?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = KEY_CHANNEL_AFFINITY + keyName.hashCode()
        val updated = (prefs.getFloat(key, 0f) + delta).coerceIn(-10f, 30f)
        prefs.edit().putFloat(key, updated).apply()
    }

    private fun getChannelAffinity(context: Context, channelName: String?): Double {
        val keyName = channelName?.lowercase()?.trim()?.takeIf { it.isNotEmpty() } ?: return 0.0
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getFloat(KEY_CHANNEL_AFFINITY + keyName.hashCode(), 0f).toDouble()
    }

    fun buildShortsFeed(
        context: Context,
        serviceId: Int,
        mode: FeedMode,
        forceReload: Boolean
    ): Single<List<StreamInfoItem>> {
        if (!forceReload) {
            val cached = getCachedFeed(mode)
            if (cached.isNotEmpty()) {
                return Single.just(cached)
            }
        }
        val ctx = context.applicationContext

        if (mode == FeedMode.LIVE) {
            return fetchLiveShorts(ctx, serviceId).doOnSuccess { list ->
                cachedMode = mode
                cachedShorts = list
                cachedAtMs = System.currentTimeMillis()
            }
        }

        // 1. Subscribed channels -> ChannelTabs.SHORTS
        val subsSingle: Single<Pair<List<StreamInfoItem>, Set<String>>> = Single.defer {
            try {
                val subs = SubscriptionManager(ctx).subscriptions().first(emptyList()).blockingGet()
                    .filter { it.serviceId == serviceId }
                val subNames = subs.mapNotNull { it.name?.lowercase()?.trim() }.toSet()
                if (subs.isEmpty()) {
                    return@defer Single.just(emptyList<StreamInfoItem>() to subNames)
                }
                val service = NewPipe.getService(serviceId)
                Observable.fromIterable(subs.shuffled().take(5))
                    .flatMapSingle { sub ->
                        Single.fromCallable {
                            val chInfo = ChannelInfo.getInfo(service, sub.url)
                            val shortsTab = chInfo.tabs.firstOrNull { tab ->
                                tab.contentFilters.contains(ChannelTabs.SHORTS)
                            } ?: return@fromCallable emptyList<StreamInfoItem>()
                            ChannelTabInfo.getInfo(service, shortsTab).relatedItems
                                .filterIsInstance<StreamInfoItem>()
                                .filter { isShortItem(it) }
                                .take(8)
                        }
                            .timeout(15, TimeUnit.SECONDS)
                            .subscribeOn(Schedulers.io())
                            .onErrorReturn { t ->
                                Log.w("YouTubeShortsEngine", "Sub shorts failed: ${sub.url}", t)
                                emptyList()
                            }
                    }
                    .toList()
                    .map { lists -> lists.flatten() to subNames }
                    .onErrorReturnItem(emptyList<StreamInfoItem>() to subNames)
            } catch (t: Throwable) {
                Log.w("YouTubeShortsEngine", "Subs fetch failed", t)
                Single.just(emptyList<StreamInfoItem>() to emptySet())
            }
        }.subscribeOn(Schedulers.io())

        if (mode == FeedMode.SUBSCRIPTIONS) {
            return subsSingle.flatMap { (subShorts, subNames) ->
                val result = if (subShorts.isNotEmpty()) {
                    YouTubeFeedEngine.filterNegativeSignals(ctx, subShorts).distinctBy { it.url }
                } else {
                    emptyList()
                }
                Single.just(rankShorts(ctx, result, emptyList(), subNames))
            }.doOnSuccess { list ->
                if (list.isNotEmpty()) {
                    cachedMode = mode
                    cachedShorts = list
                    cachedAtMs = System.currentTimeMillis()
                }
            }
        }

        // 2. Topic / discovery Shorts from user searches & evergreen queries
        val discoverySingle: Single<List<StreamInfoItem>> = Single.defer {
            try {
                val historyMgr = HistoryRecordManager(ctx)
                val searches = historyMgr.getRelatedSearches("", 0, 3)
                    .first(ArrayList())
                    .onErrorReturnItem(ArrayList())
                    .blockingGet()
                val queries = LinkedHashSet<String>()
                searches.take(2).forEach { q ->
                    if (q.isNotBlank()) queries.add("$q #shorts")
                }
                queries.add("#shorts")
                queries.add(discoveryQueries.random())

                val service = NewPipe.getService(serviceId)
                Observable.fromIterable(queries.take(3))
                    .flatMapSingle { q ->
                        Single.fromCallable {
                            val qh = service.searchQHFactory.fromQuery(q, emptyList(), "")
                            val info = SearchInfo.getInfo(service, qh)
                            val allStreams = info.relatedItems.filterIsInstance<StreamInfoItem>()
                            val strict = allStreams.filter { isShortItem(it) }
                            val picked = if (strict.isNotEmpty()) {
                                strict
                            } else {
                                allStreams.filter {
                                    it.streamType == StreamType.VIDEO_STREAM && it.duration in 1..90
                                }
                            }
                            Log.d(
                                "YouTubeShortsEngine",
                                "Query '$q' raw=${allStreams.size}, strict=${strict.size}, picked=${picked.size}"
                            )
                            picked.take(16)
                        }
                            .timeout(18, TimeUnit.SECONDS)
                            .subscribeOn(Schedulers.io())
                            .onErrorReturn { t ->
                                Log.w("YouTubeShortsEngine", "Search shorts failed: $q", t)
                                emptyList()
                            }
                    }
                    .toList()
                    .map { it.flatten() }
                    .onErrorReturnItem(emptyList())
            } catch (t: Throwable) {
                Log.w("YouTubeShortsEngine", "Discovery fetch failed", t)
                Single.just(emptyList())
            }
        }.subscribeOn(Schedulers.io())

        return Single.zip(subsSingle, discoverySingle) { (subShorts, subNames), discShorts ->
            rankShorts(ctx, subShorts, discShorts, subNames)
        }.doOnSuccess { list ->
            if (list.isNotEmpty()) {
                cachedMode = mode
                cachedShorts = list
                cachedAtMs = System.currentTimeMillis()
            }
        }
    }

    fun loadMoreFromShort(
        context: Context,
        serviceId: Int,
        mode: FeedMode,
        seedUrl: String?
    ): Single<List<StreamInfoItem>> {
        val ctx = context.applicationContext
        return Single.fromCallable {
            val out = ArrayList<StreamInfoItem>()
            val service = NewPipe.getService(serviceId)
            if (!seedUrl.isNullOrBlank() && mode != FeedMode.LIVE) {
                try {
                    val info = getCachedStreamInfo(seedUrl) ?: StreamInfo.getInfo(service, seedUrl)
                    out.addAll(
                        info.relatedItems
                            .filterIsInstance<StreamInfoItem>()
                            .filter { isShortItem(it) }
                    )
                } catch (_: Throwable) {
                }
            }
            if (out.size < 6) {
                val q = if (mode == FeedMode.LIVE) "live #shorts" else discoveryQueries.random()
                try {
                    val qh = service.searchQHFactory.fromQuery(q, emptyList(), "")
                    val sInfo = SearchInfo.getInfo(service, qh)
                    val items = sInfo.relatedItems.filterIsInstance<StreamInfoItem>().filter {
                        if (mode == FeedMode.LIVE) it.streamType == StreamType.LIVE_STREAM
                        else isShortItem(it)
                    }
                    out.addAll(items)
                } catch (_: Throwable) {
                }
            }
            YouTubeFeedEngine.filterNegativeSignals(ctx, out)
                .distinctBy { it.url }
                .filter { seenUrls.add(it.url ?: "") }
        }.subscribeOn(Schedulers.io()).onErrorReturnItem(emptyList())
    }

    private fun fetchLiveShorts(ctx: Context, serviceId: Int): Single<List<StreamInfoItem>> {
        return Single.fromCallable {
            val service = NewPipe.getService(serviceId)
            val qh = service.searchQHFactory.fromQuery("live shorts vertical", emptyList(), "")
            val info = SearchInfo.getInfo(service, qh)
            val live = info.relatedItems
                .filterIsInstance<StreamInfoItem>()
                .filter { it.streamType == StreamType.LIVE_STREAM }
            YouTubeFeedEngine.filterNegativeSignals(ctx, live).distinctBy { it.url }
        }.subscribeOn(Schedulers.io()).onErrorReturnItem(emptyList())
    }

    private fun rankShorts(
        ctx: Context,
        subShorts: List<StreamInfoItem>,
        discoveryShorts: List<StreamInfoItem>,
        subNames: Set<String>
    ): List<StreamInfoItem> {
        val filteredSub = YouTubeFeedEngine.filterNegativeSignals(ctx, subShorts)
            .distinctBy { it.url }
        val filteredDisc = YouTubeFeedEngine.filterNegativeSignals(ctx, discoveryShorts)
            .distinctBy { it.url }

        val mainPool = filteredSub.sortedByDescending { item ->
            scoreCandidate(ctx, item, isSubscribed = true)
        }.toMutableList()
        val discPool = filteredDisc.filter { disc ->
            mainPool.none { it.url == disc.url }
        }.sortedByDescending { item ->
            val isSub = subNames.contains(item.uploaderName?.lowercase()?.trim())
            scoreCandidate(ctx, item, isSubscribed = isSub)
        }.toMutableList()

        // Mix every 4th slot with fresh discovery (TubeHaus-style exploration)
        val merged = ArrayList<StreamInfoItem>(mainPool.size + discPool.size)
        var mainIdx = 0
        var discIdx = 0
        var slot = 0
        while (mainIdx < mainPool.size || discIdx < discPool.size) {
            val pickDiscovery = (slot % 4 == 3 && discIdx < discPool.size) || mainIdx >= mainPool.size
            val next = if (pickDiscovery && discIdx < discPool.size) {
                discPool[discIdx++]
            } else if (mainIdx < mainPool.size) {
                mainPool[mainIdx++]
            } else {
                break
            }
            if (next.url != null) {
                seenUrls.add(next.url)
            }
            merged.add(next)
            slot++
        }
        return merged
    }

    private fun scoreCandidate(
        ctx: Context,
        item: StreamInfoItem,
        isSubscribed: Boolean
    ): Double {
        var score = 0.0
        if (isSubscribed) score += 2.5
        if (item.url?.contains("/shorts/") == true) score += 1.5
        score += getChannelAffinity(ctx, item.uploaderName)
        if (item.viewCount > 100_000) score += 1.0
        if (item.viewCount > 1_000_000) score += 1.0
        return score
    }
}
