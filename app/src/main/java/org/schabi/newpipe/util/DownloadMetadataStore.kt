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
        val streamInfoFilePath: String = ""
    )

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
    fun saveMetadata(context: Context, fileName: String?, info: StreamInfo?) {
        if (info == null) return
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val thumbUrl = ImageStrategy.choosePreferredImage(info.thumbnails) ?: ""
        val desc = info.description?.content ?: ""
        val uploadLabel = info.uploadDate?.let { Localization.compactRelativeTime(it.offsetDateTime()) }
            ?: Localization.normalizeTextualRelativeTime(info.textualUploadDate ?: "")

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
                streamInfoFilePath = obj.optString("streamInfoFilePath", "")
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

    @JvmStatic
    fun saveToGallery(context: Context, mission: Mission?, mimeType: String?) {
        if (mission == null || mission.storage == null || mission.storage.isInvalid) {
            Toast.makeText(context, "File not available", Toast.LENGTH_SHORT).show()
            return
        }
        val fileName = mission.storage.name ?: "media_${System.currentTimeMillis()}.mp4"
        val resolvedMime = mimeType?.takeIf { it.isNotBlank() && it != "*/*" } ?: "video/mp4"
        val lower = fileName.lowercase()
        val isAudio = resolvedMime.startsWith("audio/") ||
            lower.endsWith(".mp3") || lower.endsWith(".m4a") ||
            lower.endsWith(".opus") || lower.endsWith(".ogg") ||
            lower.endsWith(".aac") || lower.endsWith(".flac")
        val subFolder = if (isAudio) "ytplayer/Audio" else "ytplayer/Video"

        Thread {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                        put(MediaStore.MediaColumns.MIME_TYPE, resolvedMime)
                        put(
                            MediaStore.MediaColumns.RELATIVE_PATH,
                            "${Environment.DIRECTORY_DOWNLOADS}/$subFolder"
                        )
                    }
                    val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                    val destUri = context.contentResolver.insert(collection, values)
                        ?: throw IllegalStateException("Could not create MediaStore entry")

                    context.contentResolver.openInputStream(mission.storage.uri)?.use { input ->
                        context.contentResolver.openOutputStream(destUri)?.use { output ->
                            input.copyTo(output)
                        }
                    } ?: throw IllegalStateException("Could not read downloaded file")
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
                    context.contentResolver.openInputStream(mission.storage.uri)?.use { input ->
                        FileOutputStream(destFile).use { output ->
                            input.copyTo(output)
                        }
                    } ?: throw IllegalStateException("Could not read downloaded file")

                    MediaScannerConnection.scanFile(
                        context.applicationContext,
                        arrayOf(destFile.absolutePath),
                        arrayOf(resolvedMime),
                        null
                    )
                }

                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(
                        context,
                        "Saved to Downloads/$subFolder: $fileName",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: Exception) {
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(
                        context,
                        "Save failed: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }.start()
    }

    @JvmStatic
    fun copyMissionToUri(context: Context, mission: Mission?, destUri: Uri?) {
        if (mission == null || mission.storage == null || mission.storage.isInvalid || destUri == null) {
            Toast.makeText(context, "Unable to export file", Toast.LENGTH_SHORT).show()
            return
        }
        val fileName = mission.storage.name ?: "media"
        Thread {
            try {
                context.contentResolver.openInputStream(mission.storage.uri)?.use { input ->
                    context.contentResolver.openOutputStream(destUri)?.use { output ->
                        input.copyTo(output)
                    }
                } ?: throw IllegalStateException("Could not open streams")
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(context, "Saved: $fileName", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(context, "Save failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }
}
