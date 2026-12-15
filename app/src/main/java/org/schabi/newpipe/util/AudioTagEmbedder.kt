package org.schabi.newpipe.util

import android.content.Context
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import us.shandian.giga.get.DownloadMission

/**
 * Embeds downloaded metadata (title, artist, album, JPEG cover art, and lyrics)
 * directly into local audio files (.mp3 ID3v2.3 and .m4a/.mp4 ISO-BMFF ilst atoms)
 * so both in-app music playback and external gallery/music apps receive rich tags.
 */
object AudioTagEmbedder {

    private const val TAG = "AudioTagEmbedder"

    @JvmStatic
    fun embedIfAudioAsync(context: Context, mission: DownloadMission?) {
        if (mission == null || mission.storage == null || mission.storage.isInvalid) return
        val fileName = mission.storage.name ?: return
        val lower = fileName.lowercase()
        val isAudioKind = mission.kind == 'a' ||
            lower.endsWith(".mp3") || lower.endsWith(".m4a") ||
            lower.endsWith(".aac") || lower.endsWith(".mp4")
        if (!isAudioKind || !mission.storage.isDirect) return

        val appCtx = context.applicationContext
        Thread {
            try {
                // Give async thumbnail/lyrics fetch a brief window to finish if still running
                DownloadMetadataStore.awaitPendingExtras(fileName, mission.source, 3500L)
                val meta = DownloadMetadataStore.getMetadata(appCtx, fileName, mission.source)
                    ?: return@Thread
                val file = File(URI.create(mission.storage.uri.toString()))
                if (!file.exists() || !file.canWrite()) return@Thread

                val coverBytes = meta.localThumbPath
                    .takeIf { it.isNotBlank() }
                    ?.let { File(it) }
                    ?.takeIf { it.exists() && it.length() in 1..4_000_000 }
                    ?.readBytes()

                when {
                    lower.endsWith(".mp3") -> writeId3v23(
                        file = file,
                        title = meta.title,
                        artist = meta.uploaderName,
                        album = "YTPlayer",
                        lyrics = meta.lyrics,
                        coverJpeg = coverBytes
                    )
                    lower.endsWith(".m4a") || (mission.kind == 'a' && lower.endsWith(".mp4")) -> {
                        writeMp4Tags(
                            file = file,
                            title = meta.title,
                            artist = meta.uploaderName,
                            album = "YTPlayer",
                            lyrics = meta.lyrics,
                            coverJpeg = coverBytes
                        )
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Audio metadata embedding skipped for $fileName: ${e.message}")
            }
        }.start()
    }

    internal fun writeId3v23(
        file: File,
        title: String,
        artist: String,
        album: String,
        lyrics: String,
        coverJpeg: ByteArray?
    ) {
        val raw = file.readBytes()
        val audioOffset = findId3v2SkipOffset(raw)

        val frames = ByteArrayOutputStream()
        if (title.isNotBlank()) frames.write(buildTextFrame("TIT2", title))
        if (artist.isNotBlank()) frames.write(buildTextFrame("TPE1", artist))
        if (album.isNotBlank()) frames.write(buildTextFrame("TALB", album))
        if (lyrics.isNotBlank()) frames.write(buildUsltFrame(lyrics))
        if (coverJpeg != null && coverJpeg.isNotEmpty()) {
            frames.write(buildApicFrame(coverJpeg))
        }

        val frameBytes = frames.toByteArray()
        if (frameBytes.isEmpty()) return

        val header = ByteArray(10)
        header[0] = 'I'.code.toByte()
        header[1] = 'D'.code.toByte()
        header[2] = '3'.code.toByte()
        header[3] = 3 // ID3v2.3
        header[4] = 0
        header[5] = 0
        val sz = frameBytes.size
        header[6] = ((sz ushr 21) and 0x7F).toByte()
        header[7] = ((sz ushr 14) and 0x7F).toByte()
        header[8] = ((sz ushr 7) and 0x7F).toByte()
        header[9] = (sz and 0x7F).toByte()

        val temp = File(file.parentFile, file.name + ".tagtmp")
        FileOutputStream(temp).use { out ->
            out.write(header)
            out.write(frameBytes)
            out.write(raw, audioOffset, raw.size - audioOffset)
        }
        if (!temp.renameTo(file)) {
            temp.copyTo(file, overwrite = true)
            temp.delete()
        }
    }

    private fun findId3v2SkipOffset(bytes: ByteArray): Int {
        if (bytes.size >= 10 &&
            bytes[0] == 'I'.code.toByte() &&
            bytes[1] == 'D'.code.toByte() &&
            bytes[2] == '3'.code.toByte()
        ) {
            val size = ((bytes[6].toInt() and 0x7F) shl 21) or
                ((bytes[7].toInt() and 0x7F) shl 14) or
                ((bytes[8].toInt() and 0x7F) shl 7) or
                (bytes[9].toInt() and 0x7F)
            val end = 10 + size
            if (end <= bytes.size) return end
        }
        return 0
    }

    private fun buildTextFrame(id: String, value: String): ByteArray {
        val textBytes = value.toByteArray(StandardCharsets.UTF_16)
        val payload = ByteArray(1 + textBytes.size)
        payload[0] = 0x01 // UTF-16 with BOM
        System.arraycopy(textBytes, 0, payload, 1, textBytes.size)
        return wrapId3Frame(id, payload)
    }

    private fun buildUsltFrame(lyrics: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x01) // UTF-16
        out.write(byteArrayOf('e'.code.toByte(), 'n'.code.toByte(), 'g'.code.toByte()))
        // Empty content descriptor terminated by UTF-16 null (0x00 0x00)
        out.write(0xFF)
        out.write(0xFE)
        out.write(0x00)
        out.write(0x00)
        out.write(lyrics.toByteArray(StandardCharsets.UTF_16))
        return wrapId3Frame("USLT", out.toByteArray())
    }

    private fun buildApicFrame(jpeg: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x00) // ISO-8859-1
        out.write("image/jpeg".toByteArray(StandardCharsets.US_ASCII))
        out.write(0x00)
        out.write(0x03) // Front cover
        out.write(0x00) // Empty description
        out.write(jpeg)
        return wrapId3Frame("APIC", out.toByteArray())
    }

