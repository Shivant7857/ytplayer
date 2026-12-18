package org.schabi.newpipe.util

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.comments.CommentsInfo
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import org.schabi.newpipe.fragments.detail.MusicPlayerSheetFragment
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.SinglePlayQueue
import us.shandian.giga.get.Mission

/**
 * Plays downloaded videos and audio files directly inside NewPipe's own ExoPlayer
 * (MainPlayerUi for video with saved offline metadata & comments, and BackgroundPlayer +
 * MusicPlayerSheetFragment for audio with saved artwork & lyrics).
 */
object OfflineMediaPlaybackHelper {

    const val OFFLINE_URL_PREFIX = "offline://ytplayer/"
    private val offlineStreams = ConcurrentHashMap<String, StreamInfo>()
    private val offlineComments = ConcurrentHashMap<String, CommentsInfo>()

    @JvmStatic
    fun getCachedOfflineStreamInfo(url: String?): StreamInfo? =
        if (url != null) offlineStreams[url] else null

    @JvmStatic
    fun getCachedOfflineComments(url: String?): CommentsInfo? =
        if (url != null) offlineComments[url] else null

    @JvmStatic
    fun playMissionInApp(context: Context, mission: Mission?) {
        val built = buildOfflineStream(context, mission) ?: run {
            Toast.makeText(context, R.string.missing_file, Toast.LENGTH_SHORT).show()
            return
        }
        val (info, isAudio) = built
        launchOfflineQueue(context, SinglePlayQueue(info), isAudio)
    }

    @JvmStatic
    @JvmOverloads
    fun playMissionsSequential(
        context: Context,
        missions: List<Mission>,
        forceAudioBackground: Boolean = false
    ) {
        val pairs = missions.mapNotNull { buildOfflineStream(context, it) }
        if (pairs.isEmpty()) {
            Toast.makeText(context, R.string.missing_file, Toast.LENGTH_SHORT).show()
            return
        }
        val infos = pairs.map { it.first }
        val playAsAudio = forceAudioBackground || pairs.all { it.second }
        val queue = SinglePlayQueue.fromStreamInfos(infos)
        launchOfflineQueue(context, queue, playAsAudio)
    }

