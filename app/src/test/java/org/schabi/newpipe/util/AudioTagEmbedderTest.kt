package org.schabi.newpipe.util

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AudioTagEmbedderTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun writeId3v23_embedsTitleArtistLyricsAndCoverWithoutCorruptingPayload() {
        val file = tmp.newFile("track.mp3")
        val audioPayload = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00, 0x11, 0x22)
        file.writeBytes(audioPayload)

        val jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x01, 0x02)
        AudioTagEmbedder.writeId3v23(
            file = file,
            title = "Sample Song",
            artist = "YT Artist",
            album = "YTPlayer",
            lyrics = "First line\nSecond line",
            coverJpeg = jpegBytes
        )

        val out = file.readBytes()
        assertTrue(out.size > audioPayload.size + 10)
        assertTrue(out[0] == 'I'.code.toByte() && out[1] == 'D'.code.toByte() && out[2] == '3'.code.toByte())
        val asAscii = String(out, StandardCharsets.ISO_8859_1)
        assertTrue(asAscii.contains("TIT2"))
        assertTrue(asAscii.contains("TPE1"))
        assertTrue(asAscii.contains("TALB"))
        assertTrue(asAscii.contains("USLT"))
        assertTrue(asAscii.contains("APIC"))
        val tail = out.copyOfRange(out.size - audioPayload.size, out.size)
        assertArrayEquals(audioPayload, tail)
    }

    @Test
    fun writeMp4Tags_insertsUdtaIntoMoovAndShiftsStcoOffsetsBeforeMdat() {
        val stcoPayload = ByteBuffer.allocate(12).order(ByteOrder.BIG_ENDIAN)
            .putInt(0) // version + flags
            .putInt(1) // entry_count
            .putInt(200) // original offset into mdat
            .array()
        val stcoBox = box("stco", stcoPayload)
        val stblBox = box("stbl", stcoBox)
        val minfBox = box("minf", stblBox)
        val mdiaBox = box("mdia", minfBox)
        val trakBox = box("trak", mdiaBox)
        val moovBox = box("moov", trakBox)
        val mdatBox = box("mdat", ByteArray(32) { 0x55 })
        val ftypBox = box("ftyp", ByteArray(8))

        val file = tmp.newFile("audio.m4a")
        file.writeBytes(ftypBox + moovBox + mdatBox)
        val oldSize = file.length().toInt()

        AudioTagEmbedder.writeMp4Tags(
            file = file,
            title = "Sample M4A",
            artist = "Creator",
            album = "YTPlayer",
            lyrics = "Hello lyrics",
            coverJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
        )

        val result = file.readBytes()
        val delta = result.size - oldSize
        assertTrue(delta > 0)
        val text = String(result, StandardCharsets.ISO_8859_1)
        assertTrue(text.contains("udta"))
        assertTrue(text.contains("ilst"))
        assertTrue(text.contains("covr"))

        // Locate shifted stco entry and confirm it increased by exact moov delta
        val stcoIdx = text.indexOf("stco")
        assertTrue(stcoIdx > 0)
        val newOffset = ByteBuffer.wrap(result, stcoIdx + 12, 4).order(ByteOrder.BIG_ENDIAN).int
        assertTrue(newOffset == 200 + delta)
    }

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val header = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
            .putInt(8 + payload.size)
            .put(type.toByteArray(StandardCharsets.US_ASCII))
            .array()
        out.write(header)
        out.write(payload)
        return out.toByteArray()
    }
}