    private fun wrapId3Frame(id: String, payload: ByteArray): ByteArray {
        val buf = ByteBuffer.allocate(10 + payload.size).order(ByteOrder.BIG_ENDIAN)
        buf.put(id.toByteArray(StandardCharsets.US_ASCII))
        buf.putInt(payload.size)
        buf.putShort(0)
        buf.put(payload)
        return buf.array()
    }

    /**
     * Inserts/replaces a clean iTunes-style `udta` box at the end of `moov` in M4A/MP4 files.
     * Because `udta` is placed inside `moov` and we shift any `stco`/`co64` offsets if `moov`
     * comes before `mdat`, audio remains 100% playable everywhere.
     */
    internal fun writeMp4Tags(
        file: File,
        title: String,
        artist: String,
        album: String,
        lyrics: String,
        coverJpeg: ByteArray?
    ) {
        val data = file.readBytes()
        val moov = findBox(data, 0, data.size, "moov") ?: return
        val mdat = findBox(data, 0, data.size, "mdat")

        val ilstChildren = ByteArrayOutputStream()
        if (title.isNotBlank()) ilstChildren.write(buildItunesTextAtom("\u00A9nam", title))
        if (artist.isNotBlank()) ilstChildren.write(buildItunesTextAtom("\u00A9ART", artist))
        if (album.isNotBlank()) ilstChildren.write(buildItunesTextAtom("\u00A9alb", album))
        if (lyrics.isNotBlank()) ilstChildren.write(buildItunesTextAtom("\u00A9lyr", lyrics))
        if (coverJpeg != null && coverJpeg.isNotEmpty()) {
            ilstChildren.write(buildItunesCoverAtom(coverJpeg))
        }
        val ilstBytes = wrapBox("ilst", ilstChildren.toByteArray())
        val hdlrPayload = ByteBuffer.allocate(25).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(0) // version+flags
            putInt(0) // pre_defined
            put("mdir".toByteArray(StandardCharsets.US_ASCII))
            put("appl".toByteArray(StandardCharsets.US_ASCII))
            putInt(0)
            putInt(0)
            put(0) // empty null-terminated handler name
        }.array()
        val hdlrBox = wrapBox("hdlr", hdlrPayload)
        val metaPayload = ByteArrayOutputStream().apply {
            write(ByteArray(4)) // version+flags
            write(hdlrBox)
            write(ilstBytes)
        }.toByteArray()
        val metaBox = wrapBox("meta", metaPayload)
        val newUdta = wrapBox("udta", metaBox)

        val moovContentStart = moov.offset + 8
        val moovEnd = moov.offset + moov.size
        val oldUdta = findBox(data, moovContentStart, moovEnd, "udta")

