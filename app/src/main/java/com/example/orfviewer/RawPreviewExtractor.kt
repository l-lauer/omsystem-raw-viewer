package com.example.orfviewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import android.media.ExifInterface
import android.media.MediaScannerConnection
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.request.Options
import coil.size.pxOrElse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.roundToInt

data class RawPreviewData(
    val jpegBytes: ByteArray,
    val orientation: Int
)

data class ImageExifInfo(
    val camera: String? = null,
    val lens: String? = null,
    val focalLength: String? = null,
    val aperture: String? = null,
    val shutterSpeed: String? = null,
    val iso: String? = null,
    val dateTime: String? = null,
    val resolution: String? = null
)

object RawPreviewExtractor {

    val RAW_EXTENSIONS: Set<String> = setOf(
        "orf", "nef", "nrw", "rw2", "rwl",
        "arw", "cr2", "cr3", "raf", "pef", "srw", "dng"
    )

    private const val MAX_JPEG_SIZE = 25 * 1024 * 1024
    private const val UUID_CANON_META = "85c0b687820f11e08111f4ce462b6a48"
    private const val UUID_CANON_PRVW = "eaf42b5e1c984b88b9fbb7dc406e4d16"

    private data class IfdEntry(
        val tag: Int,
        val type: Int,
        val count: Long,
        val valueOrOffset: Long,
        val shortValue: Int
    )

    private data class JpegCandidate(val offset: Long, val length: Int)

    private data class BoxHeader(
        val type: String,
        val payloadStart: Long,
        val boxEnd: Long
    )

    fun isRawFile(file: File): Boolean =
        file.isFile && file.extension.lowercase(Locale.ROOT) in RAW_EXTENSIONS

    fun extractPreview(file: File): RawPreviewData? {
        if (!file.exists() || !file.canRead() || file.length() < 64) return null

        return try {
            RandomAccessFile(file, "r").use { raf ->
                val head = ByteArray(16)
                raf.seek(0)
                raf.readFully(head)
                val headAscii = String(head, Charsets.US_ASCII)

                val result = when {
                    // Fujifilm RAF
                    headAscii.startsWith("FUJIFILMCCD-RAW") -> extractRaf(raf)
                    // Canon CR3 (ISOBMFF / ftyp)
                    headAscii.substring(4, 8) == "ftyp" -> extractCr3(raf)
                    // TIFF-basierte RAWs (ORF, NEF, NRW, RW2, RWL, ARW, CR2, PEF, SRW, DNG)
                    else -> extractTiffBased(raf)
                }

                result?.let { refineOrientationFromJpeg(it) }
            }
        } catch (_: Exception) {
            null
        }
    }

    // -------------------------------------------------------------------------
    // Fujifilm .RAF
    // -------------------------------------------------------------------------
    private fun extractRaf(raf: RandomAccessFile): RawPreviewData? {
        if (raf.length() < 96) return null
        raf.seek(84)
        val jpegOffset = readU32Be(raf)
        val jpegLen = readU32Be(raf).toInt()
        val candidates = mutableListOf<JpegCandidate>()
        tryAddCandidate(raf, jpegOffset, jpegLen, listOf(0L), candidates)
        return readBestCandidate(raf, candidates, 1) ?: scanFallback(raf, 1)
    }

    // -------------------------------------------------------------------------
    // Canon .CR3 (ISOBMFF Box-Container)
    // -------------------------------------------------------------------------
    private fun extractCr3(raf: RandomAccessFile): RawPreviewData? {
        val fileLen = raf.length()
        val candidates = mutableListOf<JpegCandidate>()
        var orientation = 1

        var pos = 0L
        while (pos + 8 <= fileLen) {
            val box = readBoxHeader(raf, pos, fileLen) ?: break
            when (box.type) {
                "moov" -> {
                    val foundOrient = parseCr3Moov(raf, box.payloadStart, box.boxEnd, candidates)
                    if (foundOrient != 1) orientation = foundOrient
                }
                "uuid" -> {
                    if (box.payloadStart + 16 < box.boxEnd) {
                        raf.seek(box.payloadStart)
                        val uuid = readHex(raf, 16)
                        if (uuid == UUID_CANON_PRVW) {
                            addEmbeddedJpegFromBox(raf, box.payloadStart + 16, box.boxEnd, 128, candidates)
                        }
                    }
                }
            }
            pos = box.boxEnd
        }

        return readBestCandidate(raf, candidates, orientation) ?: scanFallback(raf, orientation)
    }

    private fun parseCr3Moov(
        raf: RandomAccessFile,
        start: Long,
        end: Long,
        candidates: MutableList<JpegCandidate>
    ): Int {
        var orientation = 1
        var pos = start
        while (pos + 8 <= end) {
            val box = readBoxHeader(raf, pos, end) ?: break
            when (box.type) {
                "uuid" -> {
                    if (box.payloadStart + 16 < box.boxEnd) {
                        raf.seek(box.payloadStart)
                        val uuid = readHex(raf, 16)
                        if (uuid == UUID_CANON_META) {
                            val o = parseCr3CanonMeta(raf, box.payloadStart + 16, box.boxEnd, candidates)
                            if (o != 1) orientation = o
                        }
                    }
                }
                "trak" -> parseCr3Trak(raf, box.payloadStart, box.boxEnd, candidates)
            }
            pos = box.boxEnd
        }
        return orientation
    }

