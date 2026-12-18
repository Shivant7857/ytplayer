package org.schabi.newpipe.download

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.preference.PreferenceManager
import java.util.ArrayList
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.VideoStream
import org.schabi.newpipe.info_list.dialog.YtActionCardDialog
import org.schabi.newpipe.settings.NewPipeSettings
import org.schabi.newpipe.streams.io.StoredDirectoryHelper
import org.schabi.newpipe.streams.io.StoredFileHelper
import org.schabi.newpipe.util.DownloadMetadataStore
import org.schabi.newpipe.util.ExtractorHelper
import org.schabi.newpipe.util.FilenameUtils
import us.shandian.giga.get.MissionRecoveryInfo
import us.shandian.giga.postprocessing.Postprocessing
import us.shandian.giga.service.DownloadManager
import us.shandian.giga.service.DownloadManagerService

/**
 * Starts batch downloads for multi-selected playlist items with one preset choice,
 * saving organized Series/Season video folders or Audio (+ Music links) without prompts.
 */
object BulkDownloadHelper {

    private enum class Preset {
        VIDEO_BEST, VIDEO_720, AUDIO_BEST
    }

    @JvmStatic
    fun showBulkDownloadSheet(
        context: Context,
        items: List<StreamInfoItem>,
        playlistName: String?,
        onEnqueued: (() -> Unit)? = null
    ) {
        if (items.isEmpty()) return
        val subtitle = if (!playlistName.isNullOrBlank()) {
            "${items.size} videos • $playlistName"
        } else {
            "${items.size} selected items"
        }
        YtActionCardDialog.show(
            context = context,
            title = "Bulk Download (${items.size})",
            subtitle = subtitle,
            thumbnailUrl = null,
            thumbnails = items.firstOrNull()?.thumbnails,
            fallbackThumbRes = R.drawable.ic_file_download,
            actions = listOf(
                YtActionCardDialog.ActionItem("Best Quality Video (up to 4K)", R.drawable.ic_movie) {
                    enqueueBatch(context, items, playlistName, Preset.VIDEO_BEST, onEnqueued)
                },
                YtActionCardDialog.ActionItem("HD Video (720p)", R.drawable.ic_movie) {
                    enqueueBatch(context, items, playlistName, Preset.VIDEO_720, onEnqueued)
                },
                YtActionCardDialog.ActionItem("Audio Only (Best MP3/M4A)", R.drawable.ic_headset) {
                    enqueueBatch(context, items, playlistName, Preset.AUDIO_BEST, onEnqueued)
                }
            )
        )
    }

