package org.schabi.newpipe.util

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import android.widget.Toast
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.comments.CommentsInfo
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.util.image.ImageStrategy
import us.shandian.giga.get.Mission

object DownloadMetadataStore {

    private const val TAG = "DownloadMetadataStore"
    private const val PREFS_NAME = "yt_download_metadata_prefs"
    private val pendingLatches = ConcurrentHashMap<String, CountDownLatch>()
    @Volatile
    private var pendingPlaylistName: String = ""
    @Volatile
    private var pendingPlaylistSetAtMs: Long = 0L

    data class SeriesSeasonInfo(
        val seriesName: String,
        val seasonName: String
    )

    data class DownloadMeta(
        val serviceId: Int = 0,
        val title: String,
        val uploaderName: String,
        val uploaderUrl: String = "",
        val thumbnailUrl: String,
        val localThumbPath: String = "",
        val description: String,
        val duration: Long,
        val viewCount: Long,
        val likeCount: Long = -1L,
        val textualUploadDate: String = "",
        val sourceUrl: String,
        val lyrics: String = "",
        val commentsFilePath: String = "",
        val streamInfoFilePath: String = "",
        val playlistName: String = "",
        val seriesName: String = "",
        val seasonName: String = "",
        val customFolder: String = "",
        val isMusic: Boolean = false,
        val movedToGallery: Boolean = false,
        val linkedMusicPath: String = ""
    )

    @JvmStatic
    fun setPendingPlaylistContext(playlistName: String?) {
        pendingPlaylistName = playlistName?.trim() ?: ""
        pendingPlaylistSetAtMs = System.currentTimeMillis()
    }

    @JvmStatic
    fun consumePendingPlaylistContext(): String {
        val age = System.currentTimeMillis() - pendingPlaylistSetAtMs
        val current = if (age in 0..120_000L) pendingPlaylistName else ""
        pendingPlaylistName = ""
        return current
    }

    @JvmStatic
    fun peekPendingPlaylistContext(): String {
        val age = System.currentTimeMillis() - pendingPlaylistSetAtMs
        return if (age in 0..120_000L) pendingPlaylistName else ""
    }

    @JvmStatic
    fun parseSeriesAndSeason(title: String?, playlistName: String?): SeriesSeasonInfo {
        val cleanPlaylist = sanitizeSegment(playlistName ?: "")
        val seasonRegex = Regex(
            "(?i)\\b(?:season|seas\\.?|s)\\s*0*(\\d{1,2})\\b|\\b(\\d{1,2})(?:st|nd|rd|th)\\s+season\\b"
        )
        val epRegex = Regex(
            "(?i)(?:\\s*[-|:•]\\s*)?(?:\\b(?:episode|ep\\.?|e)\\s*0*\\d{1,4}\\b|#\\d+\\b|\\bpart\\s*\\d+\\b).*$"
        )
        val noiseRegex = Regex(
            "(?i)(?:\\[[^\\]]*]|\\([^)]*(?:dub|sub|hindi|eng|1080p|720p|4k|hd|official)[^)]*\\))"
        )

        if (cleanPlaylist.isNotEmpty()) {
            val cleanedPl = cleanPlaylist.replace(noiseRegex, " ").replace(Regex("\\s+"), " ").trim()
            val match = seasonRegex.find(cleanedPl)
            if (match != null) {
                val seasonNum = (match.groupValues[1].ifEmpty { match.groupValues[2] }).toIntOrNull()
                val baseShow = cleanedPl.substring(0, match.range.first)
                    .trim(' ', '-', ':', '|', '•', '_')
                    .ifEmpty { cleanedPl }
                val seasonLabel = if (seasonNum != null) "Season $seasonNum" else ""
                return SeriesSeasonInfo(sanitizeSegment(baseShow), seasonLabel)
            }
            return SeriesSeasonInfo(sanitizeSegment(cleanedPl), "")
        }

        val rawTitle = (title ?: "").trim()
        if (rawTitle.isEmpty()) return SeriesSeasonInfo("", "")

        val cleanedTitle = rawTitle.replace(noiseRegex, " ").replace(Regex("\\s+"), " ").trim()
        val sMatch = seasonRegex.find(cleanedTitle)
        if (sMatch != null) {
            val seasonNum = (sMatch.groupValues[1].ifEmpty { sMatch.groupValues[2] }).toIntOrNull()
            val baseShow = cleanedTitle.substring(0, sMatch.range.first)
                .trim(' ', '-', ':', '|', '•', '_')
            if (baseShow.length >= 2) {
                val seasonLabel = if (seasonNum != null) "Season $seasonNum" else ""
                return SeriesSeasonInfo(sanitizeSegment(baseShow), seasonLabel)
            }
        }

        val eMatch = epRegex.find(cleanedTitle)
        if (eMatch != null) {
            val baseShow = cleanedTitle.substring(0, eMatch.range.first)
                .trim(' ', '-', ':', '|', '•', '_')
            if (baseShow.length >= 3) {
                return SeriesSeasonInfo(sanitizeSegment(baseShow), "")
            }
        }

        return SeriesSeasonInfo("", "")
    }