    private fun parseCr3CanonMeta(
        raf: RandomAccessFile,
        start: Long,
        end: Long,
        candidates: MutableList<JpegCandidate>
    ): Int {
        var orientation = 1
        var pos = start
        while (pos + 8 <= end) {
            val box = readBoxHeader(raf, pos, end) ?: break
            when (box.type) {
                "CMT1" -> {
                    val o = readTiffOrientationAt(raf, box.payloadStart, box.boxEnd)
                    if (o != 1) orientation = o
                }
                "THMB" -> {
                    addEmbeddedJpegFromBox(raf, box.payloadStart, box.boxEnd, 64, candidates)
                }
            }
            pos = box.boxEnd
        }
        return orientation
    }

    private fun parseCr3Trak(
        raf: RandomAccessFile,
        start: Long,
        end: Long,
        candidates: MutableList<JpegCandidate>
    ) {
        val mdia = findChildBox(raf, start, end, "mdia") ?: return
        val minf = findChildBox(raf, mdia.payloadStart, mdia.boxEnd, "minf") ?: return
        val stbl = findChildBox(raf, minf.payloadStart, minf.boxEnd, "stbl") ?: return

        var isJpegTrack = false
        var sampleSize = -1
        var chunkOffset = -1L

        var pos = stbl.payloadStart
        while (pos + 8 <= stbl.boxEnd) {
            val box = readBoxHeader(raf, pos, stbl.boxEnd) ?: break
            when (box.type) {
                "stsd" -> {
                    val len = minOf(512L, box.boxEnd - box.payloadStart).toInt()
                    if (len > 4) {
                        val buf = ByteArray(len)
                        raf.seek(box.payloadStart)
                        raf.readFully(buf)
                        if (String(buf, Charsets.US_ASCII).contains("JPEG")) {
                            isJpegTrack = true
                        }
                    }
                }
                "stsz" -> {
                    if (box.payloadStart + 12 <= box.boxEnd) {
                        raf.seek(box.payloadStart + 4)
                        val fixedSize = readU32Be(raf).toInt()
                        val count = readU32Be(raf)
                        sampleSize = if (fixedSize > 0) {
                            fixedSize
                        } else if (count >= 1 && box.payloadStart + 16 <= box.boxEnd) {
                            readU32Be(raf).toInt()
                        } else {
                            -1
                        }
                    }
                }
                "co64" -> {
                    if (box.payloadStart + 16 <= box.boxEnd) {
                        raf.seek(box.payloadStart + 4)
                        val count = readU32Be(raf)
                        if (count >= 1) chunkOffset = readU64Be(raf)
                    }
                }
                "stco" -> {
                    if (box.payloadStart + 12 <= box.boxEnd) {
                        raf.seek(box.payloadStart + 4)
                        val count = readU32Be(raf)
                        if (count >= 1) chunkOffset = readU32Be(raf)
                    }
                }
            }
            pos = box.boxEnd
        }

        if (isJpegTrack && chunkOffset > 0 && sampleSize > 0) {
            tryAddCandidate(raf, chunkOffset, sampleSize, listOf(0L), candidates)
        }
    }

    private fun addEmbeddedJpegFromBox(
        raf: RandomAccessFile,
        start: Long,
        end: Long,
        maxHeaderScan: Int,
        candidates: MutableList<JpegCandidate>
    ) {
        val scanLen = minOf(maxHeaderScan.toLong(), end - start).toInt()
        if (scanLen < 4) return
        val buf = ByteArray(scanLen)
        raf.seek(start)
        raf.readFully(buf)
        for (i in 0 until buf.size - 2) {
            if (buf[i] == 0xFF.toByte() && buf[i + 1] == 0xD8.toByte() && buf[i + 2] == 0xFF.toByte()) {
                val jpgPos = start + i
                val jpgLen = (end - jpgPos).toInt()
                tryAddCandidate(raf, jpgPos, jpgLen, listOf(0L), candidates)
                return
            }
        }
    }

    private fun findChildBox(raf: RandomAccessFile, start: Long, end: Long, target: String): BoxHeader? {
        var pos = start
        while (pos + 8 <= end) {
            val box = readBoxHeader(raf, pos, end) ?: break
            if (box.type == target) return box
            pos = box.boxEnd
        }
        return null
    }

    private fun readBoxHeader(raf: RandomAccessFile, pos: Long, limit: Long): BoxHeader? {
        if (pos < 0 || pos + 8 > limit) return null
        raf.seek(pos)
        val size32 = readU32Be(raf)
        val typeBytes = ByteArray(4)
        raf.readFully(typeBytes)
        val type = String(typeBytes, Charsets.US_ASCII)

        val (boxSize, headerSize) = when (size32) {
            1L -> {
                if (pos + 16 > limit) return null
                readU64Be(raf) to 16L
            }
            0L -> (limit - pos) to 8L
            else -> size32 to 8L
        }
        if (boxSize < headerSize) return null
        val boxEnd = minOf(pos + boxSize, limit)
        return BoxHeader(type, pos + headerSize, boxEnd)
    }

