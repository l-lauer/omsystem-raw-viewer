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
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.roundToInt

data class OrfPreviewData(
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
        val header = ByteArray(16)
        raf.readFully(header)
        val headerStr12 = String(header, 0, 12, Charsets.US_ASCII)
        val headerStr8 = String(header, 0, 8, Charsets.US_ASCII)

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
        regions.add(0L to minOf(fileLen, 2L * 1024L * 1024L).toInt())
        if (fileLen > 2L * 1024L * 1024L) {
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

    private fun isValidJpegMarker(marker: Int): Boolean =
        marker in 0xE0..0xEF || marker == 0xDB || marker in 0xC0..0xC4 || marker == 0xFE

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

    fun exportPreviewToCacheJpeg(orfFile: File, cacheDir: File): File? {
        val preview = extractPreview(orfFile) ?: return null
        val (bitmap, _) = decodeBitmap(preview, 0, 0) ?: return null
        val outFile = File(cacheDir, "${orfFile.nameWithoutExtension}.jpg")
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

    fun extractExifInfo(file: File): ImageExifInfo {
        if (!file.exists() || !file.canRead()) return ImageExifInfo()
        return if (file.extension.equals("orf", ignoreCase = true)) {
            extractOrfExifInfo(file)
        } else {
            extractStandardExifInfo(file)
        }
    }

    private fun extractOrfExifInfo(file: File): ImageExifInfo {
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
                if (magic != 42 && !isOlympusMagic) return ImageExifInfo()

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

    private fun extractStandardExifInfo(file: File): ImageExifInfo {
        return try {
            val exif = ExifInterface(file.absolutePath)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val resolution = if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                "${bounds.outWidth} × ${bounds.outHeight} px"
            } else null

            val exposure = exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.toDoubleOrNull()
            val fNum = exif.getAttribute(ExifInterface.TAG_F_NUMBER)?.toDoubleOrNull()
            val focal = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, -1.0)
            val isoVal = exif.getAttribute("PhotographicSensitivity")
                ?: exif.getAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS)

            ImageExifInfo(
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
        } catch (_: Exception) {
            ImageExifInfo()
        }
    }

    private fun readAscii(raf: RandomAccessFile, entry: IfdEntry): String? {
        val len = entry.count.toInt()
        if (len <= 0 || len > 256) return null
        if (len <= 4) return null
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

    fun exportPreviewToJpeg(context: Context, orfFile: File, fallbackTargetDir: File? = null): File? {
        val preview = extractPreview(orfFile) ?: return null
        val (bitmap, _) = decodeBitmap(preview, 0, 0) ?: return null
        val defaultDir = fallbackTargetDir ?: FileShareHelper.getInternalDownloadDir()
        val targetDir = if (FileShareHelper.isExternalStorageFile(orfFile) || orfFile.parentFile?.canWrite() != true) {
            defaultDir.apply { if (!exists()) mkdirs() }
        } else {
            orfFile.parentFile ?: defaultDir.apply { if (!exists()) mkdirs() }
        }
        val outFile = File(targetDir, "${orfFile.nameWithoutExtension}_preview.jpg")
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
            val preview = OrfPreviewExtractor.extractPreview(file)
                ?: error("Keine ORF-Vorschau gefunden in ${file.name}")

            ensureActive()
            val (bitmap, isSampled) = OrfPreviewExtractor.decodeBitmap(preview, reqW, reqH)
                ?: error("ORF-Vorschau konnte nicht dekodiert werden")

            if (isThumbnailRequest) {
                saveThumbnailToCache(options.context, file, bitmap)
            }

            DrawableResult(
                drawable = BitmapDrawable(options.context.resources, bitmap),
                isSampled = isSampled,
                dataSource = DataSource.DISK
            )
        }
    }

    private fun getThumbnailCacheFile(context: Context, source: File): File {
        val dir = File(context.cacheDir, "orf_thumbs").apply { if (!exists()) mkdirs() }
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
        // Limit concurrent random-access reads so USB-OTG SD cards never thrash
        private val ioSemaphore = Semaphore(permits = 3)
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
