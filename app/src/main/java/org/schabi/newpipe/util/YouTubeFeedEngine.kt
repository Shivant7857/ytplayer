package org.schabi.newpipe.util

import android.content.Context
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.feed.FeedDatabaseManager
import org.schabi.newpipe.local.history.HistoryRecordManager
import org.schabi.newpipe.util.image.ImageStrategy

object YouTubeFeedEngine {

    private const val PREFS_NAME = "yt_feed_engine_prefs"
    private const val KEY_HIDDEN_URLS = "hidden_urls"
    private const val KEY_BLOCKED_CHANNELS = "blocked_channels"
    private const val CACHE_TTL_MS = 10 * 60 * 1000L // 10 minutes

    @Volatile
    private var cachedFeed: List<StreamInfoItem> = emptyList()

    @Volatile
    private var cachedServiceId: Int = -1

    @Volatile
    private var lastFetchMs: Long = 0L

    @Volatile
    private var isDirty: Boolean = false

    @Volatile
    private var feedPaginationRound: Int = 0

    @Volatile
    private var musicFallbackPage: org.schabi.newpipe.extractor.Page? = null

    @Volatile
    private var moviesFallbackPage: org.schabi.newpipe.extractor.Page? = null

    fun getCachedFeed(serviceId: Int): List<StreamInfoItem> {
        return if (cachedServiceId == serviceId) cachedFeed else emptyList()
    }

    fun isCacheStale(serviceId: Int): Boolean {
        if (isDirty || cachedServiceId != serviceId || cachedFeed.isEmpty()) return true
        return (System.currentTimeMillis() - lastFetchMs) > CACHE_TTL_MS
    }

    fun markDirty() {
        isDirty = true
    }

    fun hideVideo(context: Context, url: String?) {
        if (url.isNullOrBlank()) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val set = HashSet(prefs.getStringSet(KEY_HIDDEN_URLS, emptySet()) ?: emptySet())
        set.add(url)
        prefs.edit().putStringSet(KEY_HIDDEN_URLS, set).apply()
        cachedFeed = cachedFeed.filter { it.url != url }
    }

    fun blockChannel(context: Context, channelName: String?) {
        if (channelName.isNullOrBlank()) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val set = HashSet(prefs.getStringSet(KEY_BLOCKED_CHANNELS, emptySet()) ?: emptySet())
        set.add(channelName.lowercase().trim())
        prefs.edit().putStringSet(KEY_BLOCKED_CHANNELS, set).apply()
        val lower = channelName.lowercase().trim()
        cachedFeed = cachedFeed.filter { it.uploaderName?.lowercase()?.trim() != lower }
    }