    private fun sanitizeSegment(raw: String): String {
        return raw.replace(Regex("[\\\\/:*?\"<>|]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    @JvmStatic
    fun detectIsMusic(info: StreamInfo?, kind: Char): Boolean {
        if (info == null) return kind == 'a'
        val category = runCatching { info.category ?: "" }.getOrDefault("")
        if (category.equals("Music", ignoreCase = true)) return true

        val uploader = (info.uploaderName ?: "").lowercase()
        val title = (info.name ?: "").lowercase()
        val tagsText = runCatching { info.tags?.joinToString(" ")?.lowercase() ?: "" }
            .getOrDefault("")

        if (uploader.endsWith("- topic") || uploader.contains("vevo") ||
            uploader.endsWith(" records") || uploader.endsWith(" music")
        ) {
            return true
        }
        val musicKeywords = listOf(
            "official audio", "official music video", "lyric video", "lyrics",
            "full song", "audio song", "ost", "soundtrack", "lofi", "remix",
            "acoustic version", "music video", "(m/v)", " mv"
        )
        if (musicKeywords.any { title.contains(it) || tagsText.contains(it) }) {
            return true
        }
        return kind == 'a' && (tagsText.contains("music") || title.contains("song"))
    }

    private fun metaDir(context: Context): File {
        val dir = File(context.applicationContext.filesDir, "ytplayer_meta")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun keyHash(raw: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(raw.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    @JvmStatic
    fun awaitPendingExtras(fileName: String?, sourceUrl: String?, timeoutMs: Long) {
        val keys = listOfNotNull(
            fileName?.takeIf { it.isNotBlank() }?.let { "file_$it" },
            sourceUrl?.takeIf { it.isNotBlank() }?.let { "url_$it" }
        )
        for (k in keys) {
            pendingLatches[k]?.let { latch ->
                try {
                    latch.await(timeoutMs, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                }
            }
        }
    }

    @JvmStatic
    @JvmOverloads
    fun saveMetadata(
        context: Context,
        fileName: String?,
        info: StreamInfo?,
        explicitPlaylistName: String? = null,
        kind: Char = 'v'
    ) {
        if (info == null) return
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val thumbUrl = ImageStrategy.choosePreferredImage(info.thumbnails) ?: ""
        val desc = info.description?.content ?: ""
        val uploadLabel = info.uploadDate?.let { Localization.compactRelativeTime(it.offsetDateTime()) }
            ?: Localization.normalizeTextualRelativeTime(info.textualUploadDate ?: "")

        val effectivePlaylist = explicitPlaylistName?.trim()?.takeIf { it.isNotEmpty() }
            ?: consumePendingPlaylistContext()
        val parsedGroup = parseSeriesAndSeason(info.name, effectivePlaylist)
        val initialIsMusic = kind == 'a' && detectIsMusic(info, kind)

        val baseId = keyHash((info.url ?: "") + "|" + (fileName ?: ""))
        val dir = metaDir(appCtx)
        val streamInfoFile = File(dir, "$baseId.stream")
        val commentsFile = File(dir, "$baseId.comments")
        val thumbFile = File(dir, "$baseId.jpg")

        // Serialize StreamInfo synchronously so offline video detail/related metadata works immediately
        try {
            ObjectOutputStream(FileOutputStream(streamInfoFile)).use { it.writeObject(info) }
        } catch (e: Exception) {
            Log.w(TAG, "StreamInfo serialization skipped: ${e.message}")
        }

        val jsonObj = JSONObject().apply {
            put("serviceId", info.serviceId)
            put("title", info.name ?: "")
            put("uploaderName", info.uploaderName ?: "")
            put("uploaderUrl", info.uploaderUrl ?: "")
            put("thumbnailUrl", thumbUrl)
            put("localThumbPath", if (thumbFile.exists()) thumbFile.absolutePath else "")
            put("description", desc)
            put("duration", info.duration)
            put("viewCount", info.viewCount)
            put("likeCount", info.likeCount)
            put("textualUploadDate", uploadLabel)
            put("sourceUrl", info.url ?: "")
            put("lyrics", "")
            put("commentsFilePath", if (commentsFile.exists()) commentsFile.absolutePath else "")
            put("streamInfoFilePath", if (streamInfoFile.exists()) streamInfoFile.absolutePath else "")
            put("playlistName", effectivePlaylist)
            put("seriesName", parsedGroup.seriesName)
            put("seasonName", parsedGroup.seasonName)
            put("customFolder", "")
            put("isMusic", initialIsMusic)
            put("movedToGallery", false)
            put("linkedMusicPath", "")
        }
        persistJson(prefs, fileName, info.url, jsonObj)

        val latch = CountDownLatch(1)
        if (!fileName.isNullOrBlank()) pendingLatches["file_$fileName"] = latch
        if (!info.url.isNullOrBlank()) pendingLatches["url_${info.url}"] = latch

        // Background fetch: high-res thumbnail file + top comments + lyrics/subtitles
        Thread {
            try {
                if (thumbUrl.isNotBlank() && !thumbFile.exists()) {
                    downloadBytesToFile(thumbUrl, thumbFile)
                    if (thumbFile.exists() && thumbFile.length() > 0) {
                        jsonObj.put("localThumbPath", thumbFile.absolutePath)
                    }
                }

                // Fetch & serialize comments for complete offline viewing
                val srcUrl = info.url
                if (!srcUrl.isNullOrBlank()) {
                    try {
                        val cached = InfoCache.getInstance()
                            .getFromKey(info.serviceId, srcUrl, InfoCache.Type.COMMENTS) as? CommentsInfo
                        val commentsInfo = cached
                            ?: CommentsInfo.getInfo(NewPipe.getService(info.serviceId), srcUrl)
                        if (commentsInfo != null) {
                            InfoCache.getInstance().putInfo(
                                info.serviceId, srcUrl, commentsInfo, InfoCache.Type.COMMENTS
                            )
                            ObjectOutputStream(FileOutputStream(commentsFile)).use {
                                it.writeObject(commentsInfo)
                            }
                            jsonObj.put("commentsFilePath", commentsFile.absolutePath)
                        }
                    } catch (e: Exception) {
                        Log.d(TAG, "Comments prefetch on download failed: ${e.message}")
                    }
                }

                // Fetch lyrics from lrclib.net or fall back to stream subtitle track
                val lyrics = fetchLyricsSync(info)
                if (lyrics.isNotBlank()) {
                    jsonObj.put("lyrics", lyrics)
                    if (kind == 'a') {
                        jsonObj.put("isMusic", true)
                    }
                }

                persistJson(prefs, fileName, info.url, jsonObj)
            } finally {
                latch.countDown()
                if (!fileName.isNullOrBlank()) pendingLatches.remove("file_$fileName")
                if (!info.url.isNullOrBlank()) pendingLatches.remove("url_${info.url}")
            }
        }.start()
    }

    private fun persistJson(
        prefs: android.content.SharedPreferences,
        fileName: String?,
        sourceUrl: String?,
        jsonObj: JSONObject
    ) {
        val raw = jsonObj.toString()
        val editor = prefs.edit()
        if (!fileName.isNullOrBlank()) editor.putString("file_$fileName", raw)
        if (!sourceUrl.isNullOrBlank()) editor.putString("url_$sourceUrl", raw)
        editor.apply()
    }

    private fun downloadBytesToFile(urlStr: String, target: File) {
        try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.use { input ->
                    FileOutputStream(target).use { output -> input.copyTo(output) }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun fetchLyricsSync(info: StreamInfo): String {
        val title = info.name ?: ""
        val artist = info.uploaderName ?: ""
        if (title.isNotBlank()) {
            try {
                val query = URLEncoder.encode("$title $artist", "UTF-8")
                val conn = (URL("https://lrclib.net/api/search?q=$query")
                    .openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 6000
                    setRequestProperty("User-Agent", "NewPipe-RedTube/1.0")
                }
                if (conn.responseCode == 200) {
                    val arr = JSONArray(conn.inputStream.bufferedReader().readText())
                    if (arr.length() > 0) {
                        val obj = arr.getJSONObject(0)
                        val synced = obj.optString("syncedLyrics", "")
                        val plain = obj.optString("plainLyrics", "")
                        val raw = if (synced.isNotBlank()) synced else plain
                        val cleaned = raw.replace(Regex("\\[\\d{2}:\\d{2}\\.\\d{2,3}]\\s*"), "").trim()
                        if (cleaned.isNotBlank()) return cleaned
                    }
                }
            } catch (_: Exception) {
            }
        }

        // Fall back to embedded/progressive YouTube subtitle captions if available
        try {
            val sub = info.subtitles.firstOrNull {
                it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP &&
                    (it.languageTag.startsWith("en", ignoreCase = true) || info.subtitles.size == 1)
            } ?: info.subtitles.firstOrNull { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }

            if (sub != null && sub.content.isNotBlank()) {
                val conn = (URL(sub.content).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 6000
                }
                if (conn.responseCode == 200) {
                    val body = conn.inputStream.bufferedReader().readText()
                    val text = body
                        .replace(Regex("<[^>]+>"), " ")
                        .replace(Regex("^\\d+\\s*$", RegexOption.MULTILINE), "")
                        .replace(Regex("\\d{2}:\\d{2}:\\d{2}[.,]\\d{3}\\s*-->.*"), "")
                        .replace(Regex("WEBVTT.*"), "")
                        .lines()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                        .joinToString("\n")
                    if (text.isNotBlank()) return text
                }
            }
        } catch (_: Exception) {
        }
        return ""
    }

    @JvmStatic
    fun aliasUrlMetadata(
        context: Context,
        fileName: String?,
        sourceUrl: String?,
        aliasUrl: String?
    ) {
        if (aliasUrl.isNullOrBlank()) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = (!fileName.isNullOrBlank()).let {
            if (it) prefs.getString("file_$fileName", null) else null
        } ?: (!sourceUrl.isNullOrBlank()).let {
            if (it) prefs.getString("url_$sourceUrl", null) else null
        } ?: return
        prefs.edit().putString("url_$aliasUrl", raw).apply()
    }

    @JvmStatic
    fun getMetadata(context: Context, fileName: String?, sourceUrl: String?): DownloadMeta? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = (!fileName.isNullOrBlank()).let {
            if (it) prefs.getString("file_$fileName", null) else null
        } ?: (!sourceUrl.isNullOrBlank()).let {
            if (it) prefs.getString("url_$sourceUrl", null) else null
        } ?: return null

        return try {
            val obj = JSONObject(raw)
            DownloadMeta(
                serviceId = obj.optInt("serviceId", 0),
                title = obj.optString("title", ""),
                uploaderName = obj.optString("uploaderName", ""),
                uploaderUrl = obj.optString("uploaderUrl", ""),
                thumbnailUrl = obj.optString("thumbnailUrl", ""),
                localThumbPath = obj.optString("localThumbPath", ""),
                description = obj.optString("description", ""),
                duration = obj.optLong("duration", -1L),
                viewCount = obj.optLong("viewCount", -1L),
                likeCount = obj.optLong("likeCount", -1L),
                textualUploadDate = obj.optString("textualUploadDate", ""),
                sourceUrl = obj.optString("sourceUrl", ""),
                lyrics = obj.optString("lyrics", ""),
                commentsFilePath = obj.optString("commentsFilePath", ""),
                streamInfoFilePath = obj.optString("streamInfoFilePath", ""),
                playlistName = obj.optString("playlistName", ""),
                seriesName = obj.optString("seriesName", ""),
                seasonName = obj.optString("seasonName", ""),
                customFolder = obj.optString("customFolder", ""),
                isMusic = obj.optBoolean("isMusic", false),
                movedToGallery = obj.optBoolean("movedToGallery", false),
                linkedMusicPath = obj.optString("linkedMusicPath", "")
            )
        } catch (_: Exception) {
            null
        }
    }

    @JvmStatic
    fun loadOfflineStreamInfo(context: Context, fileName: String?, sourceUrl: String?): StreamInfo? {
        val meta = getMetadata(context, fileName, sourceUrl) ?: return null
        val path = meta.streamInfoFilePath.takeIf { it.isNotBlank() } ?: return null
        val f = File(path)
        if (!f.exists()) return null
        return try {
            ObjectInputStream(FileInputStream(f)).use { it.readObject() as? StreamInfo }
        } catch (_: Exception) {
            null
        }
    }

    @JvmStatic
    fun loadOfflineCommentsInfo(context: Context, fileName: String?, sourceUrl: String?): CommentsInfo? {
        val meta = getMetadata(context, fileName, sourceUrl) ?: return null
        val path = meta.commentsFilePath.takeIf { it.isNotBlank() } ?: return null
        val f = File(path)
        if (!f.exists()) return null
        return try {
            ObjectInputStream(FileInputStream(f)).use { it.readObject() as? CommentsInfo }
        } catch (_: Exception) {
            null
        }
    }

    data class WatchStatus(
        val progressMillis: Long,
        val durationSeconds: Long,
        val fraction: Float,
        val isWatched: Boolean
    )

    @JvmStatic
    fun resolveWatchStatus(
        context: Context,
        mission: Mission?,
        meta: DownloadMeta?
    ): WatchStatus {
        if (mission == null) return WatchStatus(0L, 0L, 0f, false)
        val fileName = mission.storage?.name ?: ""
        val offlineUrl = if (fileName.isNotBlank()) {
            OfflineMediaPlaybackHelper.OFFLINE_URL_PREFIX + Uri.encode(fileName)
        } else {
            ""
        }
        val urls = listOfNotNull(
            mission.source?.takeIf { it.isNotBlank() },
            meta?.sourceUrl?.takeIf { it.isNotBlank() },
            offlineUrl.takeIf { it.isNotBlank() }
        ).distinct()

        var bestProgressMs = 0L
        var bestDurationSec = meta?.duration?.takeIf { it > 0L } ?: 0L
        var markedFinished = false

        try {
            val db = org.schabi.newpipe.NewPipeDatabase.getInstance(context.applicationContext)
            val streamDao = db.streamDAO()
            val stateDao = db.streamStateDAO()
            val serviceId = (meta?.serviceId ?: 0).toLong()

            for (url in urls) {
                val streamEntity = runCatching {
                    streamDao.getStream(serviceId, url).blockingFirst().firstOrNull()
                }.getOrNull() ?: continue

                if (bestDurationSec <= 0L && streamEntity.duration > 0L) {
                    bestDurationSec = streamEntity.duration
                }
                val state = runCatching {
                    stateDao.getState(streamEntity.uid).blockingFirst().firstOrNull()
                }.getOrNull() ?: continue

                if (state.progressMillis > bestProgressMs) {
                    bestProgressMs = state.progressMillis
                }
                if (bestDurationSec > 0L && state.isFinished(bestDurationSec)) {
                    markedFinished = true
                }
            }
        } catch (_: Exception) {
        }

        val isWatched = markedFinished ||
            (bestDurationSec > 0L && bestProgressMs >= bestDurationSec * 920L)
        val fraction = when {
            isWatched -> 1.0f
            bestDurationSec > 0L && bestProgressMs > 3000L ->
                (bestProgressMs / (bestDurationSec * 1000f)).coerceIn(0.03f, 0.99f)
            else -> 0f
        }
        return WatchStatus(bestProgressMs, bestDurationSec, fraction, isWatched)
    }

    @JvmStatic
    fun updateMetadataFields(
        context: Context,
        fileName: String?,
        sourceUrl: String?,
        updater: (JSONObject) -> Unit
    ) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = (!fileName.isNullOrBlank()).let {
            if (it) prefs.getString("file_$fileName", null) else null
        } ?: (!sourceUrl.isNullOrBlank()).let {
            if (it) prefs.getString("url_$sourceUrl", null) else null
        }
        val obj = try {
            if (!raw.isNullOrBlank()) JSONObject(raw) else JSONObject()
        } catch (_: Exception) {
            JSONObject()
        }
        updater(obj)
        persistJson(prefs, fileName, sourceUrl, obj)
    }

    @JvmStatic
    fun setCustomFolder(context: Context, mission: Mission?, folderName: String) {
        if (mission == null) return
        val fileName = mission.storage?.name
        val clean = sanitizeSegment(folderName)
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = (!fileName.isNullOrBlank()).let {
            if (it) prefs.getString("file_$fileName", null) else null
        } ?: (!mission.source.isNullOrBlank()).let {
            if (it) prefs.getString("url_${mission.source}", null) else null
        }
        val obj = try {
            if (!raw.isNullOrBlank()) JSONObject(raw) else JSONObject()
        } catch (_: Exception) {
            JSONObject()
        }
        obj.put("customFolder", clean)
        if (clean.isNotEmpty()) {
            obj.put("seriesName", clean)
            obj.put("seasonName", "")
        }
        if (!fileName.isNullOrBlank()) {
            prefs.edit().putString("file_$fileName", obj.toString()).apply()
        } else if (!mission.source.isNullOrBlank()) {
            prefs.edit().putString("url_${mission.source}", obj.toString()).apply()
        }
    }

    /**
     * Links music-detected audio into ytplayer/Music without duplicating file bytes on disk
     * (POSIX hardlink on app-private ext4/f2fs when available, plus virtual folder link).
     */
    @JvmStatic
    fun linkMusicFileIfEligible(context: Context, mission: Mission?) {
        if (mission == null || mission.storage == null || mission.storage.isInvalid) return
        val appCtx = context.applicationContext
        val fileName = mission.storage.name ?: return
        val lower = fileName.lowercase()
        val isAudio = mission.kind == 'a' || lower.endsWith(".mp3") || lower.endsWith(".m4a") ||
            lower.endsWith(".opus") || lower.endsWith(".ogg") || lower.endsWith(".aac")
        if (!isAudio) return

        Thread {
            try {
                awaitPendingExtras(fileName, mission.source, 3500L)
                val meta = getMetadata(appCtx, fileName, mission.source) ?: return@Thread
                val hasLyrics = meta.lyrics.isNotBlank()
                if (!meta.isMusic && !hasLyrics) return@Thread

                var linkPath = ""
                if (mission.storage.isDirect) {
                    runCatching {
                        val srcFile = File(java.net.URI.create(mission.storage.uri.toString()))
                        if (srcFile.exists()) {
                            val musicDir = org.schabi.newpipe.settings.NewPipeSettings
                                .getAppRootMusicLinkDir(appCtx)
                            val target = File(musicDir, srcFile.name)
                            if (target.absolutePath != srcFile.absolutePath) {
                                if (target.exists()) target.delete()
                                android.system.Os.link(srcFile.absolutePath, target.absolutePath)
                                linkPath = target.absolutePath
                            }
                        }
                    }
                }
                updateMetadataFields(appCtx, fileName, mission.source) { obj ->
                    obj.put("isMusic", true)
                    if (linkPath.isNotEmpty()) obj.put("linkedMusicPath", linkPath)
                }
            } catch (_: Exception) {
            }
        }.start()
    }

    @JvmStatic
    fun cleanupLinkedMusicFile(context: Context, mission: Mission?) {
        if (mission == null) return
        val fileName = mission.storage?.name
        val meta = getMetadata(context, fileName, mission.source) ?: return
        val linkPath = meta.linkedMusicPath
        if (linkPath.isNotBlank()) {
            runCatching {
                val f = File(linkPath)
                if (f.exists()) f.delete()
            }
        }
        updateMetadataFields(context, fileName, mission.source) { obj ->
            obj.put("linkedMusicPath", "")
        }
    }

    @JvmStatic
    fun saveToGallery(context: Context, mission: Mission?, mimeType: String?) {
        moveToGallery(context, mission, null, mimeType, null, null)
    }

    @JvmStatic
    @JvmOverloads
    fun moveToGallery(
        context: Context,
        mission: Mission?,
        downloadManager: us.shandian.giga.service.DownloadManager?,
        mimeType: String?,
        destUriOverride: Uri? = null,
        onComplete: (() -> Unit)? = null
    ) {
        if (mission == null || mission.storage == null || mission.storage.isInvalid) {
            Toast.makeText(context, "File not available", Toast.LENGTH_SHORT).show()
            return
        }
        val appCtx = context.applicationContext
        val fileName = mission.storage.name ?: "media_${System.currentTimeMillis()}.mp4"
        val resolvedMime = mimeType?.takeIf { it.isNotBlank() && it != "*/*" } ?: "video/mp4"
        val lower = fileName.lowercase()
        val isAudio = mission.kind == 'a' ||
            resolvedMime.startsWith("audio/") ||
            lower.endsWith(".mp3") || lower.endsWith(".m4a") ||
            lower.endsWith(".opus") || lower.endsWith(".ogg") ||
            lower.endsWith(".aac") || lower.endsWith(".flac")

        val meta = getMetadata(appCtx, fileName, mission.source)
        val subFolder = if (isAudio) {
            "ytplayer/Audio"
        } else {
            val series = sanitizeSegment(meta?.seriesName ?: "")
            val season = sanitizeSegment(meta?.seasonName ?: "")
            buildString {
                append("ytplayer/Video")
                if (series.isNotEmpty()) append('/').append(series)
                if (season.isNotEmpty()) append('/').append(season)
            }
        }

        Thread {
            try {
                // Ensure Title, Thumbnail cover art, and Lyrics are hardcoded inside the file first.
                AudioTagEmbedder.ensureTagsEmbeddedSync(appCtx, mission)

                val srcUri = mission.storage.uri
                var finalDestUri: Uri? = destUriOverride
                var copiedBytes = 0L

                if (destUriOverride != null) {
                    appCtx.contentResolver.openInputStream(srcUri)?.use { input ->
                        appCtx.contentResolver.openOutputStream(destUriOverride)?.use { output ->
                            copiedBytes = input.copyTo(output)
                        }
                    } ?: throw IllegalStateException("Could not read source file")
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                        put(MediaStore.MediaColumns.MIME_TYPE, resolvedMime)
                        put(
                            MediaStore.MediaColumns.RELATIVE_PATH,
                            "${Environment.DIRECTORY_DOWNLOADS}/$subFolder"
                        )
                    }
                    val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                    val destUri = appCtx.contentResolver.insert(collection, values)
                        ?: throw IllegalStateException("Could not create MediaStore entry")

                    appCtx.contentResolver.openInputStream(srcUri)?.use { input ->
                        appCtx.contentResolver.openOutputStream(destUri)?.use { output ->
                            copiedBytes = input.copyTo(output)
                        }
                    } ?: throw IllegalStateException("Could not read downloaded file")
                    finalDestUri = destUri
                } else {
                    @Suppress("DEPRECATION")
                    val downloadsDir = File(
                        Environment.getExternalStoragePublicDirectory(
                            Environment.DIRECTORY_DOWNLOADS
                        ),
                        subFolder
                    )
                    if (!downloadsDir.exists()) downloadsDir.mkdirs()
                    val destFile = File(downloadsDir, fileName)
                    appCtx.contentResolver.openInputStream(srcUri)?.use { input ->
                        FileOutputStream(destFile).use { output ->
                            copiedBytes = input.copyTo(output)
                        }
                    } ?: throw IllegalStateException("Could not read downloaded file")

                    MediaScannerConnection.scanFile(
                        appCtx,
                        arrayOf(destFile.absolutePath),
                        arrayOf(resolvedMime),
                        null
                    )
                    finalDestUri = Uri.fromFile(destFile)
                }

                // Move semantics: delete app-root binary if copy succeeded and source is inside app root
                if (copiedBytes > 0L && finalDestUri != null && finalDestUri != srcUri) {
                    val oldStorage = mission.storage
                    val isAppRoot = oldStorage.isDirect &&
                        org.schabi.newpipe.settings.NewPipeSettings
                            .isAppOwnedDirectPath(appCtx, srcUri.toString())

                    val newStorage = runCatching {
                        org.schabi.newpipe.streams.io.StoredFileHelper(
                            appCtx, null, finalDestUri, ""
                        )
                    }.getOrNull()

                    if (newStorage != null && !newStorage.isInvalid) {
                        if (downloadManager != null) {
                            downloadManager.relinkFinishedMissionStorage(mission, newStorage)
                        } else {
                            mission.storage = newStorage
                        }
                        if (isAppRoot) {
                            cleanupLinkedMusicFile(appCtx, mission)
                            runCatching { oldStorage.delete() }
                        }
                        updateMetadataFields(appCtx, fileName, mission.source) { obj ->
                            obj.put("movedToGallery", true)
                            obj.put("linkedMusicPath", "")
                        }
                    }
                }

                Handler(Looper.getMainLooper()).post {
                    onComplete?.invoke()
                    val label = if (destUriOverride != null) {
                        "Moved to selected location: $fileName"
                    } else {
                        "Moved to Downloads/$subFolder: $fileName"
                    }
                    Toast.makeText(context, label, Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(
                        context,
                        "Move failed: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }.start()
    }

    @JvmStatic
    fun copyMissionToUri(context: Context, mission: Mission?, destUri: Uri?) {
        moveToGallery(context, mission, null, null, destUri, null)
    }
}