    // -------------------------------------------------------------------------
    // TIFF-basierte RAWs (ORF, NEF, NRW, RW2, RWL, ARW, CR2, PEF, SRW, DNG)
    // -------------------------------------------------------------------------
    private fun extractTiffBased(raf: RandomAccessFile): RawPreviewData? {
        val fileLen = raf.length()
        raf.seek(0)
        val b0 = raf.read()
        val b1 = raf.read()
        val b2 = raf.read()
        val b3 = raf.read()

        val littleEndian = when {
            b0 == 0x49 && b1 == 0x49 -> true  // "II"
            b0 == 0x4D && b1 == 0x4D -> false // "MM"
            else -> return scanFallback(raf, 1)
        }

        val magic = if (littleEndian) (b2 or (b3 shl 8)) else ((b2 shl 8) or b3)
        val isOlympusMagic = (b2 == 0x52 && (b3 == 0x4F || b3 == 0x53)) ||
            (b3 == 0x52 && (b2 == 0x4F || b2 == 0x53))
        val isPanasonicMagic = magic == 0x0055

        if (magic != 42 && !isOlympusMagic && !isPanasonicMagic) {
            return scanFallback(raf, 1)
        }

        val ifd0Offset = readU32(raf, littleEndian)
        var orientation = 1
        var exifOffset = -1L
        val candidates = mutableListOf<JpegCandidate>()
        val visited = mutableSetOf<Long>()

        fun processIfd(offset: Long, isTopLevelZero: Boolean, depth: Int) {
            if (offset <= 0 || offset >= fileLen || depth > 5 || !visited.add(offset)) return
            val (entries, nextOffset) = readIfd(raf, offset, littleEndian)

            var jpgOffset = -1L
            var jpgLength = -1
            var stripOffset = -1L
            var stripLength = -1
            var stripSingle = false

            for (e in entries) {
                when (e.tag) {
                    0x0112 -> if (isTopLevelZero || orientation == 1) orientation = e.shortValue
                    0x8769 -> if (exifOffset < 0) exifOffset = e.valueOrOffset
                    // Panasonic RW2 / Leica RWL: eingebettetes Vorschau-JPEG
                    0x002E -> tryAddCandidate(raf, e.valueOrOffset, e.count.toInt(), listOf(0L), candidates)
                    // Standard JPEG-Vorschau (TIFF/EXIF/SubIFD)
                    0x0201 -> jpgOffset = e.valueOrOffset
                    0x0202 -> jpgLength = e.valueOrOffset.toInt()
                    // Einzelner Strip (z. B. Canon CR2 IFD0 Full-Preview, Pentax/Sony)
                    0x0111 -> {
                        if (e.count == 1L) {
                            stripOffset = e.valueOrOffset
                            stripSingle = true
                        }
                    }
                    0x0117 -> {
                        if (e.count == 1L) {
                            stripLength = e.valueOrOffset.toInt()
                        }
                    }
                    // SubIFDs (Nikon NEF Full-Res Preview, Sony ARW, DNG, PEF)
                    0x014A -> {
                        if (e.count == 1L) {
                            processIfd(e.valueOrOffset, false, depth + 1)
                        } else if (e.count in 2..16 && e.valueOrOffset > 0 && e.valueOrOffset + e.count * 4 <= fileLen) {
                            val subOffsets = mutableListOf<Long>()
                            raf.seek(e.valueOrOffset)
                            for (i in 0 until e.count.toInt()) {
                                subOffsets.add(readU32(raf, littleEndian))
                            }
                            for (subOff in subOffsets) {
                                processIfd(subOff, false, depth + 1)
                            }
                        }
                    }
                }
            }

            if (jpgOffset > 0 && jpgLength > 0) {
                tryAddCandidate(raf, jpgOffset, jpgLength, listOf(0L), candidates)
            }
            if (stripSingle && stripOffset > 0 && stripLength > 0) {
                tryAddCandidate(raf, stripOffset, stripLength, listOf(0L), candidates)
            }

            if (nextOffset > 0 && nextOffset < fileLen && depth < 3) {
                processIfd(nextOffset, false, depth + 1)
            }
        }

        processIfd(ifd0Offset, true, 0)

        // Exif IFD -> MakerNotes (Olympus/OM System & ältere Nikon NEFs)
        if (exifOffset > 0 && exifOffset < fileLen) {
            val (exifEntries, _) = readIfd(raf, exifOffset, littleEndian)
            val makerNote = exifEntries.firstOrNull { it.tag == 0x927C }
            if (makerNote != null) {
                parseMakerNote(raf, makerNote.valueOrOffset, littleEndian, candidates)
            }
        }

        return readBestCandidate(raf, candidates, orientation) ?: scanFallback(raf, orientation)
    }

    private fun readTiffOrientationAt(raf: RandomAccessFile, base: Long, end: Long): Int {
        if (base < 0 || base + 12 > end) return 1
        raf.seek(base)
        val b0 = raf.read()
        val b1 = raf.read()
        val le = when {
            b0 == 0x49 && b1 == 0x49 -> true
            b0 == 0x4D && b1 == 0x4D -> false
            else -> return 1
        }
        raf.read()
        raf.read()
        val ifdOff = readU32(raf, le)
        val (entries, _) = readIfd(raf, base + ifdOff, le)
        return entries.firstOrNull { it.tag == 0x0112 }?.shortValue ?: 1
    }

