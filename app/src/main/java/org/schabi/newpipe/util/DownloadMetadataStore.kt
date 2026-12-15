package org.schabi.newpipe.util

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import org.json.JSONObject
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.util.image.ImageStrategy
import us.shandian.giga.get.Mission

object DownloadMetadataStore {

    private const val PREFS_NAME = "yt_download_metadata_prefs"

    data class DownloadMeta(
        val title: String,
        val uploaderName: String,
        val thumbnailUrl: String,
        val description: String,
        val duration: Long,
        val viewCount: Long,
        val sourceUrl: String
    )

    @JvmStatic
    fun saveMetadata(context: Context, fileName: String?, info: StreamInfo?) {
        if (info == null) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val thumbUrl = ImageStrategy.choosePreferredImage(info.thumbnails) ?: ""
        val desc = info.description?.content ?: ""
        val json = JSONObject().apply {
            put("title", info.name ?: "")
            put("uploaderName", info.uploaderName ?: "")
            put("thumbnailUrl", thumbUrl)
            put("description", desc)
            put("duration", info.duration)
            put("viewCount", info.viewCount)
            put("sourceUrl", info.url ?: "")
        }.toString()

        val editor = prefs.edit()
        if (!fileName.isNullOrBlank()) {
            editor.putString("file_$fileName", json)
        }
        if (!info.url.isNullOrBlank()) {
            editor.putString("url_${info.url}", json)
        }
        editor.apply()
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
                title = obj.optString("title", ""),
                uploaderName = obj.optString("uploaderName", ""),
                thumbnailUrl = obj.optString("thumbnailUrl", ""),
                description = obj.optString("description", ""),
                duration = obj.optLong("duration", -1L),
                viewCount = obj.optLong("viewCount", -1L),
                sourceUrl = obj.optString("sourceUrl", "")
            )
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
        val fileName = mission.storage.name ?: "video_${System.currentTimeMillis()}.mp4"
        val resolvedMime = mimeType?.takeIf { it.isNotBlank() && it != "*/*" } ?: "video/mp4"

        Thread {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                        put(MediaStore.MediaColumns.MIME_TYPE, resolvedMime)
                        put(
                            MediaStore.MediaColumns.RELATIVE_PATH,
                            Environment.DIRECTORY_DOWNLOADS + "/NewPipe"
                        )
                    }
                    val collection = if (resolvedMime.startsWith("video/")) {
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    } else if (resolvedMime.startsWith("audio/")) {
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                    } else {
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI
                    }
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
                        "NewPipe"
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

                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    Toast.makeText(
                        context,
                        "Saved to Downloads / Gallery: $fileName",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: Exception) {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    Toast.makeText(
                        context,
                        "Save failed: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }.start()
    }
}