    private fun enqueueBatch(
        context: Context,
        items: List<StreamInfoItem>,
        playlistName: String?,
        preset: Preset,
        onEnqueued: (() -> Unit)?
    ) {
        val appCtx = context.applicationContext
        val cleanList = items.toList()
        Toast.makeText(
            context,
            "Starting ${cleanList.size} downloads...",
            Toast.LENGTH_SHORT
        ).show()
        onEnqueued?.invoke()

        Thread {
            var started = 0
            var lastError: String? = null
            for (item in cleanList) {
                try {
                    val info = ExtractorHelper.getStreamInfo(item.serviceId, item.url, true)
                        .blockingGet()
                    if (enqueueSingleInfo(appCtx, info, playlistName, preset)) {
                        started++
                    }
                } catch (e: Exception) {
                    lastError = e.message
                    android.util.Log.e("BulkDownloadHelper", "Batch item failed: ${item.url}", e)
                }
            }
            val finalCount = started
            val errMsg = lastError
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                val msg = if (finalCount == 0 && !errMsg.isNullOrBlank()) {
                    "Bulk download failed: $errMsg"
                } else {
                    "Enqueued $finalCount/${cleanList.size} downloads"
                }
                Toast.makeText(appCtx, msg, Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun createMissionStorage(
        context: Context,
        dirFile: java.io.File,
        tag: String,
        fileName: String,
        mime: String
    ): StoredFileHelper? {
        val dirHelper = StoredDirectoryHelper(context, Uri.fromFile(dirFile), tag)
        if (!dirHelper.mkdirs()) return null
        val created = dirHelper.createFile(fileName, mime) ?: return null
        return if (!created.isInvalid && created.canWrite()) created else null
    }

    private fun enqueueSingleInfo(
        context: Context,
        info: StreamInfo,
        playlistName: String?,
        preset: Preset
    ): Boolean {
        val baseTitle = FilenameUtils.createFilename(context, info.name ?: "media")
        val isAudio = preset == Preset.AUDIO_BEST
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)

        if (isAudio) {
            val audioList = info.audioStreams.orEmpty()
                .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            val selected = audioList
                .filter { it.format == MediaFormat.M4A }
                .maxByOrNull { it.averageBitrate }
                ?: audioList.maxByOrNull { it.averageBitrate }
                ?: return false

            val format = selected.format ?: MediaFormat.M4A
            val ext = if (format == MediaFormat.WEBMA_OPUS) "opus" else format.suffix
            val mime = if (format == MediaFormat.WEBMA_OPUS) "audio/ogg" else format.mimeType
            val fileName = "${baseTitle}_audio.$ext"
            val storage = createMissionStorage(
                context = context,
                dirFile = NewPipeSettings.getAppRootDownloadDir(context, "Audio"),
                tag = DownloadManager.TAG_AUDIO,
                fileName = fileName,
                mime = mime
            ) ?: return false

            val psName = when (format) {
                MediaFormat.M4A -> Postprocessing.ALGORITHM_M4A_NO_DASH
                MediaFormat.WEBMA_OPUS -> Postprocessing.ALGORITHM_OGG_FROM_WEBM_DEMUXER
                else -> null
            }
            DownloadMetadataStore.saveMetadata(context, storage.name, info, playlistName, 'a')
            DownloadManagerService.startMission(
                context,
                arrayOf(selected.content),
                storage,
                'a',
                3,
                info,
                psName,
                null,
                0L,
                ArrayList(listOf(MissionRecoveryInfo(selected)))
            )
            return true
        }

        val combinedStreams = info.videoStreams.orEmpty()
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
        val videoOnly = info.videoOnlyStreams.orEmpty()
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
        val allVideo = (videoOnly + combinedStreams)
            .sortedWith(compareByDescending<VideoStream> {
                resolutionHeight(it.resolution)
            }.thenByDescending { it.fps })

        val chosenVideo: VideoStream = when (preset) {
            Preset.VIDEO_720 -> allVideo.firstOrNull {
                resolutionHeight(it.resolution) <= 720 && it.format == MediaFormat.MPEG_4
            } ?: allVideo.firstOrNull { resolutionHeight(it.resolution) <= 720 }
                ?: allVideo.lastOrNull()
            else -> allVideo.firstOrNull { it.format == MediaFormat.MPEG_4 }
                ?: allVideo.firstOrNull()
        } ?: return false

        val audioStream: AudioStream? = if (chosenVideo.isVideoOnly) {
            val audioList = info.audioStreams.orEmpty()
                .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            audioList.firstOrNull { it.format == MediaFormat.M4A }
                ?: audioList.maxByOrNull { it.averageBitrate }
        } else {
            null
        }
        if (chosenVideo.isVideoOnly && audioStream == null) return false

        val format = chosenVideo.format ?: MediaFormat.MPEG_4
        val ext = format.suffix
        val mime = format.mimeType
        val parsed = DownloadMetadataStore.parseSeriesAndSeason(info.name, playlistName)
        val dirFile = if (parsed.seriesName.isNotEmpty()) {
            NewPipeSettings.getOrganizedVideoDownloadDir(
                context, parsed.seriesName, parsed.seasonName
            )
        } else {
            NewPipeSettings.getAppRootDownloadDir(context, "Video")
        }
        val storage = createMissionStorage(
            context = context,
            dirFile = dirFile,
            tag = DownloadManager.TAG_VIDEO,
            fileName = "$baseTitle.$ext",
            mime = mime
        ) ?: return false

        val urls = if (audioStream == null) {
            arrayOf(chosenVideo.content)
        } else {
            arrayOf(chosenVideo.content, audioStream.content)
        }
        val recovery = if (audioStream == null) {
            ArrayList(listOf(MissionRecoveryInfo(chosenVideo)))
        } else {
            ArrayList(listOf(MissionRecoveryInfo(chosenVideo), MissionRecoveryInfo(audioStream)))
        }
        val psName = if (audioStream == null) {
            null
        } else if (format == MediaFormat.MPEG_4) {
            Postprocessing.ALGORITHM_MP4_FROM_DASH_MUXER
        } else {
            Postprocessing.ALGORITHM_WEBM_MUXER
        }

        prefs.edit().putString(
            context.getString(R.string.last_used_download_type),
            context.getString(R.string.last_download_type_video_key)
        ).apply()
        DownloadMetadataStore.saveMetadata(context, storage.name, info, playlistName, 'v')
        DownloadManagerService.startMission(
            context, urls, storage, 'v', 3, info, psName, null, 0L, recovery
        )
        return true
    }

    private fun resolutionHeight(res: String?): Int {
        if (res.isNullOrBlank()) return 0
        return Regex("\\d+").find(res)?.value?.toIntOrNull() ?: 0
    }
}