    fun filterNegativeSignals(context: Context, items: List<StreamInfoItem>): List<StreamInfoItem> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val hiddenUrls = prefs.getStringSet(KEY_HIDDEN_URLS, emptySet()) ?: emptySet()
        val blockedChannels = prefs.getStringSet(KEY_BLOCKED_CHANNELS, emptySet()) ?: emptySet()
        if (hiddenUrls.isEmpty() && blockedChannels.isEmpty()) return items
        return items.filter { item ->
            val urlOk = item.url == null || !hiddenUrls.contains(item.url)
            val chOk = item.uploaderName == null ||
                !blockedChannels.contains(item.uploaderName.lowercase().trim())
            urlOk && chOk
        }
    }

    private data class HistorySignals(
        val recentUrls: List<String>,
        val affinityChannels: Set<String>,
        val finishedUrls: Set<String>,
        val halfWatchedItems: List<StreamInfoItem>,
        val watchedUrls: Set<String>
    )

    private data class Candidate(
        val item: StreamInfoItem,
        var score: Double
    )

    fun buildHomeFeed(
        context: Context,
        serviceId: Int,
        forceReload: Boolean
    ): Single<List<StreamInfoItem>> {
        val ctx = context.applicationContext
        val historyMgr = HistoryRecordManager(ctx)

        // 1. Subscribed feed
        val subsSingle: Single<List<StreamInfoItem>> = FeedDatabaseManager(ctx)
            .getStreams(FeedGroupEntity.GROUP_ALL_ID, true, true, false)
            .map { list -> list.map { it.stream.toStreamInfoItem() } }
            .defaultIfEmpty(emptyList())
            .onErrorReturnItem(emptyList())
            .subscribeOn(Schedulers.io())

        // 2. Watch history & progress signals
        val historySingle: Single<HistorySignals> = historyMgr
            .getStreamHistorySortedById()
            .firstOrError()
            .map { entries ->
                val recentUrls = mutableListOf<String>()
                val affinityChannels = HashSet<String>()
                val finishedUrls = HashSet<String>()
                val watchedUrls = HashSet<String>()
                val halfWatched = mutableListOf<StreamInfoItem>()

                for (entry in entries.take(25)) {
                    val se = entry.streamEntity
                    val url = se.url
                    watchedUrls.add(url)
                    if (recentUrls.size < 3) {
                        recentUrls.add(url)
                    }
                    se.uploader?.takeIf { it.isNotBlank() }?.let {
                        affinityChannels.add(it.lowercase().trim())
                    }
                    val state = try {
                        historyMgr.loadStreamState(se.toStreamInfoItem()).blockingGet()
                    } catch (_: Exception) {
                        null
                    }
                    if (state != null && se.duration > 0) {
                        val ratio = (state.progressMillis / 1000.0) / se.duration
                        if (ratio >= 0.85) {
                            finishedUrls.add(url)
                        } else if (ratio in 0.10..0.85 && halfWatched.size < 3) {
                            halfWatched.add(se.toStreamInfoItem())
                        }
                    }
                }
                HistorySignals(recentUrls, affinityChannels, finishedUrls, halfWatched, watchedUrls)
            }
            .onErrorReturnItem(
                HistorySignals(emptyList(), emptySet(), emptySet(), emptyList(), emptySet())
            )
            .subscribeOn(Schedulers.io())

        // 3. Search history queries
        val searchesSingle: Single<List<String>> = historyMgr
            .getRelatedSearches("", 0, 4)
            .firstOrError()
            .map { list -> list.take(2) }
            .onErrorReturnItem(emptyList())
            .subscribeOn(Schedulers.io())

        // 4. Parallel Kiosks fetch (catch all Throwable inside callable so RxJava onError never fires)
        val kiosksSingle: Single<Map<String, List<StreamInfoItem>>> = Single.defer {
            try {
                val service = NewPipe.getService(serviceId)
                val kioskList = service.kioskList
                val kioskObs = Observable.fromIterable(kioskList.availableKiosks)
                    .flatMapSingle { kioskId ->
                        Single.fromCallable {
                            var streams: List<StreamInfoItem> = emptyList()
                            try {
                                val lh = kioskList.getListLinkHandlerFactoryByType(kioskId)
                                    .fromId(kioskId)
                                val info = KioskInfo.getInfo(service, lh.url)
                                streams = info.relatedItems.filterIsInstance<StreamInfoItem>()
                            } catch (_: Throwable) {
                            }
                            if (streams.isEmpty() &&
                                (kioskId == "trending_music" || kioskId == "trending_movies_and_shows")
                            ) {
                                val (fbItems, nextPage) = YouTubeKioskFallback.fetchStreamsForFeed(
                                    serviceId,
                                    kioskId,
                                    null
                                )
                                streams = fbItems
                                if (kioskId == "trending_music") {
                                    musicFallbackPage = nextPage
                                } else {
                                    moviesFallbackPage = nextPage
                                }
                            }
                            kioskId to streams
                        }
                            .timeout(6, TimeUnit.SECONDS)
                            .subscribeOn(Schedulers.io())
                            .onErrorReturnItem(kioskId to emptyList())
                    }
                kioskObs.toMap({ it.first }, { it.second })
                    .onErrorReturnItem(emptyMap())
            } catch (_: Throwable) {
                Single.just(emptyMap())
            }
        }.subscribeOn(Schedulers.io())

        return Single.zip(subsSingle, historySingle, searchesSingle, kiosksSingle) { subs, histSignals, searchQueries, kiosksMap ->
            Triple(Pair(subs, histSignals), searchQueries, kiosksMap)
        }.flatMap { (subsAndHist, searchQueries, kiosksMap) ->
            val (subs, histSignals) = subsAndHist

            // Fetch Related Videos for up to 3 recent watches in parallel
            val relatedSingle: Single<List<StreamInfoItem>> = if (histSignals.recentUrls.isEmpty()) {
                Single.just(emptyList())
            } else {
                Observable.fromIterable(histSignals.recentUrls)
                    .flatMapSingle { url ->
                        Single.fromCallable {
                            try {
                                val service = NewPipe.getService(serviceId)
                                val info = StreamInfo.getInfo(service, url)
                                info.relatedItems
                                    .filterIsInstance<StreamInfoItem>()
                                    .filter { !isShort(it) }
                            } catch (_: Throwable) {
                                emptyList()
                            }
                        }
                            .timeout(5, TimeUnit.SECONDS)
                            .subscribeOn(Schedulers.io())
                            .onErrorReturnItem(emptyList())
                    }
                    .toList()
                    .map { lists -> lists.flatten() }
                    .onErrorReturnItem(emptyList())
            }

            // Fetch Search Discovery for up to 2 recent search queries in parallel
            val searchDiscoverySingle: Single<List<StreamInfoItem>> = if (searchQueries.isEmpty()) {
                Single.just(emptyList())
            } else {
                Observable.fromIterable(searchQueries)
                    .flatMapSingle { query ->
                        Single.fromCallable {
                            try {
                                val service = NewPipe.getService(serviceId)
                                val qh = service.searchQHFactory.fromQuery(query, emptyList(), "")
                                val info = SearchInfo.getInfo(service, qh)
                                info.relatedItems
                                    .filterIsInstance<StreamInfoItem>()
                                    .filter { !isShort(it) }
                                    .take(10)
                            } catch (_: Throwable) {
                                emptyList()
                            }
                        }
                            .timeout(5, TimeUnit.SECONDS)
                            .subscribeOn(Schedulers.io())
                            .onErrorReturnItem(emptyList())
                    }
                    .toList()
                    .map { lists -> lists.flatten() }
                    .onErrorReturnItem(emptyList())
            }

            Single.zip(relatedSingle, searchDiscoverySingle) { relatedItems, searchItems ->
                rankAndMixCandidates(
                    ctx = ctx,
                    subs = subs,
                    hist = histSignals,
                    related = relatedItems,
                    searchItems = searchItems,
                    kiosksMap = kiosksMap
                )
            }
        }.doOnSuccess { ranked ->
            cachedFeed = ranked
            cachedServiceId = serviceId
            lastFetchMs = System.currentTimeMillis()
            feedPaginationRound = 0
            isDirty = false
            prefetchImages(ctx, ranked, 0, 10)
        }
    }

    /**
     * Prepends newly discovered subscription uploads to the cached Home feed without
     * reshuffling the existing items.
     */
    fun prependNewSubscriptionStreams(serviceId: Int, newItems: List<StreamInfoItem>) {
        if (cachedServiceId != serviceId || newItems.isEmpty()) return
        val existingKeys = cachedFeed.mapNotNull { normalizeVideoKey(it).takeIf { k -> k.isNotEmpty() } }.toHashSet()
        val uniqueNew = newItems.filter { item ->
            !isShort(item) && !isLiveStream(item) && existingKeys.add(normalizeVideoKey(item))
        }
        if (uniqueNew.isNotEmpty()) {
            cachedFeed = uniqueNew + cachedFeed
        }
    }

    /**
     * Loads the next batch of balanced, deduplicated Home feed items for infinite scroll,
     * preserving the existing [cachedFeed] order.
     */
    fun loadMoreHomeFeed(context: Context, serviceId: Int): Single<List<StreamInfoItem>> {
        val ctx = context.applicationContext
        return Single.fromCallable {
            val round = ++feedPaginationRound
            val alreadyKeys = cachedFeed
                .mapNotNull { normalizeVideoKey(it).takeIf { k -> k.isNotEmpty() } }
                .toHashSet()

            val subs = try {
                FeedDatabaseManager(ctx)
                    .getStreams(FeedGroupEntity.GROUP_ALL_ID, true, true, false)
                    .blockingGet()
                    .orEmpty()
                    .map { it.stream.toStreamInfoItem() }
            } catch (_: Throwable) {
                emptyList()
            }

            val historyMgr = HistoryRecordManager(ctx)
            val entries = try {
                historyMgr.getStreamHistorySortedById().firstOrError().blockingGet().orEmpty()
            } catch (_: Throwable) {
                emptyList()
            }
            val recentUrls = entries.take(6).map { it.streamEntity.url }
            val affinityChannels = entries.take(25)
                .mapNotNull { it.streamEntity.uploader?.lowercase()?.trim()?.takeIf { n -> n.isNotEmpty() } }
                .toHashSet()
            val watchedUrls = entries.take(25).map { it.streamEntity.url }.toHashSet()
            val histSignals = HistorySignals(
                recentUrls = recentUrls,
                affinityChannels = affinityChannels,
                finishedUrls = emptySet(),
                halfWatchedItems = emptyList(),
                watchedUrls = watchedUrls
            )
            val recentSearches = try {
                historyMgr.getRelatedSearches("", 0, 4).firstOrError().blockingGet().orEmpty().take(3)
            } catch (_: Throwable) {
                emptyList()
            }
            val service = NewPipe.getService(serviceId)

            // Seed related videos from rotating items in history or cachedFeed
            val seedPool = (histSignals.recentUrls + cachedFeed.mapNotNull { it.url }).distinct()
            val relatedItems = mutableListOf<StreamInfoItem>()
            if (seedPool.isNotEmpty()) {
                val seedUrl = seedPool[round % seedPool.size]
                try {
                    val info = StreamInfo.getInfo(service, seedUrl)
                    relatedItems.addAll(
                        info.relatedItems
                            .filterIsInstance<StreamInfoItem>()
                            .filter { !isShort(it) }
                    )
                } catch (_: Throwable) {
                }
            }

            // Rotating discovery search queries (2 in parallel per page)
            val fallbackQueries = listOf(
                "popular new videos 2026",
                "science tech documentary",
                "new podcast conversation",
                "cinema breakdown review",
                "gaming highlights montage",
                "live music performance",
                "new Hindi song 2026",
                "latest tech review"
            )
            val queryPool = (recentSearches + fallbackQueries).distinct()
            val chosenQueries = if (queryPool.isNotEmpty()) {
                listOf(
                    queryPool[(round * 2) % queryPool.size],
                    queryPool[(round * 2 + 1) % queryPool.size]
                ).distinct()
            } else {
                emptyList()
            }
            val searchItems = if (chosenQueries.isEmpty()) {
                emptyList()
            } else {
                Observable.fromIterable(chosenQueries)
                    .flatMapSingle { q ->
                        Single.fromCallable {
                            try {
                                val qh = service.searchQHFactory.fromQuery(q, emptyList(), "")
                                val sr = SearchInfo.getInfo(service, qh)
                                sr.relatedItems
                                    .filterIsInstance<StreamInfoItem>()
                                    .filter { !isShort(it) }
                            } catch (_: Throwable) {
                                emptyList()
                            }
                        }
                            .timeout(5, TimeUnit.SECONDS)
                            .subscribeOn(Schedulers.io())
                            .onErrorReturnItem(emptyList())
                    }
                    .toList()
                    .blockingGet()
                    .flatten()
            }

            // Paginate Music and Movies fallbacks
            val kiosksMap = mutableMapOf<String, List<StreamInfoItem>>()
            if (serviceId == org.schabi.newpipe.extractor.ServiceList.YouTube.serviceId) {
                val (musicItems, nextMusic) = YouTubeKioskFallback.fetchStreamsForFeed(
                    serviceId,
                    "trending_music",
                    musicFallbackPage
                )
                musicFallbackPage = nextMusic
                if (musicItems.isNotEmpty()) kiosksMap["trending_music"] = musicItems

                val (movieItems, nextMovies) = YouTubeKioskFallback.fetchStreamsForFeed(
                    serviceId,
                    "trending_movies_and_shows",
                    moviesFallbackPage
                )
                moviesFallbackPage = nextMovies
                if (movieItems.isNotEmpty()) kiosksMap["trending_movies_and_shows"] = movieItems
            }

            val nextBatch = rankAndMixCandidates(
                ctx = ctx,
                subs = subs,
                hist = histSignals,
                related = relatedItems,
                searchItems = searchItems,
                kiosksMap = kiosksMap,
                preUsedKeys = alreadyKeys,
                maxBlocks = 2
            )

            if (nextBatch.isNotEmpty()) {
                cachedFeed = cachedFeed + nextBatch
                prefetchImages(ctx, nextBatch, 0, 8)
            }
            nextBatch
        }.subscribeOn(Schedulers.io())
    }

    private fun isShort(item: StreamInfoItem): Boolean {
        return item.streamType == StreamType.VIDEO_STREAM && item.duration in 1..64
    }

    private enum class FeedCategory(val quotaPerBlock: Int) {
        WHATS_NEW(12), // 60%
        TRENDING_MUSIC(2), // 10%
        GAMING_TRENDS(1), // 5%
        TRENDING_MOVIES(3), // 15%
        LIVE(1), // 5%
        TRENDING_PODCASTS(1) // 5%
    }

    private fun isLiveStream(item: StreamInfoItem): Boolean = StreamTypeUtil.isLiveStream(item.streamType)

    private fun normalizeVideoKey(item: StreamInfoItem): String {
        val raw = item.url?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        val vMatch = Regex("[?&]v=([A-Za-z0-9_-]{11})").find(raw)
        if (vMatch != null) return "yt:${vMatch.groupValues[1]}"
        val shortMatch = Regex("(?:youtu\\.be/|/shorts/|/live/)([A-Za-z0-9_-]{11})").find(raw)
        if (shortMatch != null) return "yt:${shortMatch.groupValues[1]}"
        return raw.lowercase()
    }

    private fun mapKioskToCategory(kioskId: String, ctx: Context): FeedCategory? {
        return when (kioskId) {
            "trending_music" -> FeedCategory.TRENDING_MUSIC

            "trending_gaming" -> FeedCategory.GAMING_TRENDS

            "trending_movies_and_shows" -> FeedCategory.TRENDING_MOVIES

            "live" -> FeedCategory.LIVE

            "trending_podcasts_episodes" -> FeedCategory.TRENDING_PODCASTS

            "Trending" -> null

            // General trending used only as non-LIVE fallback
            else -> {
                val name = KioskTranslator.getTranslatedKioskName(kioskId, ctx).lowercase()
                when {
                    name.contains("music") -> FeedCategory.TRENDING_MUSIC
                    name.contains("gaming") -> FeedCategory.GAMING_TRENDS
                    name.contains("movie") || name.contains("film") -> FeedCategory.TRENDING_MOVIES
                    name == "live" -> FeedCategory.LIVE
                    name.contains("podcast") -> FeedCategory.TRENDING_PODCASTS
                    else -> null
                }
            }
        }
    }

    private fun rankAndMixCandidates(
        ctx: Context,
        subs: List<StreamInfoItem>,
        hist: HistorySignals,
        related: List<StreamInfoItem>,
        searchItems: List<StreamInfoItem>,
        kiosksMap: Map<String, List<StreamInfoItem>>,
        preUsedKeys: Set<String> = emptySet(),
        maxBlocks: Int = 4
    ): List<StreamInfoItem> {
        val now = OffsetDateTime.now()
        val usedKeys = HashSet<String>(preUsedKeys)
        val buckets = FeedCategory.values().associateWith { mutableListOf<StreamInfoItem>() }

        fun isEligible(item: StreamInfoItem, allowLive: Boolean): Boolean {
            if (isShort(item)) return false
            if (!allowLive && isLiveStream(item)) return false
            val key = normalizeVideoKey(item)
            if (key.isEmpty() || usedKeys.contains(key)) return false
            return true
        }

        fun scoreNonSubsItem(item: StreamInfoItem, baseScore: Double): Double {
            var score = baseScore
            val url = item.url.orEmpty()
            val ch = item.uploaderName?.lowercase()?.trim()
            if (ch != null && hist.affinityChannels.contains(ch)) {
                score += 12.0
            }
            if (hist.finishedUrls.contains(url)) {
                score -= 90.0
            } else if (hist.watchedUrls.contains(url)) {
                score -= 35.0
            }
            val uploadDate = item.uploadDate?.offsetDateTime()
            if (uploadDate != null) {
                val hoursAgo = ChronoUnit.HOURS.between(uploadDate, now).coerceAtLeast(0)
                score += when {
                    hoursAgo <= 24 -> 14.0
                    hoursAgo <= 72 -> 9.0
                    hoursAgo <= 168 -> 4.0
                    else -> 0.0
                }
            }
            return score + Random.nextDouble(0.0, 5.0)
        }

        // 1. Populate What's New (60%): Prioritize real subscribed channels sorted newest-first,
        //    never fabricating subscriptions. Unwatched items stay ahead of already-finished ones.
        val cleanSubs = filterNegativeSignals(ctx, subs)
            .filter { isEligible(it, allowLive = false) }
            .sortedWith(
                compareBy<StreamInfoItem> { hist.finishedUrls.contains(it.url.orEmpty()) }
                    .thenByDescending { it.uploadDate?.offsetDateTime()?.toEpochSecond() ?: Long.MIN_VALUE }
            )
        val whatsNewBucket = buckets.getValue(FeedCategory.WHATS_NEW)
        for (item in cleanSubs) {
            val key = normalizeVideoKey(item)
            if (usedKeys.add(key)) {
                whatsNewBucket.add(item)
            }
        }

        // 2. Populate the 5 Kiosk categories strictly by their kiosk mapping.
        //    LIVE streams are isolated exclusively to the LIVE bucket (5%).
        val generalTrendingFallback = mutableListOf<StreamInfoItem>()
        for ((kioskId, rawItems) in kiosksMap) {
            val category = mapKioskToCategory(kioskId, ctx)
            val cleanItems = filterNegativeSignals(ctx, rawItems)
            if (category != null) {
                val allowLive = (category == FeedCategory.LIVE)
                val scored = cleanItems
                    .filter { isEligible(it, allowLive = allowLive) }
                    .map { it to scoreNonSubsItem(it, 20.0) }
                    .sortedByDescending { it.second }
                    .map { it.first }
                val targetBucket = buckets.getValue(category)
                for (item in scored) {
                    val key = normalizeVideoKey(item)
                    if (usedKeys.add(key)) {
                        targetBucket.add(item)
                    }
                }
            } else {
                generalTrendingFallback.addAll(cleanItems.filter { isEligible(it, allowLive = false) })
            }
        }

        // 3. If What's New has fewer items than needed (e.g. user has few/no subscriptions),
        //    supplement AFTER real subs with real non-LIVE discovery items (half-watched, related, search, Trending).
        val discoveryFallback = filterNegativeSignals(
            ctx,
            hist.halfWatchedItems + related + searchItems + generalTrendingFallback
        )
            .filter { isEligible(it, allowLive = false) }
            .map { it to scoreNonSubsItem(it, 18.0) }
            .sortedByDescending { it.second }
            .map { it.first }

        for (item in discoveryFallback) {
            val key = normalizeVideoKey(item)
            if (usedKeys.add(key)) {
                whatsNewBucket.add(item)
            }
        }

        // 4. Build balanced 20-item blocks with 60/10/5/15/5/5 proportions and intelligent interleaving.
        val blockSize = 20
        val result = mutableListOf<StreamInfoItem>()
        val recentChannels = ArrayDeque<String>()
        var lastCategory: FeedCategory? = null
        var lastChannel = ""

        // Redistribution priority never inflates LIVE with extra slots from other categories
        val redistributionOrder = listOf(
            FeedCategory.WHATS_NEW,
            FeedCategory.TRENDING_MOVIES,
            FeedCategory.TRENDING_MUSIC,
            FeedCategory.GAMING_TRENDS,
            FeedCategory.TRENDING_PODCASTS,
            FeedCategory.LIVE
        )

        for (blockIdx in 0 until maxBlocks) {
            val totalRemaining = buckets.values.sumOf { it.size }
            if (totalRemaining == 0) break

            val blockTarget = minOf(blockSize, totalRemaining)
            val blockCounts = mutableMapOf<FeedCategory, Int>()
            var missingSlots = 0

            for (cat in FeedCategory.values()) {
                val available = buckets.getValue(cat).size
                val desired = minOf(cat.quotaPerBlock, available)
                if (desired > 0) {
                    blockCounts[cat] = desired
                }
                missingSlots += (cat.quotaPerBlock - desired)
            }

            // Gracefully redistribute unavailable slots to categories that still have real items
            while (missingSlots > 0 && result.size + blockCounts.values.sum() < result.size + totalRemaining) {
                var redistributed = false
                for (cat in redistributionOrder) {
                    if (missingSlots <= 0) break
                    val currentlyAllocated = blockCounts[cat] ?: 0
                    val available = buckets.getValue(cat).size
                    if (available > currentlyAllocated) {
                        blockCounts[cat] = currentlyAllocated + 1
                        missingSlots--
                        redistributed = true
                    }
                }
                if (!redistributed) break
            }

            val slotsInThisBlock = blockCounts.values.sum().coerceAtMost(blockTarget)
            for (slotIdx in 0 until slotsInThisBlock) {
                val activeCats = blockCounts.filter { it.value > 0 }.keys
                if (activeCats.isEmpty()) break

                val nonConsecutiveCats = activeCats.filter { it != lastCategory }
                val candidateCats = if (nonConsecutiveCats.isNotEmpty()) nonConsecutiveCats else activeCats.toList()

                // Weighted random pick proportional to remaining slots in this block
                val totalWeight = candidateCats.sumOf { blockCounts.getValue(it) }
                var roll = Random.nextInt(totalWeight)
                var chosenCat = candidateCats.first()
                for (cat in candidateCats) {
                    roll -= blockCounts.getValue(cat)
                    if (roll < 0) {
                        chosenCat = cat
                        break
                    }
                }

                val queue = buckets.getValue(chosenCat)
                // Pick the earliest item in the category that avoids consecutive/recent same-channel repetition
                val lookahead = minOf(queue.size, if (chosenCat == FeedCategory.WHATS_NEW) 4 else 6)
                var pickIndex = 0
                for (idx in 0 until lookahead) {
                    val ch = queue[idx].uploaderName?.lowercase()?.trim().orEmpty()
                    if (ch.isEmpty() || (ch != lastChannel && !recentChannels.contains(ch))) {
                        pickIndex = idx
                        break
                    }
                }
                if (pickIndex == 0 && lookahead > 1) {
                    // Fallback: at least avoid immediate back-to-back channel repeat if possible
                    for (idx in 0 until lookahead) {
                        val ch = queue[idx].uploaderName?.lowercase()?.trim().orEmpty()
                        if (ch.isEmpty() || ch != lastChannel) {
                            pickIndex = idx
                            break
                        }
                    }
                }

                val picked = queue.removeAt(pickIndex)
                result.add(picked)

                val remainingInBlock = blockCounts.getValue(chosenCat) - 1
                if (remainingInBlock <= 0) {
                    blockCounts.remove(chosenCat)
                } else {
                    blockCounts[chosenCat] = remainingInBlock
                }

                lastCategory = chosenCat
                val pickedCh = picked.uploaderName?.lowercase()?.trim().orEmpty()
                lastChannel = pickedCh
                if (pickedCh.isNotEmpty()) {
                    recentChannels.addLast(pickedCh)
                    if (recentChannels.size > 3) recentChannels.removeFirst()
                }
            }
        }

        return result
    }

    fun prefetchImages(
        context: Context,
        items: List<StreamInfoItem>,
        startIndex: Int,
        count: Int
    ) {
        if (!ImageStrategy.shouldLoadImages() || items.isEmpty()) return
        val loader = SingletonImageLoader.get(context.applicationContext)
        val end = (startIndex + count).coerceAtMost(items.size)
        for (i in startIndex.coerceAtLeast(0) until end) {
            val item = items[i]
            val thumbUrl = ImageStrategy.choosePreferredImage(item.thumbnails)
            if (!thumbUrl.isNullOrEmpty()) {
                loader.enqueue(
                    ImageRequest.Builder(context.applicationContext)
                        .data(thumbUrl)
                        .build()
                )
            }
            val avatarUrl = ImageStrategy.choosePreferredImage(item.uploaderAvatars)
            if (!avatarUrl.isNullOrEmpty()) {
                loader.enqueue(
                    ImageRequest.Builder(context.applicationContext)
                        .data(avatarUrl)
                        .build()
                )
            }
        }
    }
}
