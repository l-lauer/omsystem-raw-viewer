package com.example.orfviewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import android.media.MediaScannerConnection
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.request.Options
import coil.size.pxOrElse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

data class OrfPreviewData(
    val jpegBytes: ByteArray,
    val orientation: Int
)

object OrfPreviewExtractor {

    private data class IfdEntry(
        val tag: Int,
        val type: Int,
        val count: Long,
        val valueOrOffset: Long,
        val shortValue: Int
    )

    private data class JpegCandidate(val offset: Long, val length: Int)

    fun extractPreview(file: File): OrfPreviewData? {
        if (!file.exists() || !file.canRead() || file.length() < 64) return null

        return try {
            RandomAccessFile(file, "r").use { raf ->
                val fileLen = raf.length()
                val b0 = raf.read()
                val b1 = raf.read()
                val b2 = raf.read()
                val b3 = raf.read()

                val littleEndian = when {
                    b0 == 0x49 && b1 == 0x49 -> true  // "II"
                    b0 == 0x4D && b1 == 0x4D -> false // "MM"
                    else -> return scanFallback(raf, 1)
                }

                // Standard TIFF (42) oder Olympus ORF ("RO" / "RS")
                val magic = if (littleEndian) (b2 or (b3 shl 8)) else ((b2 shl 8) or b3)
                val isOlympusMagic = (b2 == 0x52 && (b3 == 0x4F || b3 == 0x53)) ||
                    (b3 == 0x52 && (b2 == 0x4F || b2 == 0x53))
                if (magic != 42 && !isOlympusMagic) {
                    return scanFallback(raf, 1)
                }

                val ifd0Offset = readU32(raf, littleEndian)
                var orientation = 1
                var exifOffset = -1L
                val candidates = mutableListOf<JpegCandidate>()

                var currentIfdOffset = ifd0Offset
                var ifdDepth = 0
                while (currentIfdOffset > 0 && currentIfdOffset < fileLen && ifdDepth < 3) {
                    val (entries, nextOffset) = readIfd(raf, currentIfdOffset, littleEndian)
                    var jpgOffset = -1L
                    var jpgLength = -1

                    for (e in entries) {
                        when (e.tag) {
                            0x0112 -> if (ifdDepth == 0) orientation = e.shortValue
                            0x8769 -> exifOffset = e.valueOrOffset
                            0x0201 -> jpgOffset = e.valueOrOffset
                            0x0202 -> jpgLength = e.valueOrOffset.toInt()
                        }
                    }
                    if (jpgOffset > 0 && jpgLength > 0) {
                        tryAddCandidate(raf, jpgOffset, jpgLength, listOf(0L), candidates)
                    }
                    currentIfdOffset = nextOffset
                    ifdDepth++
                }

                if (exifOffset > 0 && exifOffset < fileLen) {
                    val (exifEntries, _) = readIfd(raf, exifOffset, littleEndian)
                    val makerNote = exifEntries.firstOrNull { it.tag == 0x927C }
                    if (makerNote != null) {
                        parseOlympusMakerNote(raf, makerNote.valueOrOffset, littleEndian, candidates)
                    }
                }

                val best = candidates.maxByOrNull { it.length }
                if (best != null) {
                    val bytes = ByteArray(best.length)
                    raf.seek(best.offset)
                    raf.readFully(bytes)
                    OrfPreviewData(bytes, orientation)
                } else {
                    scanFallback(raf, orientation)
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseOlympusMakerNote(
        raf: RandomAccessFile,
        mnStart: Long,
        defaultLe: Boolean,
        candidates: MutableList<JpegCandidate>
    ) {
        if (mnStart <= 0 || mnStart + 16 >= raf.length()) return
        raf.seek(mnStart)
        val header = ByteArray(12)
        raf.readFully(header)
        val headerStr = String(header, 0, 8, Charsets.US_ASCII)

        val (ifdStart, mnLe, bases) = when {
            headerStr.startsWith("OLYMPUS\u0000") -> {
                val le = when {
                    header[8] == 0x49.toByte() && header[9] == 0x49.toByte() -> true
                    header[8] == 0x4D.toByte() && header[9] == 0x4D.toByte() -> false
                    else -> defaultLe
                }
                Triple(mnStart + 12, le, listOf(mnStart, 0L, mnStart + 12))
            }
            headerStr.startsWith("OLYMP\u0000") -> {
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
                    tryAddCandidate(raf, csPrevStart, csPrevLen, listOf(0L, mnStart), candidates)
                    break
                }
            }
        }
    }

    private fun tryAddCandidate(
        raf: RandomAccessFile,
        rawOffset: Long,
        length: Int,
        bases: List<Long>,
        candidates: MutableList<JpegCandidate>
    ) {
        if (length < 1024 || length > 25 * 1024 * 1024) return
        val fileLen = raf.length()
        for (base in bases) {
            val pos = base + rawOffset
            if (pos < 0 || pos + length > fileLen) continue
            raf.seek(pos)
            if (raf.read() == 0xFF && raf.read() == 0xD8) {
                candidates.add(JpegCandidate(pos, length))
                return
            }
        }
    }

    private fun scanFallback(raf: RandomAccessFile, orientation: Int): OrfPreviewData? {
        val fileLen = raf.length()
        val regions = mutableListOf<Pair<Long, Int>>()
        regions.add(0L to minOf(fileLen, 512L * 1024L).toInt())
        if (fileLen > 1024 * 1024) {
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
                if (buf[i] == 0xFF.toByte() && buf[i + 1] == 0xD8.toByte() && buf[i + 2] == 0xFF.toByte()) {
                    var j = i + 3
                    while (j < buf.size - 1) {
                        if (buf[j] == 0xFF.toByte() && buf[j + 1] == 0xD9.toByte()) {
                            val size = (j + 2) - i
                            if (size > (bestBytes?.size ?: 4096)) {
                                bestBytes = buf.copyOfRange(i, j + 2)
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
        return bestBytes?.let { OrfPreviewData(it, orientation) }
    }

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

    fun decodeBitmap(preview: OrfPreviewData, reqWidth: Int, reqHeight: Int): Pair<Bitmap, Boolean>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(preview.jpegBytes, 0, preview.jpegBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        if (reqWidth > 0 && reqHeight > 0) {
            val halfH = bounds.outHeight / 2
            val halfW = bounds.outWidth / 2
            while ((halfH / sampleSize) >= reqHeight && (halfW / sampleSize) >= reqWidth) {
                sampleSize *= 2
            }
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val rawBitmap = BitmapFactory.decodeByteArray(
            preview.jpegBytes, 0, preview.jpegBytes.size, decodeOpts
        ) ?: return null

        val rotated = rotateIfNeeded(rawBitmap, preview.orientation)
        return rotated to (sampleSize > 1)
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

    fun exportPreviewToJpeg(context: Context, orfFile: File): File? {
        val preview = extractPreview(orfFile) ?: return null
        val (bitmap, _) = decodeBitmap(preview, 0, 0) ?: return null
        val outFile = File(orfFile.parentFile, "${orfFile.nameWithoutExtension}_preview.jpg")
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

class OrfFetcher(
    private val file: File,
    private val options: Options
) : Fetcher {

    override suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
        val preview = OrfPreviewExtractor.extractPreview(file)
            ?: error("Keine ORF-Vorschau gefunden in ${file.name}")

        val reqW = options.size.width.pxOrElse { 0 }
        val reqH = options.size.height.pxOrElse { 0 }
        val (bitmap, isSampled) = OrfPreviewExtractor.decodeBitmap(preview, reqW, reqH)
            ?: error("ORF-Vorschau konnte nicht dekodiert werden")

        DrawableResult(
            drawable = BitmapDrawable(options.context.resources, bitmap),
            isSampled = isSampled,
            dataSource = DataSource.DISK
        )
    }

    class Factory : Fetcher.Factory<File> {
        override fun create(data: File, options: Options, imageLoader: ImageLoader): Fetcher? {
            return if (data.name.endsWith(".orf", ignoreCase = true)) {
                OrfFetcher(data, options)
            } else {
                null
            }
        }
    }
}