        val moovInner = ByteArrayOutputStream()
        if (oldUdta != null) {
            moovInner.write(data, moovContentStart, oldUdta.offset - moovContentStart)
            val afterUdta = oldUdta.offset + oldUdta.size
            if (afterUdta < moovEnd) {
                moovInner.write(data, afterUdta, moovEnd - afterUdta)
            }
        } else {
            moovInner.write(data, moovContentStart, moovEnd - moovContentStart)
        }
        moovInner.write(newUdta)

        val newMoovInner = moovInner.toByteArray()
        val newMoov = wrapBox("moov", newMoovInner)
        val delta = newMoov.size - moov.size

        // If moov precedes mdat, shift chunk offsets (stco / co64) inside newMoov by delta
        if (mdat != null && moov.offset < mdat.offset && delta != 0) {
            shiftChunkOffsets(newMoov, 8, newMoov.size, delta)
        }

        val temp = File(file.parentFile, file.name + ".tagtmp")
        FileOutputStream(temp).use { out ->
            out.write(data, 0, moov.offset)
            out.write(newMoov)
            out.write(data, moovEnd, data.size - moovEnd)
        }
        if (!temp.renameTo(file)) {
            temp.copyTo(file, overwrite = true)
            temp.delete()
        }
    }

    private data class BoxRange(val offset: Int, val size: Int)

    private fun findBox(data: ByteArray, start: Int, end: Int, type: String): BoxRange? {
        var pos = start
        val buf = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
        while (pos + 8 <= end) {
            val size = buf.getInt(pos)
            val name = String(data, pos + 4, 4, StandardCharsets.ISO_8859_1)
            val boxSize = if (size == 0) end - pos else size
            if (boxSize < 8 || pos + boxSize > end) break
            if (name == type) return BoxRange(pos, boxSize)
            pos += boxSize
        }
        return null
    }

    private fun shiftChunkOffsets(data: ByteArray, start: Int, end: Int, delta: Int) {
        var pos = start
        val buf = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
        while (pos + 8 <= end) {
            val size = buf.getInt(pos)
            val name = String(data, pos + 4, 4, StandardCharsets.ISO_8859_1)
            if (size < 8 || pos + size > end) break
            when (name) {
                "trak", "mdia", "minf", "stbl" ->
                    shiftChunkOffsets(data, pos + 8, pos + size, delta)
                "stco" -> if (pos + 16 <= pos + size) {
                    val count = buf.getInt(pos + 12)
                    for (i in 0 until count) {
                        val offPos = pos + 16 + i * 4
                        if (offPos + 4 <= pos + size) {
                            buf.putInt(offPos, buf.getInt(offPos) + delta)
                        }
                    }
                }
                "co64" -> if (pos + 16 <= pos + size) {
                    val count = buf.getInt(pos + 12)
                    for (i in 0 until count) {
                        val offPos = pos + 16 + i * 8
                        if (offPos + 8 <= pos + size) {
                            buf.putLong(offPos, buf.getLong(offPos) + delta)
                        }
                    }
                }
            }
            pos += size
        }
    }

    private fun buildItunesTextAtom(atomType: String, value: String): ByteArray {
        val text = value.toByteArray(StandardCharsets.UTF_8)
        val dataPayload = ByteArrayOutputStream().apply {
            write(byteArrayOf(0, 0, 0, 1)) // type = UTF-8 (1)
            write(byteArrayOf(0, 0, 0, 0)) // locale
            write(text)
        }.toByteArray()
        return wrapBoxIso(atomType, wrapBox("data", dataPayload))
    }

    private fun buildItunesCoverAtom(jpeg: ByteArray): ByteArray {
        val dataPayload = ByteArrayOutputStream().apply {
            write(byteArrayOf(0, 0, 0, 13)) // type = JPEG (13)
            write(byteArrayOf(0, 0, 0, 0))
            write(jpeg)
        }.toByteArray()
        return wrapBox("covr", wrapBox("data", dataPayload))
    }

    private fun wrapBox(type: String, payload: ByteArray): ByteArray =
        wrapBoxBytes(type.toByteArray(StandardCharsets.US_ASCII), payload)

    private fun wrapBoxIso(type: String, payload: ByteArray): ByteArray =
        wrapBoxBytes(type.toByteArray(StandardCharsets.ISO_8859_1), payload)

    private fun wrapBoxBytes(typeBytes: ByteArray, payload: ByteArray): ByteArray {
        val total = 8 + payload.size
        val buf = ByteBuffer.allocate(total).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(total)
        buf.put(typeBytes, 0, 4)
        buf.put(payload)
        return buf.array()
    }
}
