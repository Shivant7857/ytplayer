package org.schabi.newpipe.local.feed.service

import android.content.Context
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import io.reactivex.rxjava3.subjects.PublishSubject
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.feed.FeedInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.local.feed.FeedDatabaseManager
import org.schabi.newpipe.util.YouTubeFeedEngine

/**
 * Lightweight rolling auto-refresh manager.
 *
 * Instead of hammering every subscribed channel in one heavy batch, it pings a small
 * rolling window (4-5 oldest-checked channels) via fast RSS/Atom [FeedInfo] checks,
 * inserts newly discovered uploads into [FeedDatabaseManager], and notifies active UI
 * surfaces silently.
 */
object SmartFeedSyncManager {

    private const val CHANNEL_COOLDOWN_MINUTES = 4L
    private const val DEFAULT_BATCH_SIZE = 5
    private const val FOREGROUND_PING_INTERVAL_SEC = 60L

    private val isPingRunning = AtomicBoolean(false)
    private val newVideosSubject: PublishSubject<Int> = PublishSubject.create()

    @Volatile
    private var foregroundPingDisposable: Disposable? = null

    fun observeNewVideos(): Observable<Int> = newVideosSubject.hide()

    fun startForegroundPings(context: Context) {
        if (foregroundPingDisposable?.isDisposed == false) return
        val appCtx = context.applicationContext
        foregroundPingDisposable = Observable.interval(0L, FOREGROUND_PING_INTERVAL_SEC, TimeUnit.SECONDS)
            .flatMapSingle {
                pingNextBatch(appCtx, DEFAULT_BATCH_SIZE)
                    .onErrorReturnItem(0)
            }
            .subscribeOn(Schedulers.io())
            .subscribe({}, {})
    }

    fun stopForegroundPings() {
        foregroundPingDisposable?.dispose()
        foregroundPingDisposable = null
    }

    /**
     * Pings up to [batchSize] outdated subscriptions (oldest-synced first) and returns
     * the count of newly discovered streams.
     */
    fun pingNextBatch(
        context: Context,
        batchSize: Int = DEFAULT_BATCH_SIZE
    ): Single<Int> {
        val appCtx = context.applicationContext
        return Single.fromCallable {
            if (!isPingRunning.compareAndSet(false, true)) {
                return@fromCallable 0
            }
            try {
                val db = FeedDatabaseManager(appCtx)
                val threshold = OffsetDateTime.now(ZoneOffset.UTC)
                    .minusMinutes(CHANNEL_COOLDOWN_MINUTES)
                val outdated = db.outdatedSubscriptionsForGroup(
                    FeedGroupEntity.GROUP_ALL_ID,
                    threshold
                ).blockingFirst(emptyList())

                if (outdated.isEmpty()) {
                    return@fromCallable 0
                }

                val batch = outdated.take(batchSize)
                val newlyFound = mutableListOf<StreamInfoItem>()

                // Fetch small rolling batch in parallel with short timeout
                val results = Observable.fromIterable(batch)
                    .flatMapSingle { sub ->
                        Single.fromCallable {
                            try {
                                val service = NewPipe.getService(sub.serviceId)
                                val info = FeedInfo.getInfo(service, sub.url)
                                sub to info.relatedItems.filterIsInstance<StreamInfoItem>()
                            } catch (_: Throwable) {
                                sub to emptyList<StreamInfoItem>()
                            }
                        }
                            .timeout(5, TimeUnit.SECONDS)
                            .subscribeOn(Schedulers.io())
                            .onErrorReturnItem(sub to emptyList())
                    }
                    .toList()
                    .blockingGet()

                for ((sub, items) in results) {
                    if (items.isNotEmpty()) {
                        for (item in items) {
                            if (!db.doesStreamExist(item)) {
                                newlyFound.add(item)
                            }
                        }
                        db.upsertAll(sub.uid, items)
                    } else {
                        // Still advance lastUpdated so an empty/unavailable channel doesn't block the queue
                        db.upsertAll(sub.uid, emptyList())
                    }
                }

                if (newlyFound.isNotEmpty()) {
                    val ytId = ServiceList.YouTube.serviceId
                    val ytNew = newlyFound.filter { it.serviceId == ytId }
                    if (ytNew.isNotEmpty()) {
                        YouTubeFeedEngine.prependNewSubscriptionStreams(ytId, ytNew)
                    }
                    newVideosSubject.onNext(newlyFound.size)
                }

                newlyFound.size
            } catch (_: Throwable) {
                0
            } finally {
                isPingRunning.set(false)
            }
        }.subscribeOn(Schedulers.io())
    }
}