    private fun parseMakerNote(
        raf: RandomAccessFile,
        mnStart: Long,
        defaultLe: Boolean,
        candidates: MutableList<JpegCandidate>
    ) {
        if (mnStart <= 0 || mnStart + 20 >= raf.length()) return
        raf.seek(mnStart)
        val header = ByteArray(18)
        raf.readFully(header)
        val headerStr12 = String(header, 0, 12, Charsets.US_ASCII)
        val headerStr8 = String(header, 0, 8, Charsets.US_ASCII)

        // Nikon MakerNote ("Nikon\0" + 4 Bytes + eingebetteter TIFF-Header bei +10)
        if (headerStr8.startsWith("Nikon\u0000")) {
            val tiffBase = mnStart + 10
            val mnLe = when {
                header[10] == 0x49.toByte() && header[11] == 0x49.toByte() -> true
                header[10] == 0x4D.toByte() && header[11] == 0x4D.toByte() -> false
                else -> return
            }
            raf.seek(tiffBase + 4)
            val mnIfdOff = readU32(raf, mnLe)
            val (mnEntries, _) = readIfd(raf, tiffBase + mnIfdOff, mnLe)
            val prevIfd = mnEntries.firstOrNull { it.tag == 0x0011 }?.valueOrOffset ?: return
            val (prevEntries, _) = readIfd(raf, tiffBase + prevIfd, mnLe)
            var jpgOff = -1L
            var jpgLen = -1
            for (e in prevEntries) {
                when (e.tag) {
                    0x0201 -> jpgOff = e.valueOrOffset
                    0x0202 -> jpgLen = e.valueOrOffset.toInt()
                }
            }
            if (jpgOff > 0 && jpgLen > 0) {
                tryAddCandidate(raf, jpgOff, jpgLen, listOf(tiffBase, 0L), candidates)
            }
            return
        }

        // OM System (16-Byte Header: "OM SYSTEM\0\0\0" + Endian + Version) & Olympus MakerNote
        val (ifdStart, mnLe, bases) = when {
            headerStr12 == "OM SYSTEM\u0000\u0000\u0000" -> {
                val le = when {
                    header[12] == 0x49.toByte() && header[13] == 0x49.toByte() -> true
                    header[12] == 0x4D.toByte() && header[13] == 0x4D.toByte() -> false
                    else -> defaultLe
                }
                Triple(mnStart + 16, le, listOf(mnStart, 0L, mnStart + 16))
            }
            headerStr8.startsWith("OLYMPUS\u0000") -> {
                val le = when {
                    header[8] == 0x49.toByte() && header[9] == 0x49.toByte() -> true
                    header[8] == 0x4D.toByte() && header[9] == 0x4D.toByte() -> false
                    else -> defaultLe
                }
                Triple(mnStart + 12, le, listOf(mnStart, 0L, mnStart + 12))
            }
            headerStr8.startsWith("OLYMP\u0000") -> {
                Triple(mnStart + 8, defaultLe, listOf(0L, mnStart, mnStart + 8))
            }
            else -> {
                Triple(mnStart, defaultLe, listOf(0L, mnStart))
            }
        }

        val (mnEntries, _) = readIfd(raf, ifdStart, mnLe)
        var prevStart = -1L
        var prevLen = -1
        var camSettingsOffset = -1L

        for (e in mnEntries) {
            when (e.tag) {
                0x0100 -> tryAddCandidate(raf, e.valueOrOffset, e.count.toInt(), bases, candidates)
                0x0088 -> prevStart = e.valueOrOffset
                0x0089 -> prevLen = e.valueOrOffset.toInt()
                0x2020 -> camSettingsOffset = e.valueOrOffset
            }
        }
        if (prevStart > 0 && prevLen > 0) {
            tryAddCandidate(raf, prevStart, prevLen, bases, candidates)
        }

        if (camSettingsOffset > 0) {
            for (csBase in listOf(mnStart, 0L)) {
                val (csEntries, _) = readIfd(raf, csBase + camSettingsOffset, mnLe)
                if (csEntries.isEmpty()) continue
                var csPrevStart = -1L
                var csPrevLen = -1
                for (e in csEntries) {
                    when (e.tag) {
                        0x0101 -> csPrevStart = e.valueOrOffset
                        0x0102 -> csPrevLen = e.valueOrOffset.toInt()
                    }
                }
                if (csPrevStart > 0 && csPrevLen > 0) {
                    tryAddCandidate(raf, csPrevStart, csPrevLen, listOf(mnStart, 0L), candidates)
                    break
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Kandidaten-Prüfung (filtert verlustfreie SOF3-RAW-Streams zuverlässig aus)
    // -------------------------------------------------------------------------
    private fun tryAddCandidate(
        raf: RandomAccessFile,
        rawOffset: Long,
        length: Int,
        bases: List<Long>,
        candidates: MutableList<JpegCandidate>
    ) {
        if (length < 1024 || length > MAX_JPEG_SIZE) return
        val fileLen = raf.length()
        for (base in bases) {
            val pos = base + rawOffset
            if (pos < 0 || pos + length > fileLen) continue
            if (isStandardJpeg(raf, pos, length)) {
                candidates.add(JpegCandidate(pos, length))
                return
            }
        }
    }

    private fun isStandardJpeg(raf: RandomAccessFile, start: Long, length: Int): Boolean {
        val end = start + length
        raf.seek(start)
        if (raf.read() != 0xFF || raf.read() != 0xD8) return false

        var markersChecked = 0
        while (raf.filePointer < end - 2 && markersChecked < 128) {
            var b = raf.read()
            if (b < 0) return false
            while (b != 0xFF) {
                b = raf.read()
                if (b < 0 || raf.filePointer >= end) return false
            }
            var marker = raf.read()
            while (marker == 0xFF) {
                marker = raf.read()
            }
            if (marker < 0) return false
            markersChecked++

            when (marker) {
                // Baseline / Extended Sequential / Progressive DCT -> dekodierbares Vorschau-JPEG
                0xC0, 0xC1, 0xC2 -> return true
                // Lossless (SOF3 wie bei Canon CR2 RAW) / Arithmetic -> überspringen
                0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF -> return false
                0xD9, 0xDA -> return false
                0x01, in 0xD0..0xD8 -> continue
                else -> {
                    val hi = raf.read()
                    val lo = raf.read()
                    if (hi < 0 || lo < 0) return false
                    val segLen = (hi shl 8) or lo
                    if (segLen < 2) return false
                    val nextPos = raf.filePointer + segLen - 2
                    if (nextPos >= end) return false
                    raf.seek(nextPos)
                }
            }
        }
        return false
    }

    private fun readBestCandidate(
        raf: RandomAccessFile,
        candidates: List<JpegCandidate>,
        orientation: Int
    ): RawPreviewData? {
        val sorted = candidates.distinctBy { it.offset }.sortedByDescending { it.length }
        for (c in sorted) {
            val bytes = ByteArray(c.length)
            raf.seek(c.offset)
            raf.readFully(bytes)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                return RawPreviewData(bytes, orientation)
            }
        }
        return null
    }

    private fun refineOrientationFromJpeg(data: RawPreviewData): RawPreviewData {
        if (data.orientation != 1) return data
        return try {
            val exif = ExifInterface(ByteArrayInputStream(data.jpegBytes))
            val jpgOrientation = exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
            if (jpgOrientation > 1) data.copy(orientation = jpgOrientation) else data
        } catch (_: Exception) {
            data
        }
    }

    private fun scanFallback(raf: RandomAccessFile, orientation: Int): RawPreviewData? {
        val fileLen = raf.length()
        val regions = mutableListOf<Pair<Long, Int>>()
        regions.add(0L to minOf(fileLen, 2L * 1024L * 1024L).toInt())
        if (fileLen > 2L * 1024 * 1024) {
            val tailSize = minOf(fileLen, 3L * 1024L * 1024L).toInt()
            regions.add((fileLen - tailSize) to tailSize)
        }

        var bestBytes: ByteArray? = null
        for ((start, len) in regions) {
            val buf = ByteArray(len)
            raf.seek(start)
            raf.readFully(buf)
            var i = 0
            while (i < buf.size - 4) {
                if (buf[i] == 0xFF.toByte() && buf[i + 1] == 0xD8.toByte() && buf[i + 2] == 0xFF.toByte() &&
                    isValidJpegMarker(buf[i + 3].toInt() and 0xFF)
                ) {
                    var j = i + 3
                    while (j < buf.size - 1) {
                        if (buf[j] == 0xFF.toByte() && buf[j + 1] == 0xD9.toByte()) {
                            val size = (j + 2) - i
                            if (size > (bestBytes?.size ?: 4096)) {
                                val slice = buf.copyOfRange(i, j + 2)
                                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                BitmapFactory.decodeByteArray(slice, 0, slice.size, bounds)
                                if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                                    bestBytes = slice
                                }
                            }
                            i = j + 2
                            break
                        }
                        j++
                    }
                }
                i++
            }
        }
        return bestBytes?.let { RawPreviewData(it, orientation) }
    }

    private fun isValidJpegMarker(marker: Int): Boolean =
        marker in 0xE0..0xEF || marker == 0xDB || marker in 0xC0..0xC4 || marker == 0xFE

    // -------------------------------------------------------------------------
    // Low-Level Reader
    // -------------------------------------------------------------------------
    private fun readIfd(
        raf: RandomAccessFile,
        offset: Long,
        littleEndian: Boolean
    ): Pair<List<IfdEntry>, Long> {
        val fileLen = raf.length()
        if (offset < 0 || offset + 2 > fileLen) return emptyList<IfdEntry>() to 0L
        raf.seek(offset)
        val count = readU16(raf, littleEndian)
        if (count <= 0 || count > 300 || offset + 2 + count * 12L > fileLen) {
            return emptyList<IfdEntry>() to 0L
        }

        val entries = ArrayList<IfdEntry>(count)
        for (i in 0 until count) {
            val tag = readU16(raf, littleEndian)
            val type = readU16(raf, littleEndian)
            val valueCount = readU32(raf, littleEndian)
            val v1 = readU16(raf, littleEndian)
            val v2 = readU16(raf, littleEndian)
            val valueOrOffset = if (littleEndian) {
                v1.toLong() or (v2.toLong() shl 16)
            } else {
                (v1.toLong() shl 16) or v2.toLong()
            }
            entries.add(IfdEntry(tag, type, valueCount, valueOrOffset, v1))
        }
        val nextIfd = if (raf.filePointer + 4 <= fileLen) readU32(raf, littleEndian) else 0L
        return entries to nextIfd
    }

    private fun readU16(raf: RandomAccessFile, le: Boolean): Int {
        val b0 = raf.read()
        val b1 = raf.read()
        if (b0 < 0 || b1 < 0) return -1
        return if (le) (b0 or (b1 shl 8)) else ((b0 shl 8) or b1)
    }

    private fun readU32(raf: RandomAccessFile, le: Boolean): Long {
        val b0 = raf.read().toLong()
        val b1 = raf.read().toLong()
        val b2 = raf.read().toLong()
        val b3 = raf.read().toLong()
        if (b0 < 0 || b1 < 0 || b2 < 0 || b3 < 0) return -1L
        return if (le) {
            b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        } else {
            (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
        }
    }

    private fun readU32Be(raf: RandomAccessFile): Long = readU32(raf, false)

    private fun readU64Be(raf: RandomAccessFile): Long {
        val hi = readU32Be(raf)
        val lo = readU32Be(raf)
        if (hi < 0 || lo < 0) return -1L
        return (hi shl 32) or lo
    }

    private fun readHex(raf: RandomAccessFile, byteCount: Int): String {
        val buf = ByteArray(byteCount)
        raf.readFully(buf)
        val sb = StringBuilder(byteCount * 2)
        for (b in buf) {
            sb.append(String.format(Locale.ROOT, "%02x", b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    // -------------------------------------------------------------------------
    // EXIF-Metadaten (TIFF-basierte RAWs + Standard-Bilder/JPEG-Vorschau)
    // -------------------------------------------------------------------------
    fun extractExifInfo(file: File): ImageExifInfo {
        if (!file.exists() || !file.canRead()) return ImageExifInfo()
        if (isRawFile(file)) {
            val tiffExif = extractTiffExifInfo(file)
            if (tiffExif.camera != null || tiffExif.aperture != null || tiffExif.iso != null) {
                return tiffExif
            }
            // Fallback for CR3 / RAF: inspect embedded JPEG preview EXIF
            val preview = extractPreview(file)
            if (preview != null) {
                val fromJpeg = extractExifFromJpegBytes(preview.jpegBytes)
                if (fromJpeg.camera != null || fromJpeg.aperture != null || fromJpeg.iso != null) {
                    return fromJpeg
                }
            }
            return tiffExif
        }
        return extractStandardExifInfo(file)
    }

    private fun extractTiffExifInfo(file: File): ImageExifInfo {
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val b0 = raf.read()
                val b1 = raf.read()
                val b2 = raf.read()
                val b3 = raf.read()
                val le = when {
                    b0 == 0x49 && b1 == 0x49 -> true
                    b0 == 0x4D && b1 == 0x4D -> false
                    else -> return ImageExifInfo()
                }
                val magic = if (le) (b2 or (b3 shl 8)) else ((b2 shl 8) or b3)
                val isOlympusMagic = (b2 == 0x52 && (b3 == 0x4F || b3 == 0x53)) ||
                    (b3 == 0x52 && (b2 == 0x4F || b2 == 0x53))
                if (magic != 42 && !isOlympusMagic && magic != 0x0055) return ImageExifInfo()

                val ifd0Offset = readU32(raf, le)
                val (ifd0, _) = readIfd(raf, ifd0Offset, le)

                var make: String? = null
                var model: String? = null
                var dateTime: String? = null
                var width = 0L
                var height = 0L
                var exifOffset = -1L

                for (e in ifd0) {
                    when (e.tag) {
                        0x0100 -> width = if (e.type == 3) e.shortValue.toLong() else e.valueOrOffset
                        0x0101 -> height = if (e.type == 3) e.shortValue.toLong() else e.valueOrOffset
                        0x010F -> make = readAscii(raf, e)
                        0x0110 -> model = readAscii(raf, e)
                        0x0132 -> if (dateTime == null) dateTime = readAscii(raf, e)
                        0x8769 -> exifOffset = e.valueOrOffset
                    }
                }

                var lens: String? = null
                var focalLength: String? = null
                var aperture: String? = null
                var shutterSpeed: String? = null
                var iso: String? = null

                if (exifOffset > 0 && exifOffset < raf.length()) {
                    val (exifEntries, _) = readIfd(raf, exifOffset, le)
                    for (e in exifEntries) {
                        when (e.tag) {
                            0x829A -> readRational(raf, e, le)?.let { shutterSpeed = formatShutter(it) }
                            0x829D -> readRational(raf, e, le)?.let { aperture = formatAperture(it) }
                            0x8827 -> {
                                val isoVal = if (e.count <= 2) e.shortValue else readShortAt(raf, e.valueOrOffset, le)
                                if (isoVal > 0) iso = "ISO $isoVal"
                            }
                            0x9003 -> readAscii(raf, e)?.let { dateTime = it }
                            0x920A -> readRational(raf, e, le)?.let { focalLength = formatFocalLength(it) }
                            0xA434 -> lens = readAscii(raf, e)
                        }
                    }
                }

                val camera = when {
                    !model.isNullOrBlank() -> model.trim()
                    !make.isNullOrBlank() -> make.trim()
                    else -> null
                }
                val resolution = if (width > 0 && height > 0) "${width} × ${height} px" else null

                ImageExifInfo(
                    camera = camera,
                    lens = lens?.trim()?.takeIf { it.isNotEmpty() },
                    focalLength = focalLength,
                    aperture = aperture,
                    shutterSpeed = shutterSpeed,
                    iso = iso,
                    dateTime = dateTime?.trim()?.takeIf { it.isNotEmpty() },
                    resolution = resolution
                )
            }
        } catch (_: Exception) {
            ImageExifInfo()
        }
    }

    private fun extractExifFromJpegBytes(jpegBytes: ByteArray): ImageExifInfo {
        return try {
            val exif = ExifInterface(ByteArrayInputStream(jpegBytes))
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, bounds)
            val resolution = if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                "${bounds.outWidth} × ${bounds.outHeight} px"
            } else null
            parseAndroidExifInterface(exif, resolution)
        } catch (_: Exception) {
            ImageExifInfo()
        }
    }

    private fun extractStandardExifInfo(file: File): ImageExifInfo {
        return try {
            val exif = ExifInterface(file.absolutePath)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val resolution = if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                "${bounds.outWidth} × ${bounds.outHeight} px"
            } else null
            parseAndroidExifInterface(exif, resolution)
        } catch (_: Exception) {
            ImageExifInfo()
        }
    }

    private fun parseAndroidExifInterface(exif: ExifInterface, resolution: String?): ImageExifInfo {
        val exposure = exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.toDoubleOrNull()
        val fNum = exif.getAttribute(ExifInterface.TAG_F_NUMBER)?.toDoubleOrNull()
        val focal = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, -1.0)
        val isoVal = exif.getAttribute("PhotographicSensitivity")
            ?: exif.getAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS)

        return ImageExifInfo(
            camera = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim()?.takeIf { it.isNotEmpty() }
                ?: exif.getAttribute(ExifInterface.TAG_MAKE)?.trim()?.takeIf { it.isNotEmpty() },
            lens = exif.getAttribute("LensModel")?.trim()?.takeIf { it.isNotEmpty() },
            focalLength = if (focal > 0) formatFocalLength(focal) else null,
            aperture = fNum?.takeIf { it > 0 }?.let { formatAperture(it) },
            shutterSpeed = exposure?.takeIf { it > 0 }?.let { formatShutter(it) },
            iso = isoVal?.trim()?.takeIf { it.isNotEmpty() }?.let { "ISO $it" },
            dateTime = (exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                ?: exif.getAttribute(ExifInterface.TAG_DATETIME))?.trim()?.takeIf { it.isNotEmpty() },
            resolution = resolution
        )
    }

