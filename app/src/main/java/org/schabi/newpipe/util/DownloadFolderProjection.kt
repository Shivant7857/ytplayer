package org.schabi.newpipe.util

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.Locale
import us.shandian.giga.get.Mission
import us.shandian.giga.service.DownloadManager

/**
 * Projects raw pending + finished download missions into organized UI rows:
 * - Tabs: All, Video (with expandable Series -> Season folder cards), Audio, Music (zero-duplicate linked tracks)
 */
object DownloadFolderProjection {

    const val VIEW_TYPE_MISSION = DownloadManager.SPECIAL_NOTHING
    const val VIEW_TYPE_PENDING_HEADER = DownloadManager.SPECIAL_PENDING
    const val VIEW_TYPE_FINISHED_HEADER = DownloadManager.SPECIAL_FINISHED
    const val VIEW_TYPE_FOLDER = 3

    enum class FilterTab {
        ALL, VIDEO, AUDIO, MUSIC
    }

    sealed class Row {
        abstract val viewType: Int
        abstract val stableId: String

        data class Header(
            val title: String,
            val isPending: Boolean
        ) : Row() {
            override val viewType: Int =
                if (isPending) VIEW_TYPE_PENDING_HEADER else VIEW_TYPE_FINISHED_HEADER
            override val stableId: String = "hdr_${isPending}_$title"
        }

        data class Folder(
            val seriesName: String,
            val seasonName: String?,
            val subtitle: String,
            val badgeText: String,
            val thumbModel: String?,
            val itemCount: Int
        ) : Row() {
            override val viewType: Int = VIEW_TYPE_FOLDER
            override val stableId: String = "fld_${seriesName}_${seasonName ?: ""}"
        }

        data class MissionRow(
            val mission: Mission
        ) : Row() {
            override val viewType: Int = VIEW_TYPE_MISSION
            override val stableId: String =
                "m_${mission.timestamp}_${mission.storage?.name ?: mission.source ?: ""}"
        }
    }

    private data class ResolvedItem(
        val mission: Mission,
        val meta: DownloadMetadataStore.DownloadMeta?,
        val isAudio: Boolean,
        val isMusic: Boolean,
        val series: String,
        val season: String
    )

