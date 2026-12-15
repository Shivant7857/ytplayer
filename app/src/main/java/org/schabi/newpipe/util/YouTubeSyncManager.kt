package org.schabi.newpipe.util

import android.content.Context
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.local.subscription.SubscriptionManager

object YouTubeSyncManager {

    data class SyncResult(
        val channelsSynced: Int,
        val playlistsSynced: Int
    )

    fun syncYouTubeToLocal(context: Context): Single<SyncResult> {
        return Single.fromCallable {
            val ctx = context.applicationContext
            val token = YouTubeAuthManager.getValidAccessToken(ctx)

            val subManager = SubscriptionManager(ctx)
            val db = NewPipeDatabase.getInstance(ctx)
            val playlistDao = db.playlistRemoteDAO()

            var channelsCount = 0
            var subPageToken: String? = null
            do {
                val url = buildString {
                    append("https://www.googleapis.com/youtube/v3/subscriptions")
                    append("?part=snippet&mine=true&maxResults=50")
                    if (!subPageToken.isNullOrEmpty()) {
                        append("&pageToken=").append(subPageToken)
                    }
                }
                val json = getJson(url, token)
                val items = json.optJSONArray("items")
                if (items != null) {
                    for (i in 0 until items.length()) {
                        val snippet = items.getJSONObject(i).optJSONObject("snippet") ?: continue
                        val resourceId = snippet.optJSONObject("resourceId") ?: continue
                        val channelId = resourceId.optString("channelId", "")
                        if (channelId.isEmpty()) continue
                        val title = snippet.optString("title", "Channel")
                        val thumb = extractBestThumb(snippet.optJSONObject("thumbnails"))
                        val entity = SubscriptionEntity(
                            serviceId = 0,
                            url = "https://www.youtube.com/channel/$channelId",
                            name = title,
                            avatarUrl = thumb
                        )
                        try {
                            subManager.insertSubscription(entity)
                            channelsCount++
                        } catch (_: Exception) {
                            // Ignore duplicate or constraint errors
                        }
                    }
                }
                subPageToken = json.optString("nextPageToken", "").ifEmpty { null }
            } while (subPageToken != null)

            var playlistsCount = 0
            var plPageToken: String? = null
            do {
                val url = buildString {
                    append("https://www.googleapis.com/youtube/v3/playlists")
                    append("?part=snippet,contentDetails&mine=true&maxResults=50")
                    if (!plPageToken.isNullOrEmpty()) {
                        append("&pageToken=").append(plPageToken)
                    }
                }
                val json = getJson(url, token)
                val items = json.optJSONArray("items")
                if (items != null) {
                    for (i in 0 until items.length()) {
                        val obj = items.getJSONObject(i)
                        val plId = obj.optString("id", "")
                        if (plId.isEmpty()) continue
                        val snippet = obj.optJSONObject("snippet") ?: continue
                        val details = obj.optJSONObject("contentDetails")
                        val title = snippet.optString("title", "Playlist")
                        val channelTitle = snippet.optString("channelTitle", "YouTube")
                        val thumb = extractBestThumb(snippet.optJSONObject("thumbnails"))
                        val count = details?.optLong("itemCount", 0L) ?: 0L

                        val entity = PlaylistRemoteEntity(
                            serviceId = 0,
                            orderingName = title,
                            url = "https://www.youtube.com/playlist?list=$plId",
                            thumbnailUrl = thumb,
                            uploader = channelTitle,
                            streamCount = count
                        )
                        try {
                            playlistDao.upsert(entity)
                            playlistsCount++
                        } catch (_: Exception) {
                            // Ignore duplicates
                        }
                    }
                }
                plPageToken = json.optString("nextPageToken", "").ifEmpty { null }
            } while (plPageToken != null)

            SyncResult(channelsCount, playlistsCount)
        }.subscribeOn(Schedulers.io())
    }

    private fun extractBestThumb(thumbs: JSONObject?): String? {
        if (thumbs == null) return null
        for (key in listOf("high", "medium", "default")) {
            val url = thumbs.optJSONObject(key)?.optString("url", "")
            if (!url.isNullOrEmpty()) return url
        }
        return null
    }

    private fun getJson(urlString: String, accessToken: String): JSONObject {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        val response = BufferedReader(InputStreamReader(stream)).use { it.readText() }
        val json = JSONObject(response)
        if (conn.responseCode !in 200..299) {
            throw IllegalStateException(
                json.optJSONObject("error")?.optString("message") ?: response
            )
        }
        return json
    }
}