    private fun readAscii(raf: RandomAccessFile, entry: IfdEntry): String? {
        val len = entry.count.toInt()
        if (len <= 4 || len > 256) return null
        val off = entry.valueOrOffset
        if (off < 0 || off + len > raf.length()) return null
        val buf = ByteArray(len)
        raf.seek(off)
        raf.readFully(buf)
        val end = buf.indexOf(0.toByte()).let { if (it >= 0) it else buf.size }
        return String(buf, 0, end, Charsets.UTF_8).trim().takeIf { it.isNotEmpty() }
    }

    private fun readRational(raf: RandomAccessFile, entry: IfdEntry, le: Boolean): Double? {
        val off = entry.valueOrOffset
        if (off < 0 || off + 8 > raf.length()) return null
        raf.seek(off)
        val num = readU32(raf, le)
        val den = readU32(raf, le)
        if (den <= 0L) return null
        return num.toDouble() / den.toDouble()
    }

    private fun readShortAt(raf: RandomAccessFile, offset: Long, le: Boolean): Int {
        if (offset < 0 || offset + 2 > raf.length()) return -1
        raf.seek(offset)
        return readU16(raf, le)
    }

    private fun formatFocalLength(mm: Double): String {
        val rounded = (mm * 10.0).roundToInt() / 10.0
        return if (rounded % 1.0 == 0.0) "${rounded.toInt()} mm"
        else String.format(Locale.getDefault(), "%.1f mm", rounded)
    }