    @JvmStatic
    fun build(
        context: Context,
        pendingMissions: List<Mission>,
        finishedMissions: List<Mission>,
        filterTab: FilterTab,
        openSeries: String?,
        openSeason: String?
    ): List<Row> {
        val rows = ArrayList<Row>()

        // Resolve metadata once per build for fast, deterministic grouping
        val resolvedFinished = finishedMissions.map { resolve(context, it) }

        if (openSeries.isNullOrBlank() && pendingMissions.isNotEmpty()) {
            val filteredPending = pendingMissions.filter { m ->
                val isAud = isAudioMission(m)
                when (filterTab) {
                    FilterTab.ALL -> true
                    FilterTab.VIDEO -> !isAud
                    FilterTab.AUDIO -> isAud
                    FilterTab.MUSIC -> isAud && (
                        DownloadMetadataStore.getMetadata(
                            context, m.storage?.name, m.source
                        )?.let { it.isMusic || it.lyrics.isNotBlank() } == true
                        )
                }
            }
            if (filteredPending.isNotEmpty()) {
                rows.add(Row.Header("Downloading", true))
                filteredPending.forEach { rows.add(Row.MissionRow(it)) }
            }
        }

        val tabFiltered = when (filterTab) {
            FilterTab.ALL -> resolvedFinished
            FilterTab.VIDEO -> resolvedFinished.filter { !it.isAudio }
            FilterTab.AUDIO -> resolvedFinished.filter { it.isAudio }
            FilterTab.MUSIC -> resolvedFinished.filter { it.isAudio && it.isMusic }
        }

        if (tabFiltered.isEmpty()) return rows

        // Audio and Music tabs list individual tracks directly without series nesting
        if (filterTab == FilterTab.AUDIO || filterTab == FilterTab.MUSIC) {
            val header = if (filterTab == FilterTab.MUSIC) "Music (linked)" else "Audio downloads"
            rows.add(Row.Header(header, false))
            tabFiltered.forEach { rows.add(Row.MissionRow(it.mission)) }
            return rows
        }

        // Inside a drilled-in Series / Season folder
        if (!openSeries.isNullOrBlank()) {
            val seriesKey = openSeries.lowercase(Locale.ROOT)
            val inSeries = tabFiltered.filter {
                it.series.equals(seriesKey, ignoreCase = true)
            }
            if (!openSeason.isNullOrBlank()) {
                rows.add(Row.Header("$openSeries • $openSeason", false))
                inSeries.filter { it.season.equals(openSeason, ignoreCase = true) }
                    .forEach { rows.add(Row.MissionRow(it.mission)) }
                return rows
            }

            val bySeason = inSeries.filter { it.season.isNotBlank() }
                .groupBy { it.season.lowercase(Locale.ROOT) }
            val loose = inSeries.filter { it.season.isBlank() }

            if (bySeason.isNotEmpty()) {
                rows.add(Row.Header(openSeries, false))
                bySeason.values.sortedBy { it.first().season }.forEach { list ->
                    val seasonLabel = list.first().season
                    val firstThumb = pickThumbModel(list)
                    val count = list.size
                    rows.add(
                        Row.Folder(
                            seriesName = openSeries,
                            seasonName = seasonLabel,
                            subtitle = "$openSeries • $count ${if (count == 1) "item" else "items"}",
                            badgeText = "$count",
                            thumbModel = firstThumb,
                            itemCount = count
                        )
                    )
                }
                loose.forEach { rows.add(Row.MissionRow(it.mission)) }
            } else {
                rows.add(Row.Header(openSeries, false))
                inSeries.forEach { rows.add(Row.MissionRow(it.mission)) }
            }
            return rows
        }

        // Top-level ALL or VIDEO view: build expandable Series Folder cards + standalone items
        val groupedBySeries = LinkedHashMap<String, MutableList<ResolvedItem>>()
        val standalone = ArrayList<ResolvedItem>()

        for (item in tabFiltered) {
            val hasCustom = !item.meta?.customFolder.isNullOrBlank()
            if ((hasCustom || !item.isAudio) && item.series.isNotBlank()) {
                val key = item.series.lowercase(Locale.ROOT)
                groupedBySeries.getOrPut(key) { ArrayList() }.add(item)
            } else {
                standalone.add(item)
            }
        }

        val folderCards = ArrayList<Row.Folder>()
        for ((_, list) in groupedBySeries) {
            val hasExplicitGroup = list.any {
                !it.meta?.playlistName.isNullOrBlank() ||
                    !it.meta?.customFolder.isNullOrBlank() ||
                    it.season.isNotBlank()
            }
            if (list.size >= 2 || hasExplicitGroup) {
                val displaySeries = list.first().series
                val seasons = list.map { it.season }
                    .filter { it.isNotBlank() }
                    .distinctBy { it.lowercase(Locale.ROOT) }
                    .sorted()
                val subtitle = if (seasons.isNotEmpty()) {
                    seasons.joinToString(" • ") + " • ${list.size} episodes"
                } else {
                    "Folder • ${list.size} ${if (list.size == 1) "item" else "items"}"
                }
                folderCards.add(
                    Row.Folder(
                        seriesName = displaySeries,
                        seasonName = null,
                        subtitle = subtitle,
                        badgeText = if (seasons.size >= 2) "${seasons.size} seasons" else "${list.size}",
                        thumbModel = pickThumbModel(list),
                        itemCount = list.size
                    )
                )
            } else {
                standalone.addAll(list)
            }
        }

        if (folderCards.isNotEmpty() || standalone.isNotEmpty()) {
            val hdr = if (filterTab == FilterTab.VIDEO) "Video downloads" else "Your downloads"
            rows.add(Row.Header(hdr, false))
            rows.addAll(folderCards)
            standalone.forEach { rows.add(Row.MissionRow(it.mission)) }
        }
        return rows
    }

    private fun resolve(context: Context, mission: Mission): ResolvedItem {
        val fileName = mission.storage?.name ?: ""
        val meta = DownloadMetadataStore.getMetadata(context, fileName, mission.source)
        val isAud = isAudioMission(mission)
        val isMus = isAud && (meta?.isMusic == true || !meta?.lyrics.isNullOrBlank())

        var series = meta?.customFolder?.takeIf { it.isNotBlank() }
            ?: meta?.seriesName?.takeIf { it.isNotBlank() }
            ?: ""
        var season = if (!meta?.customFolder.isNullOrBlank()) "" else (meta?.seasonName ?: "")

        if (!isAud && series.isBlank()) {
            val titleForParse = meta?.title?.takeIf { it.isNotBlank() } ?: fileName
            val parsed = DownloadMetadataStore.parseSeriesAndSeason(titleForParse, meta?.playlistName)
            series = parsed.seriesName
            if (season.isBlank()) season = parsed.seasonName
        }

        return ResolvedItem(mission, meta, isAud, isMus, series, season)
    }

    private fun isAudioMission(mission: Mission): Boolean {
        if (mission.kind == 'a') return true
        val lower = (mission.storage?.name ?: "").lowercase(Locale.ROOT)
        return lower.endsWith(".mp3") || lower.endsWith(".m4a") ||
            lower.endsWith(".opus") || lower.endsWith(".ogg") ||
            lower.endsWith(".aac") || lower.endsWith(".flac") ||
            lower.endsWith(".wav")
    }

    private fun pickThumbModel(list: List<ResolvedItem>): String? {
        for (item in list) {
            val local = item.meta?.localThumbPath
            if (!local.isNullOrBlank() && File(local).exists()) {
                return Uri.fromFile(File(local)).toString()
            }
            val url = item.meta?.thumbnailUrl
            if (!url.isNullOrBlank()) return url
        }
        return null
    }
}