    private fun launchOfflineQueue(context: Context, queue: PlayQueue, isAudio: Boolean) {
        val activity = findAppCompatActivity(context)
        if (isAudio) {
            NavigationHelper.playOnBackgroundPlayer(context, queue, true)
            if (activity is MainActivity) {
                val playerFrag = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_player_holder)
                if (playerFrag is org.schabi.newpipe.fragments.detail.VideoDetailFragment
                    && playerFrag.isInAppMiniPlayerMode
                ) {
                    playerFrag.dismissInAppMiniPlayer()
                }
                activity.setArmedBackgroundPill(true)
            }
            if (activity != null) {
                MusicPlayerSheetFragment().show(activity.supportFragmentManager, "MusicPlayerSheet")
            }
        } else {
            if (activity != null) {
                NavigationHelper.playOnMainPlayer(activity, queue)
            } else {
                NavigationHelper.playOnMainPlayer(context, queue, false)
            }
        }
    }

    private fun buildOfflineStream(context: Context, mission: Mission?): Pair<StreamInfo, Boolean>? {
        if (mission == null || mission.storage == null || mission.storage.isInvalid ||
            !mission.storage.existsAsFile()
        ) {
            return null
        }

        val fileName = mission.storage.name ?: "offline_media"
        val mime = resolveMime(mission, fileName)
        val lower = fileName.lowercase()
        val isAudio = mission.kind == 'a' ||
            mime.startsWith("audio/") ||
            lower.endsWith(".mp3") || lower.endsWith(".m4a") ||
            lower.endsWith(".opus") || lower.endsWith(".ogg") ||
            lower.endsWith(".aac") || lower.endsWith(".flac") ||
            lower.endsWith(".wav")

        val offlineUrl = OFFLINE_URL_PREFIX + Uri.encode(fileName)
        val localUriStr = mission.storage.uri.toString()

        val meta = DownloadMetadataStore.getMetadata(context, fileName, mission.source)
        val savedStream = DownloadMetadataStore.loadOfflineStreamInfo(context, fileName, mission.source)
        val savedComments = DownloadMetadataStore.loadOfflineCommentsInfo(context, fileName, mission.source)

        val displayTitle = meta?.title?.takeIf { it.isNotBlank() }
            ?: fileName.substringBeforeLast('.')
        val serviceId = meta?.serviceId ?: savedStream?.serviceId ?: 0

        val streamType = if (isAudio) StreamType.AUDIO_STREAM else StreamType.VIDEO_STREAM
        val info = StreamInfo(
            serviceId,
            offlineUrl,
            offlineUrl,
            streamType,
            savedStream?.id ?: fileName,
            displayTitle,
            savedStream?.ageLimit ?: 0
        )

        info.uploaderName = meta?.uploaderName?.takeIf { it.isNotBlank() }
            ?: savedStream?.uploaderName
            ?: context.getString(R.string.app_name)
        info.uploaderUrl = meta?.uploaderUrl?.takeIf { it.isNotBlank() }
            ?: savedStream?.uploaderUrl ?: ""
        info.uploaderAvatars = savedStream?.uploaderAvatars ?: emptyList()
        info.isUploaderVerified = savedStream?.isUploaderVerified ?: false
        info.subChannelName = savedStream?.subChannelName ?: ""
        info.subChannelUrl = savedStream?.subChannelUrl ?: ""
        info.subChannelAvatars = savedStream?.subChannelAvatars ?: emptyList()
        info.duration = (meta?.duration?.takeIf { it > 0 } ?: savedStream?.duration ?: 0L)
        info.viewCount = meta?.viewCount ?: savedStream?.viewCount ?: -1L
        info.likeCount = meta?.likeCount ?: savedStream?.likeCount ?: -1L
        info.dislikeCount = savedStream?.dislikeCount ?: -1L
        info.uploadDate = savedStream?.uploadDate
        info.textualUploadDate = meta?.textualUploadDate?.takeIf { it.isNotBlank() }
            ?: savedStream?.textualUploadDate ?: ""
        info.tags = savedStream?.tags ?: emptyList()
        info.relatedItems = emptyList()
        info.subtitles = emptyList()
        info.dashMpdUrl = ""
        info.hlsUrl = ""

        val descContent = meta?.description ?: savedStream?.description?.content ?: ""
        info.description = savedStream?.description
            ?: Description(descContent, Description.Type.PLAIN_TEXT)

        val thumbList = buildThumbnailList(meta, savedStream)
        info.thumbnails = thumbList

        if (isAudio) {
            val audioFmt = guessAudioFormat(lower)
            val audioStream = AudioStream.Builder()
                .setId("offline_audio")
                .setContent(localUriStr, true)
                .setMediaFormat(audioFmt)
                .setAverageBitrate(192)
                .build()
            info.audioStreams = listOf(audioStream)
            info.videoStreams = emptyList()
            info.videoOnlyStreams = emptyList()
        } else {
            val videoFmt = guessVideoFormat(lower)
            val videoStream = VideoStream.Builder()
                .setId("offline_video")
                .setContent(localUriStr, true)
                .setIsVideoOnly(false)
                .setResolution("Offline")
                .setMediaFormat(videoFmt)
                .build()
            info.videoStreams = listOf(videoStream)
            info.videoOnlyStreams = emptyList()
            info.audioStreams = emptyList()
        }

        offlineStreams[offlineUrl] = info
        InfoCache.getInstance().putInfo(serviceId, offlineUrl, info, InfoCache.Type.STREAM)
        if (savedComments != null) {
            offlineComments[offlineUrl] = savedComments
            InfoCache.getInstance().putInfo(serviceId, offlineUrl, savedComments, InfoCache.Type.COMMENTS)
        }
        DownloadMetadataStore.aliasUrlMetadata(context, fileName, mission.source, offlineUrl)
        return info to isAudio
    }

    private tailrec fun findAppCompatActivity(context: Context?): AppCompatActivity? = when (context) {
        is AppCompatActivity -> context
        is ContextWrapper -> findAppCompatActivity(context.baseContext)
        else -> null
    }

    private fun buildThumbnailList(
        meta: DownloadMetadataStore.DownloadMeta?,
        savedStream: StreamInfo?
    ): List<Image> {
        val list = mutableListOf<Image>()
        val localThumb = meta?.localThumbPath?.takeIf { it.isNotBlank() }?.let { File(it) }
        if (localThumb != null && localThumb.exists()) {
            list.add(
                Image(
                    Uri.fromFile(localThumb).toString(),
                    Image.HEIGHT_UNKNOWN,
                    Image.WIDTH_UNKNOWN,
                    Image.ResolutionLevel.HIGH
                )
            )
        }
        savedStream?.thumbnails?.let { list.addAll(it) }
        val remoteThumb = meta?.thumbnailUrl
        if (list.isEmpty() && !remoteThumb.isNullOrBlank()) {
            list.add(
                Image(
                    remoteThumb,
                    Image.HEIGHT_UNKNOWN,
                    Image.WIDTH_UNKNOWN,
                    Image.ResolutionLevel.MEDIUM
                )
            )
        }
        return list
    }

    private fun guessAudioFormat(lowerName: String): MediaFormat = when {
        lowerName.endsWith(".mp3") -> MediaFormat.MP3
        lowerName.endsWith(".opus") || lowerName.endsWith(".ogg") -> MediaFormat.OPUS
        lowerName.endsWith(".webm") -> MediaFormat.WEBMA
        else -> MediaFormat.M4A
    }

    private fun guessVideoFormat(lowerName: String): MediaFormat = when {
        lowerName.endsWith(".webm") -> MediaFormat.WEBM
        else -> MediaFormat.MPEG_4
    }

    private fun resolveMime(mission: Mission, fileName: String): String {
        val type = mission.storage.type
        if (!type.isNullOrBlank() && type != "*/*") return type
        val dot = fileName.lastIndexOf('.')
        if (dot >= 0 && dot < fileName.length - 1) {
            val ext = fileName.substring(dot + 1).lowercase()
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
        }
        return "*/*"
    }
}
