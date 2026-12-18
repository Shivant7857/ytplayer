package org.schabi.newpipe.util

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType

class DownloadOrganizationAndWatchTest {

    @Test
    fun parsesSeriesAndSeasonFromPlaylistAndEpisodeTitles() {
        val s4 = DownloadMetadataStore.parseSeriesAndSeason(
            "Classroom of the Elite S4 Episode 1 [Hindi]",
            null
        )
        assertEquals("Classroom of the Elite", s4.seriesName)
        assertEquals("Season 4", s4.seasonName)

        val s3 = DownloadMetadataStore.parseSeriesAndSeason(
            "Ep 12 Ending Explained",
            "COE S3 [Hindi Dub]"
        )
        assertEquals("COE", s3.seriesName)
        assertEquals("Season 3", s3.seasonName)

        val standalone = DownloadMetadataStore.parseSeriesAndSeason(
            "Nothing Phone 3 Review After 30 Days",
            null
        )
        assertEquals("", standalone.seriesName)
        assertEquals("", standalone.seasonName)
    }

    @Test
    fun detectsMusicTracksReliably() {
        val song = StreamInfo(0, "https://example.com/1", "https://example.com/1", StreamType.AUDIO_STREAM, "1", "Night Changes (Official Audio)", 0).apply {
            uploaderName = "One Direction - Topic"
            category = "Music"
        }
        assertTrue(DownloadMetadataStore.detectIsMusic(song, 'a'))

        val podcast = StreamInfo(0, "https://example.com/2", "https://example.com/2", StreamType.AUDIO_STREAM, "2", "Weekly Tech Podcast #42", 0).apply {
            uploaderName = "TechTalks"
            category = "Science & Technology"
        }
        assertFalse(DownloadMetadataStore.detectIsMusic(podcast, 'a'))
    }

    @Test
    fun streamingMp4TagWriterPreservesContainerAndEmbedsAtoms() {
        val temp = File.createTempFile("test_video_", ".mp4")
        try {
            val ftyp = box("ftyp", byteArrayOf(0, 0, 0, 0))
            val stco = box("stco", ByteBuffer.allocate(12).order(ByteOrder.BIG_ENDIAN).apply {
                putInt(0)
                putInt(1)
                putInt(64)
            }.array())
            val moov = box("moov", box("trak", box("mdia", box("minf", box("stbl", stco)))))
            val mdat = box("mdat", ByteArray(64) { 0x5A })
            temp.writeBytes(ftyp + moov + mdat)

            AudioTagEmbedder.writeMp4Tags(
                file = temp,
                title = "Episode 1 HD",
                artist = "Muse India",
                album = "YTPlayer",
                lyrics = "Sample lyrics line",
                coverJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
            )

            val patchedText = String(temp.readBytes(), StandardCharsets.ISO_8859_1)
            assertTrue(patchedText.contains("Episode 1 HD"))
            assertTrue(patchedText.contains("Muse India"))
            assertTrue(patchedText.contains("Sample lyrics line"))
            assertTrue(patchedText.contains("covr"))
        } finally {
            temp.delete()
        }
    }

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val hdr = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
            .putInt(8 + payload.size)
            .put(type.toByteArray(StandardCharsets.US_ASCII))
            .array()
        out.write(hdr)
        out.write(payload)
        return out.toByteArray()
    }
}