    private fun formatAperture(f: Double): String {
        val rounded = (f * 10.0).roundToInt() / 10.0
        return if (rounded % 1.0 == 0.0) "f/${rounded.toInt()}"
        else String.format(Locale.getDefault(), "f/%.1f", rounded)
    }

    private fun formatShutter(seconds: Double): String {
        if (seconds <= 0.0) return ""
        return if (seconds >= 1.0) {
            if (seconds % 1.0 < 0.05) "${seconds.roundToInt()} s"
            else String.format(Locale.getDefault(), "%.1f s", seconds)
        } else {
            val denom = (1.0 / seconds).roundToInt().coerceAtLeast(1)
            "1/$denom s"
        }
    }

    // -------------------------------------------------------------------------
    // Bitmap-Decoding & Export
    // -------------------------------------------------------------------------
    fun decodeBitmap(preview: RawPreviewData, reqWidth: Int, reqHeight: Int): Pair<Bitmap, Boolean>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(preview.jpegBytes, 0, preview.jpegBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val sampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, reqWidth, reqHeight)
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val rawBitmap = BitmapFactory.decodeByteArray(
            preview.jpegBytes, 0, preview.jpegBytes.size, decodeOpts
        ) ?: return null

        val rotated = rotateIfNeeded(rawBitmap, preview.orientation)
        return rotated to (sampleSize > 1)
    }

    fun decodeDirectFallback(file: File, reqWidth: Int, reqHeight: Int): Pair<Bitmap, Boolean>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val sampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, reqWidth, reqHeight)
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val bitmap = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null
        return bitmap to (sampleSize > 1)
    }

    private fun computeSampleSize(width: Int, height: Int, reqWidth: Int, reqHeight: Int): Int {
        var sampleSize = 1
        if (reqWidth > 0 && reqHeight > 0) {
            val halfH = height / 2
            val halfW = width / 2
            while ((halfH / sampleSize) >= reqHeight && (halfW / sampleSize) >= reqWidth) {
                sampleSize *= 2
            }
        }
        return sampleSize
    }

    private fun rotateIfNeeded(bitmap: Bitmap, orientation: Int): Bitmap {
        val degrees = when (orientation) {
            3 -> 180f
            6 -> if (bitmap.width > bitmap.height) 90f else 0f
            8 -> if (bitmap.width > bitmap.height) 270f else 0f
            else -> 0f
        }
        if (degrees == 0f) return bitmap
        val matrix = Matrix().apply { postRotate(degrees) }
        val result = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (result !== bitmap) bitmap.recycle()
        return result
    }

    fun exportPreviewToCacheJpeg(rawFile: File, cacheDir: File): File? {
        val preview = extractPreview(rawFile)
        val bitmap = (if (preview != null) {
            decodeBitmap(preview, 0, 0)?.first
        } else if (rawFile.extension.equals("dng", ignoreCase = true)) {
            decodeDirectFallback(rawFile, 0, 0)?.first
        } else {
            null
        }) ?: return null

        val outFile = File(cacheDir, "${rawFile.nameWithoutExtension}.jpg")
        return try {
            FileOutputStream(outFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
            }
            bitmap.recycle()
            outFile
        } catch (_: Exception) {
            bitmap.recycle()
            null
        }
    }

    fun exportPreviewToJpeg(context: Context, rawFile: File, fallbackTargetDir: File? = null): File? {
        val preview = extractPreview(rawFile)
        val bitmap = (if (preview != null) {
            decodeBitmap(preview, 0, 0)?.first
        } else if (rawFile.extension.equals("dng", ignoreCase = true)) {
            decodeDirectFallback(rawFile, 0, 0)?.first
        } else {
            null
        }) ?: return null

        val defaultDir = fallbackTargetDir ?: FileShareHelper.getInternalDownloadDir()
        val targetDir = if (FileShareHelper.isExternalStorageFile(rawFile) || rawFile.parentFile?.canWrite() != true) {
            defaultDir.apply { if (!exists()) mkdirs() }
        } else {
            rawFile.parentFile ?: defaultDir.apply { if (!exists()) mkdirs() }
        }
        val outFile = File(targetDir, "${rawFile.nameWithoutExtension}_preview.jpg")
        return try {
            FileOutputStream(outFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
            }
            bitmap.recycle()
            MediaScannerConnection.scanFile(
                context,
                arrayOf(outFile.absolutePath),
                arrayOf("image/jpeg"),
                null
            )
            outFile
        } catch (_: Exception) {
            bitmap.recycle()
            null
        }
    }
}

