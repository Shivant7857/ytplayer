package org.schabi.newpipe.util

import android.content.Context
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import org.schabi.newpipe.extractor.ListExtractor
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.kiosk.KioskExtractor
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector
import org.schabi.newpipe.extractor.stream.StreamType

/**
 * Provides working YouTube discovery fallbacks for kiosks whose upstream
 * NewPipeExtractor endpoints were retired or emptied by YouTube
 * ("Trending", "trending_music", "trending_movies_and_shows").
 */
object YouTubeKioskFallback {

    private const val PAGE_PREFIX = "ytfb://"
    private val pageCounter = AtomicLong(0L)
    private val pageStates = ConcurrentHashMap<String, FallbackPageState>()

    private data class FallbackPageState(
        val kioskId: String,
        val queryIndex: Int,
        val searchPage: Page?,
        val seenKeys: MutableSet<String>
    )

    @JvmStatic
    fun isBrokenKiosk(kioskId: String?): Boolean {
        return kioskId == "Trending" ||
            kioskId == "trending_music" ||
            kioskId == "trending_movies_and_shows"
    }

    @JvmStatic
    fun isFallbackPage(page: Page?): Boolean {
        val url = page?.url ?: return false
        return url.startsWith(PAGE_PREFIX)
    }

    private fun queriesForKiosk(kioskId: String): List<String> {
        return when (kioskId) {
            "trending_music" -> listOf(
                "new music video 2026",
                "official music video hits",
                "top trending songs",
                "new hindi punjabi song"
            )

            "trending_movies_and_shows" -> listOf(
                "official movie trailer 2026",
                "new movie trailer",
                "upcoming movies trailer",
                "new series trailer"
            )

            else -> listOf(
                "trending videos today",
                "popular viral video",
                "new podcast episode",
                "gaming highlights"
            )
        }
    }

    private fun isShort(item: StreamInfoItem): Boolean {
        return item.streamType == StreamType.VIDEO_STREAM && item.duration in 1..64
    }

    private fun videoKey(item: StreamInfoItem): String {
        val raw = item.url?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        val vMatch = Regex("[?&]v=([A-Za-z0-9_-]{11})").find(raw)
        if (vMatch != null) return "yt:${vMatch.groupValues[1]}"
        val shortMatch = Regex("(?:youtu\\.be/|/shorts/|/live/)([A-Za-z0-9_-]{11})").find(raw)
        if (shortMatch != null) return "yt:${shortMatch.groupValues[1]}"
        return raw.lowercase()
    }

    private fun createTokenPage(state: FallbackPageState): Page {
        val token = "$PAGE_PREFIX${state.kioskId}/${pageCounter.incrementAndGet()}"
        pageStates[token] = state
        return Page(token)
    }

    private fun fetchSearchBatch(
        service: StreamingService,
        query: String,
        page: Page?,
        seenKeys: MutableSet<String>
    ): Pair<List<StreamInfoItem>, Page?> {
        val handler = service.searchQHFactory.fromQuery(query, emptyList(), "")
        val rawItems: List<org.schabi.newpipe.extractor.InfoItem>
        val nextPage: Page?
        if (page == null) {
            val info = SearchInfo.getInfo(service, handler)
            rawItems = info.relatedItems
            nextPage = info.nextPage
        } else {
            val infoPage = SearchInfo.getMoreItems(service, handler, page)
            rawItems = infoPage.items
            nextPage = infoPage.nextPage
        }
        val items = rawItems
            .filterIsInstance<StreamInfoItem>()
            .filter { !isShort(it) }
            .filter { item ->
                val k = videoKey(item)
                k.isNotEmpty() && seenKeys.add(k)
            }
        return items to nextPage
    }

    private fun fetchTrendingAggregate(
        service: StreamingService,
        seenKeys: MutableSet<String>
    ): List<StreamInfoItem> {
        val collected = mutableListOf<StreamInfoItem>()
        val workingKiosks = listOf("trending_gaming", "trending_podcasts_episodes")
        for (kid in workingKiosks) {
            try {
                val lh = service.kioskList.getListLinkHandlerFactoryByType(kid).fromId(kid)
                val info = KioskInfo.getInfo(service, lh.url)
                info.relatedItems
                    .filterIsInstance<StreamInfoItem>()
                    .filter { !isShort(it) && !StreamTypeUtil.isLiveStream(it.streamType) }
                    .take(8)
                    .forEach { item ->
                        val k = videoKey(item)
                        if (k.isNotEmpty() && seenKeys.add(k)) {
                            collected.add(item)
                        }
                    }
            } catch (_: Throwable) {
            }
        }
        return collected
    }

