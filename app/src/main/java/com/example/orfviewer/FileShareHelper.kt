package com.example.orfviewer

import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

enum class CopyConflictPolicy {
    KEEP_BOTH,
    OVERWRITE,
    SKIP
}

object FileShareHelper {

    fun getInternalDownloadDir(customPath: String = ""): File {
        if (customPath.isNotBlank()) {
            val customDir = File(customPath)
            if (customDir.exists() || customDir.mkdirs()) {
                return customDir
            }
        }
        val pictures = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
        return File(pictures, "ORF Viewer").apply { if (!exists()) mkdirs() }
    }

    fun formatDisplayPath(dir: File): String {
        val internalRoot = Environment.getExternalStorageDirectory().absolutePath
        return dir.absolutePath.removePrefix(internalRoot).ifEmpty { "/" }
    }

    fun isExternalStorageFile(file: File): Boolean {
        val internalRoot = Environment.getExternalStorageDirectory().absolutePath
        return !file.absolutePath.startsWith(internalRoot)
    }

    fun countExistingConflicts(files: List<File>, targetDir: File): Int {
        if (!targetDir.exists()) return 0
        return files.count { source ->
            val target = File(targetDir, source.name)
            target.absolutePath != source.absolutePath && target.exists()
        }
    }

    suspend fun copyFilesToInternalStorage(
        context: Context,
        files: List<File>,
        targetDir: File = getInternalDownloadDir(),
        conflictPolicy: CopyConflictPolicy = CopyConflictPolicy.KEEP_BOTH
    ): List<File> = withContext(Dispatchers.IO) {
        if (!targetDir.exists()) targetDir.mkdirs()
        val copiedSources = mutableListOf<File>()
        val scannedPaths = mutableListOf<String>()
        for (source in files) {
            if (!source.exists() || !source.canRead()) continue
            try {
                var target = File(targetDir, source.name)
                if (target.absolutePath == source.absolutePath) continue
                if (target.exists()) {
                    when (conflictPolicy) {
                        CopyConflictPolicy.SKIP -> continue
                        CopyConflictPolicy.OVERWRITE -> { /* overwrite in place */ }
                        CopyConflictPolicy.KEEP_BOTH -> {
                            val base = source.nameWithoutExtension
                            val ext = source.extension
                            var idx = 2
                            while (target.exists()) {
                                val candidateName = if (ext.isNotEmpty()) "$base ($idx).$ext" else "$base ($idx)"
                                target = File(targetDir, candidateName)
                                idx++
                            }
                        }
                    }
                }
                FileInputStream(source).use { input ->
                    FileOutputStream(target).use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                }
                target.setLastModified(source.lastModified())
                scannedPaths.add(target.absolutePath)
                copiedSources.add(source)
            } catch (_: Exception) {
                // Continue copying remaining files
            }
        }
        if (scannedPaths.isNotEmpty()) {
            MediaScannerConnection.scanFile(context, scannedPaths.toTypedArray(), null, null)
        }
        copiedSources
    }

    fun getUriForFile(context: Context, file: File): Uri {
        val authority = "${context.packageName}.fileprovider"
        return FileProvider.getUriForFile(context, authority, file)
    }

    private fun mimeTypeForFile(file: File): String = when (file.extension.lowercase()) {
        "orf" -> "image/x-olympus-orf"
        "nef", "nrw" -> "image/x-nikon-nef"
        "rw2", "rwl" -> "image/x-panasonic-rw2"
        "arw" -> "image/x-sony-arw"
        "cr2" -> "image/x-canon-cr2"
        "cr3" -> "image/x-canon-cr3"
        "raf" -> "image/x-fuji-raf"
        "pef" -> "image/x-pentax-pef"
        "srw" -> "image/x-samsung-srw"
        "dng" -> "image/x-adobe-dng"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        else -> "image/*"
    }

    fun openWith(context: Context, file: File) {
        val uri = getUriForFile(context, file)
        val mime = mimeTypeForFile(file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, context.getString(R.string.chooser_open_with)))
    }

    fun shareOriginal(context: Context, files: List<File>): Boolean {
        if (files.isEmpty()) return false
        return try {
            if (files.size == 1) {
                val file = files.first()
                val uri = getUriForFile(context, file)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = mimeTypeForFile(file)
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, context.getString(R.string.chooser_share_original)))
            } else {
                val uris = ArrayList(files.map { getUriForFile(context, it) })
                val singleMime = files.map { mimeTypeForFile(it) }.distinct().singleOrNull() ?: "image/*"
                val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = singleMime
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(
                    Intent.createChooser(intent, context.getString(R.string.chooser_share_originals, files.size))
                )
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    suspend fun shareAsJpeg(context: Context, files: List<File>): Boolean {
        if (files.isEmpty()) return false
        val jpegFiles = withContext(Dispatchers.IO) {
            val cacheDir = File(context.cacheDir, "shared_previews").apply {
                mkdirs()
                // Clean up stale cached previews older than 1 hour
                val cutoff = System.currentTimeMillis() - 3_600_000L
                listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
            }
            files.mapNotNull { file ->
                if (RawPreviewExtractor.isRawFile(file)) {
                    RawPreviewExtractor.exportPreviewToCacheJpeg(file, cacheDir)
                } else {
                    file
                }
            }
        }
        if (jpegFiles.isEmpty()) return false

        if (jpegFiles.size == 1) {
            val uri = getUriForFile(context, jpegFiles.first())
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, context.getString(R.string.chooser_share_jpg)))
        } else {
            val uris = ArrayList(jpegFiles.map { getUriForFile(context, it) })
            val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "image/jpeg"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(
                Intent.createChooser(intent, context.getString(R.string.chooser_share_jpgs, jpegFiles.size))
            )
        }
        return true
    }

    fun resolveFileFromIntent(context: Context, intent: Intent?): File? {
        if (intent?.action != Intent.ACTION_VIEW) return null
        val uri = intent.data ?: return null

        if (uri.scheme == "file") {
            return uri.path?.let { File(it) }?.takeIf { it.exists() }
        }

        // Handle common folder/file content URIs from external storage providers
        if (uri.authority == "com.android.externalstorage.documents") {
            val docId = uri.lastPathSegment ?: ""
            val parts = docId.split(":")
            if (parts.size == 2) {
                val base = if (parts[0].equals("primary", ignoreCase = true)) {
                    Environment.getExternalStorageDirectory()
                } else {
                    File("/storage/${parts[0]}")
                }
                val resolved = if (parts[1].isEmpty()) base else File(base, parts[1])
                if (resolved.exists() && resolved.canRead()) return resolved
            }
        }

        // If the intent explicitly targets a folder, don't try to stream-copy it as a file
        if (intent.type == "resource/folder") {
            return uri.path?.let { File(it) }?.takeIf { it.exists() && it.isDirectory }
        }

        // Fallback: copy content URI into cache so OrfPreviewExtractor can read it via RandomAccessFile
        return try {
            var displayName = "external_image.orf"
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            cursor.getString(idx)?.takeIf { it.isNotBlank() }?.let { raw ->
                                val safeName = File(raw).name
                                if (safeName.isNotBlank() && safeName != "." && safeName != "..") {
                                    displayName = safeName
                                }
                            }
                        }
                    }
                }
            val tempDir = File(context.cacheDir, "opened_external").apply { mkdirs() }
            val outFile = File(tempDir, displayName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output)
                }
            } ?: return null
            outFile.takeIf { it.exists() && it.length() > 0 }
        } catch (_: Exception) {
            null
        }
    }
}
