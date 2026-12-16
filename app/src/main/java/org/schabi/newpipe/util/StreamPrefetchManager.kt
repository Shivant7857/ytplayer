package org.schabi.newpipe.util

import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/**
 * Prefetches [org.schabi.newpipe.extractor.stream.StreamInfo] (video + audio stream URLs)
 * in the background into [InfoCache] for currently visible thumbnails and a window of
 * 8 items behind and 10 items ahead, so tapping any thumbnail starts playback immediately
 * without extraction delay.
 */
object StreamPrefetchManager {

    private const val LOOKBEHIND_COUNT = 3
    private const val LOOKAHEAD_COUNT = 6
    private const val ERROR_COOLDOWN_MS = 30_000L

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "StreamPrefetchWorker").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }
    private val scheduler = Schedulers.from(executor)
    private val inFlight: MutableSet<String> =
        Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val failedTimestamps = ConcurrentHashMap<String, Long>()
    private val disposables = CompositeDisposable()

    @JvmStatic
    fun prefetchAroundInfoList(items: List<InfoItem>?, anchorPosition: Int) {
        if (items.isNullOrEmpty() || anchorPosition < 0) return
        prefetchRange(items, anchorPosition, anchorPosition)
    }

    @JvmStatic
    fun prefetchRange(items: List<InfoItem>?, firstVisible: Int, lastVisible: Int) {
        if (items.isNullOrEmpty()) return
        val size = items.size
        val visStart = firstVisible.coerceIn(0, size - 1)
        val visEnd = lastVisible.coerceIn(visStart, size - 1)
        val rangeStart = (visStart - LOOKBEHIND_COUNT).coerceAtLeast(0)
        val rangeEnd = (visEnd + LOOKAHEAD_COUNT).coerceAtMost(size - 1)

        // Prioritize visible items first, then ahead, then behind
        val orderedIndices = ArrayList<Int>(rangeEnd - rangeStart + 1)
        for (i in visStart..visEnd) orderedIndices.add(i)
        for (i in (visEnd + 1)..rangeEnd) orderedIndices.add(i)
        for (i in (visStart - 1) downTo rangeStart) orderedIndices.add(i)

        for (idx in orderedIndices) {
            val stream = items[idx] as? StreamInfoItem ?: continue
            enqueuePrefetch(stream.serviceId, stream.url)
        }
    }

    @JvmStatic
    fun prefetchStreams(items: List<StreamInfoItem>?, firstVisible: Int, lastVisible: Int) {
        if (items.isNullOrEmpty()) return
        @Suppress("UNCHECKED_CAST")
        prefetchRange(items as List<InfoItem>, firstVisible, lastVisible)
    }

    @JvmStatic
    fun enqueuePrefetch(serviceId: Int, url: String?) {
        if (url.isNullOrBlank()) return
        if (InfoCache.getInstance().getFromKey(serviceId, url, InfoCache.Type.STREAM) != null) {
            return
        }
        val key = "$serviceId:$url"
        val now = System.currentTimeMillis()
        val lastFail = failedTimestamps[key]
        if (lastFail != null && now - lastFail < ERROR_COOLDOWN_MS) {
            return
        }
        if (!inFlight.add(key)) {
            return
        }
        val d = ExtractorHelper.getStreamInfo(serviceId, url, false)
            .subscribeOn(scheduler)
            .subscribe(
                { inFlight.remove(key) },
                {
                    failedTimestamps[key] = System.currentTimeMillis()
                    inFlight.remove(key)
                }
            )
        disposables.add(d)
    }
}