    @JvmStatic
    fun getKioskInfo(
        context: Context,
        serviceId: Int,
        kioskId: String
    ): Single<KioskInfo> {
        return Single.fromCallable {
            val service = NewPipe.getService(serviceId)
            val linkHandler = service.kioskList
                .getListLinkHandlerFactoryByType(kioskId)
                .fromId(kioskId)
            val seenKeys = ConcurrentHashMap.newKeySet<String>()
            val queries = queriesForKiosk(kioskId)

            val combined = mutableListOf<StreamInfoItem>()
            if (kioskId == "Trending") {
                combined.addAll(fetchTrendingAggregate(service, seenKeys))
            }

            var nextQueryIdx = 0
            var nextSearchPage: Page? = null
            if (queries.isNotEmpty()) {
                val (searchItems, page) = fetchSearchBatch(service, queries[0], null, seenKeys)
                combined.addAll(searchItems)
                if (page != null) {
                    nextSearchPage = page
                    nextQueryIdx = 0
                } else if (queries.size > 1) {
                    nextQueryIdx = 1
                } else {
                    nextQueryIdx = queries.size
                }
            }

            if (kioskId == "Trending") {
                combined.shuffle()
            }

            val nextPage = if (nextSearchPage != null || nextQueryIdx < queries.size) {
                createTokenPage(
                    FallbackPageState(
                        kioskId = kioskId,
                        queryIndex = nextQueryIdx,
                        searchPage = nextSearchPage,
                        seenKeys = seenKeys
                    )
                )
            } else {
                null
            }

            val title = KioskTranslator.getTranslatedKioskName(kioskId, context)
            val extractor = object : KioskExtractor<StreamInfoItem>(service, linkHandler, kioskId) {
                override fun onFetchPage(downloader: Downloader) {}
                override fun getName(): String = title
                override fun getInitialPage(): InfoItemsPage<StreamInfoItem> {
                    val collector = StreamInfoItemsCollector(serviceId)
                    // Build InfoItemsPage directly from already-extracted StreamInfoItems
                    return InfoItemsPage(combined, nextPage, emptyList())
                }

                override fun getPage(page: Page): InfoItemsPage<StreamInfoItem> {
                    return InfoItemsPage.emptyPage()
                }
            }
            KioskInfo.getInfo(extractor)
        }.subscribeOn(Schedulers.io())
    }

    @JvmStatic
    fun getMoreKioskItems(
        serviceId: Int,
        page: Page?
    ): Single<ListExtractor.InfoItemsPage<StreamInfoItem>> {
        return Single.fromCallable {
            val token = page?.url ?: return@fromCallable ListExtractor.InfoItemsPage.emptyPage()
            val state = pageStates.remove(token)
                ?: return@fromCallable ListExtractor.InfoItemsPage.emptyPage()
            val service = NewPipe.getService(serviceId)
            val queries = queriesForKiosk(state.kioskId)
            if (state.queryIndex >= queries.size) {
                return@fromCallable ListExtractor.InfoItemsPage.emptyPage()
            }

            val (items, nextSearchPage) = fetchSearchBatch(
                service,
                queries[state.queryIndex],
                state.searchPage,
                state.seenKeys
            )

            var nextQueryIdx = state.queryIndex
            var nextPageObj = nextSearchPage
            if (nextPageObj == null) {
                nextQueryIdx += 1
            }

            val nextToken = if (nextPageObj != null || nextQueryIdx < queries.size) {
                createTokenPage(
                    FallbackPageState(
                        kioskId = state.kioskId,
                        queryIndex = nextQueryIdx,
                        searchPage = nextPageObj,
                        seenKeys = state.seenKeys
                    )
                )
            } else {
                null
            }

            ListExtractor.InfoItemsPage(items, nextToken, emptyList())
        }.subscribeOn(Schedulers.io())
    }

    /**
     * Used by [YouTubeFeedEngine] to populate Music / Movies & Shows buckets
     * when the upstream YouTube Charts kiosks return empty.
     */
    fun fetchStreamsForFeed(
        serviceId: Int,
        kioskId: String,
        page: Page? = null
    ): Pair<List<StreamInfoItem>, Page?> {
        if (serviceId != ServiceList.YouTube.serviceId) return emptyList<StreamInfoItem>() to null
        return try {
            val service = NewPipe.getService(serviceId)
            val queries = queriesForKiosk(kioskId)
            if (page == null) {
                val seen = HashSet<String>()
                val (items, nextSearchPage) = fetchSearchBatch(service, queries.first(), null, seen)
                val nextToken = if (nextSearchPage != null || queries.size > 1) {
                    createTokenPage(
                        FallbackPageState(
                            kioskId = kioskId,
                            queryIndex = if (nextSearchPage != null) 0 else 1,
                            searchPage = nextSearchPage,
                            seenKeys = seen
                        )
                    )
                } else {
                    null
                }
                items to nextToken
            } else {
                val state = pageStates.remove(page.url) ?: return emptyList<StreamInfoItem>() to null
                if (state.queryIndex >= queries.size) return emptyList<StreamInfoItem>() to null
                val (items, nextSearchPage) = fetchSearchBatch(
                    service,
                    queries[state.queryIndex],
                    state.searchPage,
                    state.seenKeys
                )
                val nextIdx = if (nextSearchPage != null) state.queryIndex else state.queryIndex + 1
                val nextToken = if (nextSearchPage != null || nextIdx < queries.size) {
                    createTokenPage(
                        FallbackPageState(
                            kioskId = state.kioskId,
                            queryIndex = nextIdx,
                            searchPage = nextSearchPage,
                            seenKeys = state.seenKeys
                        )
                    )
                } else {
                    null
                }
                items to nextToken
            }
        } catch (_: Throwable) {
            emptyList<StreamInfoItem>() to null
        }
    }
}