class RawFetcher(
    private val file: File,
    private val options: Options
) : Fetcher {

    override suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
        val reqW = options.size.width.pxOrElse { 0 }
        val reqH = options.size.height.pxOrElse { 0 }
        val isThumbnailRequest = reqW in 1..480 && reqH in 1..480

        if (isThumbnailRequest) {
            val cachedFile = getThumbnailCacheFile(options.context, file)
            if (cachedFile.exists() && cachedFile.length() > 0) {
                val cachedBitmap = BitmapFactory.decodeFile(cachedFile.absolutePath)
                if (cachedBitmap != null) {
                    return@withContext DrawableResult(
                        drawable = BitmapDrawable(options.context.resources, cachedBitmap),
                        isSampled = true,
                        dataSource = DataSource.DISK
                    )
                }
            }
        }

        ioSemaphore.withPermit {
            ensureActive()
            val preview = RawPreviewExtractor.extractPreview(file)
            ensureActive()
            val decoded = (if (preview != null) {
                RawPreviewExtractor.decodeBitmap(preview, reqW, reqH)
            } else if (file.extension.equals("dng", ignoreCase = true)) {
                RawPreviewExtractor.decodeDirectFallback(file, reqW, reqH)
            } else {
                null
            }) ?: error("Keine RAW-Vorschau gefunden in ${file.name}")

            if (isThumbnailRequest) {
                saveThumbnailToCache(options.context, file, decoded.first)
            }

            DrawableResult(
                drawable = BitmapDrawable(options.context.resources, decoded.first),
                isSampled = decoded.second,
                dataSource = DataSource.DISK
            )
        }
    }

    private fun getThumbnailCacheFile(context: Context, source: File): File {
        val dir = File(context.cacheDir, "raw_thumbs").apply { if (!exists()) mkdirs() }
        val keyInput = "${source.absolutePath}|${source.length()}|${source.lastModified()}"
        val digest = MessageDigest.getInstance("MD5").digest(keyInput.toByteArray())
        val hex = digest.joinToString("") { "%02x".format(it) }
        return File(dir, "$hex.jpg")
    }

    private fun saveThumbnailToCache(context: Context, source: File, bitmap: Bitmap) {
        try {
            val outFile = getThumbnailCacheFile(context, source)
            FileOutputStream(outFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
            }
        } catch (_: Exception) {
            // Cache write failures are non-fatal
        }
    }

    companion object {
        private val ioSemaphore = Semaphore(permits = 3)
    }

    class Factory : Fetcher.Factory<File> {
        override fun create(data: File, options: Options, imageLoader: ImageLoader): Fetcher? {
            return if (RawPreviewExtractor.isRawFile(data)) {
                RawFetcher(data, options)
            } else {
                null
            }
        }
    }
}
