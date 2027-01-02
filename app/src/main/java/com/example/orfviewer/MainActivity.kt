package com.example.orfviewer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as lazyListItems
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private enum class SortOrder(@StringRes val labelRes: Int) {
    NEWEST(R.string.sort_newest),
    OLDEST(R.string.sort_oldest),
    NAME(R.string.sort_name),
    SIZE(R.string.sort_size)
}

private enum class FileTypeFilter(@StringRes val labelRes: Int, val extensions: Set<String>) {
    RAW(R.string.file_type_orf, RawPreviewExtractor.RAW_EXTENSIONS),
    JPEG(R.string.file_type_jpeg, setOf("jpg", "jpeg")),
    PNG_WEBP(R.string.file_type_png_webp, setOf("png", "webp"))
}

class MainActivity : ComponentActivity() {

    private val hasStoragePermission = mutableStateOf(false)
    private val externalOpenedFile = mutableStateOf<File?>(null)
    private val externalOpenedDir = mutableStateOf<File?>(null)
    private val storageRefreshTick = mutableIntStateOf(0)
    private val pendingUsbAttachTick = mutableIntStateOf(0)
    private var storageManager: StorageManager? = null
    private val storageVolumeCallback = object : StorageManager.StorageVolumeCallback() {
        override fun onStateChanged(volume: StorageVolume) {
            if (!volume.isPrimary &&
                (volume.state == Environment.MEDIA_MOUNTED || volume.state == Environment.MEDIA_MOUNTED_READ_ONLY)
            ) {
                pendingUsbAttachTick.intValue++
            }
            storageRefreshTick.intValue++
        }
    }

    private val storageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val isAttach = intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED ||
                intent?.action == Intent.ACTION_MEDIA_MOUNTED
            if (isAttach) {
                pendingUsbAttachTick.intValue++
            } else {
                storageRefreshTick.intValue++
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            pendingUsbAttachTick.intValue++
            return
        }
        val resolved = FileShareHelper.resolveFileFromIntent(this, intent) ?: return
        if (resolved.isDirectory) {
            externalOpenedDir.value = resolved
            externalOpenedFile.value = null
        } else {
            externalOpenedFile.value = resolved
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        hasStoragePermission.value = Environment.isExternalStorageManager()
        handleIncomingIntent(intent)

        val mediaFilter = IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_MOUNTED)
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_REMOVED)
            addAction(Intent.ACTION_MEDIA_EJECT)
            addAction(Intent.ACTION_MEDIA_BAD_REMOVAL)
            addDataScheme("file")
        }
        ContextCompat.registerReceiver(this, storageReceiver, mediaFilter, ContextCompat.RECEIVER_EXPORTED)

        val usbFilter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(this, storageReceiver, usbFilter, ContextCompat.RECEIVER_EXPORTED)

        storageManager = getSystemService(Context.STORAGE_SERVICE) as? StorageManager
        runCatching {
            storageManager?.registerStorageVolumeCallback(mainExecutor, storageVolumeCallback)
        }

        val imageLoader = ImageLoader.Builder(this)
            .components { add(RawFetcher.Factory()) }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "coil_cache"))
                    .maxSizeBytes(150L * 1024L * 1024L)
                    .build()
            }
            .crossfade(true)
            .build()

        setContent {
            var themeConfig by remember { mutableStateOf(ThemePreferences.load(this)) }
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (themeConfig.mode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            val colorScheme = remember(themeConfig, darkTheme) {
                buildAppColorScheme(this, themeConfig, darkTheme)
            }

            val view = LocalView.current
            SideEffect {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }

            MaterialTheme(colorScheme = colorScheme) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val openedExternal = externalOpenedFile.value
                    when {
                        openedExternal != null -> {
                            val siblings = remember(openedExternal) {
                                val parent = openedExternal.parentFile
                                if (parent != null && parent.exists() && parent.canRead() &&
                                    !openedExternal.absolutePath.startsWith(cacheDir.absolutePath)
                                ) {
                                    parent.listFiles().orEmpty()
                                        .filter { isSupportedImage(it) }
                                        .sortedByDescending { it.lastModified() }
                                        .ifEmpty { listOf(openedExternal) }
                                } else {
                                    listOf(openedExternal)
                                }
                            }
                            FullScreenViewer(
                                initialFile = openedExternal,
                                allImages = siblings,
                                imageLoader = imageLoader,
                                saveTargetDir = FileShareHelper.getInternalDownloadDir(themeConfig.saveDirPath),
                                onSaveTargetDirChange = { newDir ->
                                    val updated = themeConfig.copy(saveDirPath = newDir.absolutePath)
                                    themeConfig = updated
                                    ThemePreferences.save(this, updated)
                                },
                                onClose = {
                                    externalOpenedFile.value = null
                                    if (!hasStoragePermission.value) finish()
                                },
                                onFileChanged = {}
                            )
                        }
                        hasStoragePermission.value -> {
                            OrfFileManagerApp(
                                imageLoader = imageLoader,
                                themeConfig = themeConfig,
                                storageRefreshTick = storageRefreshTick.intValue,
                                pendingUsbAttachTick = pendingUsbAttachTick.intValue,
                                onRequestStorageRefresh = { storageRefreshTick.intValue++ },
                                initialExternalDir = externalOpenedDir.value,
                                onExternalDirConsumed = { externalOpenedDir.value = null },
                                onOpenAppDefaults = { openAppDefaultSettings() },
                                onThemeConfigChange = { updated ->
                                    themeConfig = updated
                                    ThemePreferences.save(this, updated)
                                }
                            )
                        }
                        else -> {
                            PermissionScreen(onRequestPermission = { openAllFilesSettings() })
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        hasStoragePermission.value = Environment.isExternalStorageManager()
        storageRefreshTick.intValue++
    }

    override fun onDestroy() {
        super.onDestroy()
        runCatching { storageManager?.unregisterStorageVolumeCallback(storageVolumeCallback) }
        runCatching { unregisterReceiver(storageReceiver) }
    }

    private fun openAppDefaultSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    private fun openAllFilesSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:$packageName")
        )
        try {
            startActivity(intent)
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
    }
}

private val STANDARD_IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")
private val SUPPORTED_EXTENSIONS = RawPreviewExtractor.RAW_EXTENSIONS + STANDARD_IMAGE_EXTENSIONS

private fun isSupportedImage(file: File): Boolean =
    file.isFile && file.extension.lowercase(Locale.ROOT) in SUPPORTED_EXTENSIONS

private data class StorageVolumeInfo(
    val directory: File,
    val label: String,
    val isPrimary: Boolean,
    val isUsb: Boolean,
    val subfolders: List<File> = emptyList()
)

private fun listTopMediaSubfolders(root: File): List<File> {
    return root.listFiles().orEmpty()
        .filter { it.isDirectory && !it.name.startsWith(".") && it.name != "Android" && it.name != "LOST.DIR" }
        .sortedBy { it.name.lowercase(Locale.ROOT) }
        .take(6)
}

private data class FileEntry(
    val file: File,
    val isDirectory: Boolean,
    val name: String,
    val size: Long,
    val lastModified: Long,
    val isRaw: Boolean,
    val badgeText: String
)

private fun getStorageVolumes(context: Context): List<StorageVolumeInfo> {
    val result = mutableListOf<StorageVolumeInfo>()
    val seenPaths = hashSetOf<String>()

    val primaryDir = Environment.getExternalStorageDirectory()
    result.add(
        StorageVolumeInfo(
            directory = primaryDir,
            label = context.getString(R.string.internal_storage),
            isPrimary = true,
            isUsb = false
        )
    )
    seenPaths.add(primaryDir.absolutePath)

    // 1. Android StorageManager (API 30+): detects SD cards and USB-OTG drives reliably
    val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
    sm?.storageVolumes?.forEach { volume ->
        if (volume.isPrimary) return@forEach
        if (volume.state != Environment.MEDIA_MOUNTED &&
            volume.state != Environment.MEDIA_MOUNTED_READ_ONLY
        ) return@forEach

        val dir = volume.directory ?: return@forEach
        if (dir.exists() && dir.canRead() && seenPaths.add(dir.absolutePath)) {
            val rawDesc = volume.getDescription(context)?.trim().orEmpty()
            val isUsb = rawDesc.contains("usb", ignoreCase = true) ||
                rawDesc.contains("otg", ignoreCase = true) ||
                rawDesc.contains("mass", ignoreCase = true)
            val label = rawDesc.ifEmpty {
                context.getString(R.string.usb_storage_numbered, result.size)
            }
            result.add(
                StorageVolumeInfo(
                    directory = dir,
                    label = label,
                    isPrimary = false,
                    isUsb = isUsb,
                    subfolders = listTopMediaSubfolders(dir)
                )
            )
        }
    }

    // 2. Fallback via getExternalFilesDirs
    context.getExternalFilesDirs(null).filterNotNull().forEach { dir ->
        val idx = dir.absolutePath.indexOf("/Android/data")
        if (idx > 0) {
            val root = File(dir.absolutePath.substring(0, idx))
            if (root.exists() && root.canRead() && seenPaths.add(root.absolutePath)) {
                result.add(
                    StorageVolumeInfo(
                        directory = root,
                        label = context.getString(R.string.usb_storage_numbered, result.size),
                        isPrimary = false,
                        isUsb = true,
                        subfolders = listTopMediaSubfolders(root)
                    )
                )
            }
        }
    }

    // 3. Fallback scan of /storage for OTG volumes mounted directly under /storage/<UUID>
    File("/storage").listFiles().orEmpty().forEach { candidate ->
        val name = candidate.name
        if (name == "emulated" || name == "self" || name.startsWith(".")) return@forEach
        if (candidate.isDirectory && candidate.canRead() && seenPaths.add(candidate.absolutePath)) {
            result.add(
                StorageVolumeInfo(
                    directory = candidate,
                    label = context.getString(R.string.usb_storage_numbered, result.size),
                    isPrimary = false,
                    isUsb = true,
                    subfolders = listTopMediaSubfolders(candidate)
                )
            )
        }
    }

    return result
}

private fun formatFileSize(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) String.format(Locale.getDefault(), "%.1f MB", mb)
    else "${bytes / 1024} KB"
}

private fun formatModifiedDate(millis: Long): String {
    return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.getDefault())
        .format(Date(millis))
}

@Composable
private fun PermissionScreen(onRequestPermission: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Default.FolderOpen,
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.permission_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.permission_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onRequestPermission) {
            Text(stringResource(R.string.permission_grant))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OrfFileManagerApp(
    imageLoader: ImageLoader,
    themeConfig: AppThemeConfig,
    storageRefreshTick: Int,
    pendingUsbAttachTick: Int,
    onRequestStorageRefresh: () -> Unit,
    initialExternalDir: File?,
    onExternalDirConsumed: () -> Unit,
    onOpenAppDefaults: () -> Unit,
    onThemeConfigChange: (AppThemeConfig) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val internalRoot = remember { Environment.getExternalStorageDirectory() }
    var storageVolumes by remember {
        mutableStateOf(
            listOf(
                StorageVolumeInfo(
                    directory = internalRoot,
                    label = context.getString(R.string.internal_storage),
                    isPrimary = true,
                    isUsb = false
                )
            )
        )
    }
    var isWaitingForUsb by remember { mutableStateOf(false) }
    val storageRoots = remember(storageVolumes) { storageVolumes.map { it.directory } }
    var currentDir by remember {
        mutableStateOf(
            initialExternalDir
                ?: File(internalRoot, "DCIM").takeIf { it.exists() }
                ?: internalRoot
        )
    }

    // Standard refresh (onResume, unmount, manual refresh)
    LaunchedEffect(storageRefreshTick) {
        val loadedVolumes = withContext(Dispatchers.IO) { getStorageVolumes(context) }
        storageVolumes = loadedVolumes
        val currentStillReadable = withContext(Dispatchers.IO) {
            currentDir.exists() && currentDir.canRead()
        }
        if (!currentStillReadable) {
            currentDir = internalRoot
        }
    }

    // Dedicated non-cancelling watcher when a USB device was just attached
    LaunchedEffect(pendingUsbAttachTick) {
        if (pendingUsbAttachTick <= 0) return@LaunchedEffect
        isWaitingForUsb = true
        try {
            repeat(35) { // up to ~14 seconds for large exFAT SD cards
                val loadedVolumes = withContext(Dispatchers.IO) { getStorageVolumes(context) }
                storageVolumes = loadedVolumes
                val externalVol = loadedVolumes.firstOrNull { !it.isPrimary }
                if (externalVol != null) {
                    currentDir = externalVol.directory
                    return@LaunchedEffect
                }
                delay(400L)
            }
        } finally {
            isWaitingForUsb = false
        }
    }

    LaunchedEffect(initialExternalDir) {
        if (initialExternalDir != null) {
            currentDir = initialExternalDir
            onExternalDirConsumed()
        }
    }
    var refreshTrigger by remember { mutableIntStateOf(0) }
    var selectedImage by remember { mutableStateOf<File?>(null) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showFilterSheet by remember { mutableStateOf(false) }

    var enabledTypes by remember { mutableStateOf(FileTypeFilter.entries.toSet()) }
    var sortOrder by remember { mutableStateOf(SortOrder.NEWEST) }
    var selectedPaths by remember { mutableStateOf(setOf<String>()) }
    var showBatchDeleteDialog by remember { mutableStateOf(false) }
    var showBatchShareSheet by remember { mutableStateOf(false) }
    var showBatchSaveSheet by remember { mutableStateOf(false) }
    var showFolderPicker by remember { mutableStateOf(false) }
    var pendingBatchAction by remember { mutableStateOf<String?>(null) } // "copy" or "jpg"
    var pendingBatchConflict by remember { mutableStateOf<Triple<List<File>, File, Int>?>(null) }
    var copiedSourcesToConfirmDelete by remember { mutableStateOf<Pair<List<File>, String>?>(null) }

    fun executeBatchCopy(filesToCopy: List<File>, chosenDir: File, policy: CopyConflictPolicy) {
        val chosenLabel = FileShareHelper.formatDisplayPath(chosenDir)
        scope.launch {
            Toast.makeText(
                context,
                context.getString(R.string.toast_copying_count, filesToCopy.size, chosenLabel),
                Toast.LENGTH_SHORT
            ).show()
            val copiedSources = FileShareHelper.copyFilesToInternalStorage(context, filesToCopy, chosenDir, policy)
            selectedPaths = emptySet()
            if (copiedSources.isNotEmpty()) {
                copiedSourcesToConfirmDelete = copiedSources to chosenLabel
            } else if (policy == CopyConflictPolicy.SKIP) {
                Toast.makeText(context, context.getString(R.string.toast_all_skipped), Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, context.getString(R.string.toast_copy_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    val saveTargetDir = remember(themeConfig.saveDirPath) {
        FileShareHelper.getInternalDownloadDir(themeConfig.saveDirPath)
    }
    val saveTargetLabel = remember(saveTargetDir) {
        FileShareHelper.formatDisplayPath(saveTargetDir)
    }

    val activeExtensions = remember(enabledTypes) {
        enabledTypes.flatMap { it.extensions }.toSet()
    }
    val hasActiveFilter = enabledTypes.size != FileTypeFilter.entries.size || sortOrder != SortOrder.NEWEST

    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()

    LaunchedEffect(currentDir) {
        selectedPaths = emptySet()
        listState.scrollToItem(0)
        gridState.scrollToItem(0)
    }

    var items by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var isLoadingDir by remember { mutableStateOf(false) }

    LaunchedEffect(currentDir, refreshTrigger, activeExtensions, sortOrder) {
        isLoadingDir = true
        items = withContext(Dispatchers.IO) {
            val all = currentDir.listFiles().orEmpty()
            val folders = ArrayList<FileEntry>()
            val images = ArrayList<FileEntry>()
            for (f in all) {
                val name = f.name
                if (f.isDirectory) {
                    if (!name.startsWith(".")) {
                        folders.add(
                            FileEntry(
                                file = f,
                                isDirectory = true,
                                name = name,
                                size = 0L,
                                lastModified = 0L,
                                isRaw = false,
                                badgeText = ""
                            )
                        )
                    }
                } else {
                    val ext = f.extension.lowercase(Locale.ROOT)
                    if (ext in activeExtensions) {
                        val isRaw = ext in RawPreviewExtractor.RAW_EXTENSIONS
                        images.add(
                            FileEntry(
                                file = f,
                                isDirectory = false,
                                name = name,
                                size = f.length(),
                                lastModified = f.lastModified(),
                                isRaw = isRaw,
                                badgeText = if (isRaw) ext.uppercase(Locale.ROOT) else ""
                            )
                        )
                    }
                }
            }
            folders.sortBy { it.name.lowercase(Locale.ROOT) }
            when (sortOrder) {
                SortOrder.NEWEST -> images.sortByDescending { it.lastModified }
                SortOrder.OLDEST -> images.sortBy { it.lastModified }
                SortOrder.NAME -> images.sortBy { it.name.lowercase(Locale.ROOT) }
                SortOrder.SIZE -> images.sortByDescending { it.size }
            }
            folders + images
        }
        isLoadingDir = false
    }

    val imageEntries = remember(items) { items.filter { !it.isDirectory } }
    val imageList = remember(imageEntries) { imageEntries.map { it.file } }
    val selectedEntries = remember(selectedPaths, imageEntries) {
        imageEntries.filter { it.file.absolutePath in selectedPaths }
    }
    val selectedFiles = remember(selectedEntries) { selectedEntries.map { it.file } }
    val isSelectionMode = selectedPaths.isNotEmpty()
    val canGoUp = currentDir.parentFile != null && storageRoots.none { it.absolutePath == currentDir.absolutePath }

    BackHandler(enabled = drawerState.isOpen || selectedImage != null || isSelectionMode || canGoUp) {
        when {
            drawerState.isOpen -> scope.launch { drawerState.close() }
            selectedImage != null -> selectedImage = null
            isSelectionMode -> selectedPaths = emptySet()
            canGoUp -> currentDir = currentDir.parentFile ?: internalRoot
        }
    }

    if (selectedImage != null) {
        FullScreenViewer(
            initialFile = selectedImage!!,
            allImages = imageList,
            imageLoader = imageLoader,
            saveTargetDir = saveTargetDir,
            onSaveTargetDirChange = { newDir ->
                onThemeConfigChange(themeConfig.copy(saveDirPath = newDir.absolutePath))
            },
            onClose = { selectedImage = null },
            onFileChanged = { refreshTrigger++ }
        )
        return
    }

    val activeRootVolume = storageVolumes.firstOrNull { it.directory.absolutePath == currentDir.absolutePath }
    val dirTitle = when {
        activeRootVolume != null && activeRootVolume.isPrimary -> stringResource(R.string.all_files)
        activeRootVolume != null -> activeRootVolume.label
        else -> currentDir.name.ifEmpty { stringResource(R.string.all_files) }
    }
    val folderCount = remember(items) { items.count { it.isDirectory } }
    val imageCount = imageList.size
    val dirSubtitle = buildList {
        if (folderCount > 0) {
            add(
                if (folderCount == 1) stringResource(R.string.count_folder_one)
                else stringResource(R.string.count_folder_many, folderCount)
            )
        }
        if (imageCount > 0) {
            val onlyRaw = enabledTypes == setOf(FileTypeFilter.RAW)
            add(
                when {
                    onlyRaw -> stringResource(R.string.count_orf, imageCount)
                    imageCount == 1 -> stringResource(R.string.count_image_one)
                    else -> stringResource(R.string.count_image_many, imageCount)
                }
            )
        }
    }.joinToString(" • ").ifEmpty {
        if (enabledTypes.size < FileTypeFilter.entries.size) stringResource(R.string.no_matching_files)
        else stringResource(R.string.empty_folder)
    }
    val breadcrumbs = remember(currentDir, storageVolumes) {
        val activeVol = storageVolumes.firstOrNull { vol ->
            currentDir.absolutePath == vol.directory.absolutePath ||
                currentDir.absolutePath.startsWith(vol.directory.absolutePath + File.separator)
        } ?: storageVolumes.first()
        val chain = mutableListOf(activeVol.label to activeVol.directory)
        if (currentDir.absolutePath != activeVol.directory.absolutePath) {
            val rel = currentDir.absolutePath
                .removePrefix(activeVol.directory.absolutePath)
                .trimStart(File.separatorChar)
            var acc = activeVol.directory
            for (segment in rel.split(File.separatorChar).filter { it.isNotEmpty() }) {
                acc = File(acc, segment)
                chain.add(segment to acc)
            }
        }
        chain
    }

    if (showBatchDeleteDialog) {
        val totalSize = selectedEntries.sumOf { it.size }
        AlertDialog(
            onDismissRequest = { showBatchDeleteDialog = false },
            title = { Text(stringResource(R.string.delete_batch_title, selectedFiles.size)) },
            text = {
                Text(stringResource(R.string.delete_batch_message, selectedFiles.size, formatFileSize(totalSize)))
            },
            confirmButton = {
                TextButton(onClick = {
                    showBatchDeleteDialog = false
                    var deleted = 0
                    selectedFiles.forEach { if (it.delete()) deleted++ }
                    selectedPaths = emptySet()
                    refreshTrigger++
                    Toast.makeText(
                        context,
                        context.getString(R.string.toast_deleted_count, deleted),
                        Toast.LENGTH_SHORT
                    ).show()
                }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    val externalVolumes = remember(storageVolumes) { storageVolumes.filter { !it.isPrimary } }
    val quickInternalDirs = remember(internalRoot) {
        listOf("DCIM", "Pictures", "Download")
            .map { name -> name to File(internalRoot, name) }
            .filter { (_, dir) -> dir.exists() }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = !isSelectionMode,
        drawerContent = {
            ModalDrawerSheet(modifier = Modifier.widthIn(max = 300.dp)) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp)
                )

                Text(
                    text = stringResource(R.string.drawer_section_internal),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp)
                )

                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.internal_storage_full)) },
                    selected = currentDir.absolutePath == internalRoot.absolutePath,
                    onClick = {
                        currentDir = internalRoot
                        scope.launch { drawerState.close() }
                    },
                    icon = { Icon(Icons.Default.PhoneAndroid, contentDescription = null) },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                )

                quickInternalDirs.forEach { (name, dir) ->
                    NavigationDrawerItem(
                        label = {
                            Text(
                                text = name,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        selected = currentDir.absolutePath == dir.absolutePath,
                        onClick = {
                            currentDir = dir
                            scope.launch { drawerState.close() }
                        },
                        icon = {
                            Icon(
                                imageVector = Icons.Default.Folder,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        modifier = Modifier.padding(start = 28.dp, end = 12.dp)
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp, horizontal = 16.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 24.dp, end = 12.dp, top = 2.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.drawer_section_external),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    IconButton(
                        onClick = onRequestStorageRefresh,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.action_refresh_storage),
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (externalVolumes.isEmpty()) {
                    Text(
                        text = stringResource(R.string.drawer_no_external),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
                    )
                } else {
                    externalVolumes.forEach { vol ->
                        val isRootSelected = currentDir.absolutePath == vol.directory.absolutePath
                        NavigationDrawerItem(
                            label = {
                                Text(
                                    text = vol.label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            selected = isRootSelected,
                            onClick = {
                                currentDir = vol.directory
                                scope.launch { drawerState.close() }
                            },
                            icon = {
                                Icon(
                                    imageVector = if (vol.isUsb) Icons.Default.Usb else Icons.Default.SdStorage,
                                    contentDescription = null
                                )
                            },
                            modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                        )
                        vol.subfolders.forEach { subDir ->
                            NavigationDrawerItem(
                                label = {
                                    Text(
                                        text = subDir.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                selected = currentDir.absolutePath == subDir.absolutePath,
                                onClick = {
                                    currentDir = subDir
                                    scope.launch { drawerState.close() }
                                },
                                icon = {
                                    Icon(
                                        imageVector = Icons.Default.Folder,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                modifier = Modifier.padding(start = 28.dp, end = 12.dp)
                            )
                        }
                    }
                }
            }
        }
    ) {
        Scaffold(
            topBar = {
                if (isSelectionMode) {
                    TopAppBar(
                        title = {
                            Text(
                                text = stringResource(R.string.selected_count, selectedFiles.size),
                                fontWeight = FontWeight.SemiBold
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = { selectedPaths = emptySet() }) {
                                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_exit_selection))
                            }
                        },
                        actions = {
                            IconButton(onClick = {
                                selectedPaths = if (selectedPaths.size == imageList.size) {
                                    emptySet()
                                } else {
                                    imageList.map { it.absolutePath }.toSet()
                                }
                            }) {
                                Icon(Icons.Default.SelectAll, contentDescription = stringResource(R.string.action_select_all))
                            }
                            IconButton(onClick = {
                                if (selectedEntries.any { it.isRaw }) {
                                    showBatchShareSheet = true
                                } else {
                                    FileShareHelper.shareOriginal(context, selectedFiles)
                                }
                            }) {
                                Icon(Icons.Default.Share, contentDescription = stringResource(R.string.action_share))
                            }
                            val isExternalDir = !currentDir.absolutePath.startsWith(internalRoot.absolutePath)
                            if (isExternalDir || selectedEntries.any { it.isRaw }) {
                                IconButton(onClick = {
                                    if (isExternalDir) {
                                        showBatchSaveSheet = true
                                    } else {
                                        val raws = selectedEntries.filter { it.isRaw }.map { it.file }
                                        scope.launch {
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.toast_exporting_count, raws.size),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            val exported = withContext(Dispatchers.IO) {
                                                raws.count { RawPreviewExtractor.exportPreviewToJpeg(context, it, saveTargetDir) != null }
                                            }
                                            selectedPaths = emptySet()
                                            refreshTrigger++
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.toast_exported_count, exported),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                }) {
                                    Icon(
                                        Icons.Default.Download,
                                        contentDescription = if (isExternalDir) stringResource(R.string.action_save_to_device)
                                        else stringResource(R.string.action_export_jpg)
                                    )
                                }
                            }
                            IconButton(onClick = { showBatchDeleteDialog = true }) {
                                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.action_delete))
                            }
                        }
                    )
                } else {
                    TopAppBar(
                        title = {
                            Column {
                                Text(
                                    text = dirTitle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = dirSubtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        },
                        navigationIcon = {
                            IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                Icon(Icons.Default.Menu, contentDescription = stringResource(R.string.action_open_drawer))
                            }
                        },
                        actions = {
                            IconButton(onClick = {
                                val nextMode = if (themeConfig.viewMode == ViewMode.GRID) ViewMode.LIST else ViewMode.GRID
                                onThemeConfigChange(themeConfig.copy(viewMode = nextMode))
                            }) {
                                Icon(
                                    imageVector = if (themeConfig.viewMode == ViewMode.GRID)
                                        Icons.AutoMirrored.Filled.ViewList
                                    else Icons.Default.GridView,
                                    contentDescription = if (themeConfig.viewMode == ViewMode.GRID)
                                        stringResource(R.string.action_switch_to_list)
                                    else stringResource(R.string.action_switch_to_grid)
                                )
                            }
                            IconButton(onClick = { showFilterSheet = true }) {
                                Icon(
                                    imageVector = Icons.Default.Tune,
                                    contentDescription = stringResource(R.string.action_filter_sort),
                                    tint = if (hasActiveFilter) MaterialTheme.colorScheme.primary
                                    else LocalContentColor.current
                                )
                            }
                            IconButton(onClick = { showSettingsSheet = true }) {
                                Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.action_settings))
                            }
                        }
                    )
                }
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                BreadcrumbBar(
                    breadcrumbs = breadcrumbs,
                    onNavigate = { target -> currentDir = target }
                )

                if (isWaitingForUsb) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = stringResource(R.string.usb_mounting_banner),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }

                if (isLoadingDir) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp)
                    )
                }

                if (items.isEmpty() && !isLoadingDir) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = if (enabledTypes.size < FileTypeFilter.entries.size)
                                stringResource(R.string.empty_filtered_hint)
                            else stringResource(R.string.empty_dir_hint),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else if (themeConfig.viewMode == ViewMode.LIST) {
                    val haptics = LocalHapticFeedback.current
                    val density = LocalDensity.current
                    val latestItems by rememberUpdatedState(items)
                    val latestSelected by rememberUpdatedState(selectedPaths)
                    var autoScrollSpeed by remember { mutableFloatStateOf(0f) }
                    var suppressClickUntil by remember { mutableLongStateOf(0L) }

                    LaunchedEffect(autoScrollSpeed) {
                        while (autoScrollSpeed != 0f) {
                            listState.scrollBy(autoScrollSpeed)
                            delay(16L)
                        }
                    }

                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(Unit) {
                                    var dragStartIdx: Int? = null
                                    var dragSelectMode = true
                                    var initialSelection = emptySet<String>()
                                    val edgeThresholdPx = with(density) { 64.dp.toPx() }

                                    fun findListIndex(pos: Offset): Int? {
                                        return listState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
                                            pos.y >= info.offset && pos.y <= info.offset + info.size
                                        }?.index
                                    }

                                    detectDragGesturesAfterLongPress(
                                        onDragStart = { pos ->
                                            val idx = findListIndex(pos) ?: return@detectDragGesturesAfterLongPress
                                            val entry = latestItems.getOrNull(idx) ?: return@detectDragGesturesAfterLongPress
                                            if (entry.isDirectory) return@detectDragGesturesAfterLongPress
                                            suppressClickUntil = SystemClock.uptimeMillis() + 400L
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            dragStartIdx = idx
                                            initialSelection = latestSelected
                                            dragSelectMode = entry.file.absolutePath !in initialSelection
                                            selectedPaths = if (dragSelectMode) {
                                                initialSelection + entry.file.absolutePath
                                            } else {
                                                initialSelection - entry.file.absolutePath
                                            }
                                        },
                                        onDragEnd = {
                                            suppressClickUntil = SystemClock.uptimeMillis() + 300L
                                            dragStartIdx = null
                                            autoScrollSpeed = 0f
                                        },
                                        onDragCancel = {
                                            suppressClickUntil = SystemClock.uptimeMillis() + 300L
                                            dragStartIdx = null
                                            autoScrollSpeed = 0f
                                        },
                                        onDrag = { change, _ ->
                                            val startIdx = dragStartIdx ?: return@detectDragGesturesAfterLongPress
                                            change.consume()
                                            val y = change.position.y
                                            val viewportH = size.height.toFloat()
                                            autoScrollSpeed = when {
                                                y > viewportH - edgeThresholdPx -> 22f
                                                y < edgeThresholdPx -> -22f
                                                else -> 0f
                                            }
                                            val currentIdx = findListIndex(change.position) ?: return@detectDragGesturesAfterLongPress
                                            val range = minOf(startIdx, currentIdx)..maxOf(startIdx, currentIdx)
                                            val rangePaths = range.mapNotNull { i ->
                                                latestItems.getOrNull(i)?.takeIf { !it.isDirectory }?.file?.absolutePath
                                            }.toSet()
                                            selectedPaths = if (dragSelectMode) {
                                                initialSelection + rangePaths
                                            } else {
                                                initialSelection - rangePaths
                                            }
                                        }
                                    )
                                }
                        ) {
                            lazyListItems(items, key = { it.file.absolutePath }) { entry ->
                                if (entry.isDirectory) {
                                    FolderListRow(
                                        folder = entry.file,
                                        onClick = { if (!isSelectionMode) currentDir = entry.file }
                                    )
                                } else {
                                    val isSelected = entry.file.absolutePath in selectedPaths
                                    ImageListRow(
                                        entry = entry,
                                        imageLoader = imageLoader,
                                        isSelectionMode = isSelectionMode,
                                        isSelected = isSelected,
                                        onClick = {
                                            if (SystemClock.uptimeMillis() < suppressClickUntil) return@ImageListRow
                                            if (isSelectionMode) {
                                                selectedPaths = if (isSelected) {
                                                    selectedPaths - entry.file.absolutePath
                                                } else {
                                                    selectedPaths + entry.file.absolutePath
                                                }
                                            } else {
                                                selectedImage = entry.file
                                            }
                                        }
                                    )
                                }
                            }
                        }
                        FastScrollOverlay(
                            totalItems = items.size,
                            firstVisibleIndex = listState.firstVisibleItemIndex,
                            visibleItemCount = listState.layoutInfo.visibleItemsInfo.size,
                            isScrolling = listState.isScrollInProgress,
                            onScrollToIndex = { idx -> scope.launch { listState.scrollToItem(idx) } },
                            modifier = Modifier.align(Alignment.CenterEnd)
                        )
                    }
                } else {
                    val haptics = LocalHapticFeedback.current
                    val density = LocalDensity.current
                    val latestItems by rememberUpdatedState(items)
                    val latestSelected by rememberUpdatedState(selectedPaths)
                    var autoScrollSpeed by remember { mutableFloatStateOf(0f) }
                    var suppressClickUntil by remember { mutableLongStateOf(0L) }

                    LaunchedEffect(autoScrollSpeed) {
                        while (autoScrollSpeed != 0f) {
                            gridState.scrollBy(autoScrollSpeed)
                            delay(16L)
                        }
                    }

                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyVerticalGrid(
                            state = gridState,
                            columns = GridCells.Adaptive(minSize = 115.dp),
                            contentPadding = PaddingValues(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(Unit) {
                                    var dragStartIdx: Int? = null
                                    var dragSelectMode = true
                                    var initialSelection = emptySet<String>()
                                    val edgeThresholdPx = with(density) { 64.dp.toPx() }

                                    fun findGridIndex(pos: Offset): Int? {
                                        return gridState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
                                            pos.x >= info.offset.x &&
                                                pos.x <= info.offset.x + info.size.width &&
                                                pos.y >= info.offset.y &&
                                                pos.y <= info.offset.y + info.size.height
                                        }?.index
                                    }

                                    detectDragGesturesAfterLongPress(
                                        onDragStart = { pos ->
                                            val idx = findGridIndex(pos) ?: return@detectDragGesturesAfterLongPress
                                            val entry = latestItems.getOrNull(idx) ?: return@detectDragGesturesAfterLongPress
                                            if (entry.isDirectory) return@detectDragGesturesAfterLongPress
                                            suppressClickUntil = SystemClock.uptimeMillis() + 400L
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            dragStartIdx = idx
                                            initialSelection = latestSelected
                                            dragSelectMode = entry.file.absolutePath !in initialSelection
                                            selectedPaths = if (dragSelectMode) {
                                                initialSelection + entry.file.absolutePath
                                            } else {
                                                initialSelection - entry.file.absolutePath
                                            }
                                        },
                                        onDragEnd = {
                                            suppressClickUntil = SystemClock.uptimeMillis() + 300L
                                            dragStartIdx = null
                                            autoScrollSpeed = 0f
                                        },
                                        onDragCancel = {
                                            suppressClickUntil = SystemClock.uptimeMillis() + 300L
                                            dragStartIdx = null
                                            autoScrollSpeed = 0f
                                        },
                                        onDrag = { change, _ ->
                                            val startIdx = dragStartIdx ?: return@detectDragGesturesAfterLongPress
                                            change.consume()
                                            val y = change.position.y
                                            val viewportH = size.height.toFloat()
                                            autoScrollSpeed = when {
                                                y > viewportH - edgeThresholdPx -> 22f
                                                y < edgeThresholdPx -> -22f
                                                else -> 0f
                                            }
                                            val currentIdx = findGridIndex(change.position) ?: return@detectDragGesturesAfterLongPress
                                            val range = minOf(startIdx, currentIdx)..maxOf(startIdx, currentIdx)
                                            val rangePaths = range.mapNotNull { i ->
                                                latestItems.getOrNull(i)?.takeIf { !it.isDirectory }?.file?.absolutePath
                                            }.toSet()
                                            selectedPaths = if (dragSelectMode) {
                                                initialSelection + rangePaths
                                            } else {
                                                initialSelection - rangePaths
                                            }
                                        }
                                    )
                                }
                        ) {
                            items(items, key = { it.file.absolutePath }) { entry ->
                                if (entry.isDirectory) {
                                    FolderTile(
                                        folder = entry.file,
                                        onClick = {
                                            if (!isSelectionMode) currentDir = entry.file
                                        }
                                    )
                                } else {
                                    val isSelected = entry.file.absolutePath in selectedPaths
                                    ImageTile(
                                        entry = entry,
                                        imageLoader = imageLoader,
                                        isSelectionMode = isSelectionMode,
                                        isSelected = isSelected,
                                        onClick = {
                                            if (SystemClock.uptimeMillis() < suppressClickUntil) return@ImageTile
                                            if (isSelectionMode) {
                                                selectedPaths = if (isSelected) {
                                                    selectedPaths - entry.file.absolutePath
                                                } else {
                                                    selectedPaths + entry.file.absolutePath
                                                }
                                            } else {
                                                selectedImage = entry.file
                                            }
                                        }
                                    )
                                }
                            }
                        }
                        FastScrollOverlay(
                            totalItems = items.size,
                            firstVisibleIndex = gridState.firstVisibleItemIndex,
                            visibleItemCount = gridState.layoutInfo.visibleItemsInfo.size,
                            isScrolling = gridState.isScrollInProgress,
                            onScrollToIndex = { idx -> scope.launch { gridState.scrollToItem(idx) } },
                            modifier = Modifier.align(Alignment.CenterEnd)
                        )
                    }
                }
            }
        }
    }

    if (showFilterSheet) {
        FilterSortSheet(
            enabledTypes = enabledTypes,
            sortOrder = sortOrder,
            onEnabledTypesChange = { enabledTypes = it },
            onSortOrderChange = { sortOrder = it },
            onDismiss = { showFilterSheet = false }
        )
    }

    if (showSettingsSheet) {
        ThemeSettingsSheet(
            config = themeConfig,
            saveTargetLabel = saveTargetLabel,
            onChangeSaveTarget = { showFolderPicker = true },
            onConfigChange = onThemeConfigChange,
            onOpenAppDefaults = onOpenAppDefaults,
            onDismiss = { showSettingsSheet = false }
        )
    }

    if (showBatchSaveSheet) {
        SaveOptionsSheet(
            hasOrf = selectedEntries.any { it.isRaw },
            targetFolderLabel = saveTargetLabel,
            onChangeTargetFolder = { showFolderPicker = true },
            onSaveOriginal = {
                showBatchSaveSheet = false
                pendingBatchAction = "copy"
                showFolderPicker = true
            },
            onExportJpg = {
                showBatchSaveSheet = false
                pendingBatchAction = "jpg"
                showFolderPicker = true
            },
            onDismiss = { showBatchSaveSheet = false }
        )
    }

    if (showFolderPicker) {
        FolderPickerDialog(
            initialDir = saveTargetDir,
            onSelect = { chosenDir ->
                onThemeConfigChange(themeConfig.copy(saveDirPath = chosenDir.absolutePath))
                showFolderPicker = false
                val chosenLabel = FileShareHelper.formatDisplayPath(chosenDir)
                val action = pendingBatchAction
                pendingBatchAction = null
                if (action == "copy") {
                    val filesToCopy = selectedFiles
                    scope.launch {
                        val conflicts = withContext(Dispatchers.IO) {
                            FileShareHelper.countExistingConflicts(filesToCopy, chosenDir)
                        }
                        if (conflicts > 0) {
                            pendingBatchConflict = Triple(filesToCopy, chosenDir, conflicts)
                        } else {
                            executeBatchCopy(filesToCopy, chosenDir, CopyConflictPolicy.KEEP_BOTH)
                        }
                    }
                } else if (action == "jpg") {
                    val raws = selectedEntries.filter { it.isRaw }.map { it.file }
                    scope.launch {
                        Toast.makeText(
                            context,
                            context.getString(R.string.toast_exporting_count, raws.size),
                            Toast.LENGTH_SHORT
                        ).show()
                        val exported = withContext(Dispatchers.IO) {
                            raws.count { RawPreviewExtractor.exportPreviewToJpeg(context, it, chosenDir) != null }
                        }
                        selectedPaths = emptySet()
                        refreshTrigger++
                        Toast.makeText(
                            context,
                            context.getString(R.string.toast_exported_count, exported),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            },
            onDismiss = {
                pendingBatchAction = null
                showFolderPicker = false
            }
        )
    }

    pendingBatchConflict?.let { (filesToCopy, targetDir, conflictCount) ->
        CopyConflictDialog(
            conflictCount = conflictCount,
            targetFolderLabel = FileShareHelper.formatDisplayPath(targetDir),
            onPolicySelected = { policy ->
                pendingBatchConflict = null
                executeBatchCopy(filesToCopy, targetDir, policy)
            },
            onDismiss = { pendingBatchConflict = null }
        )
    }

    copiedSourcesToConfirmDelete?.let { (sources, targetLabel) ->
        AlertDialog(
            onDismissRequest = { copiedSourcesToConfirmDelete = null },
            title = { Text(stringResource(R.string.delete_source_after_copy_title)) },
            text = {
                Text(stringResource(R.string.delete_source_after_copy_message, sources.size, targetLabel))
            },
            confirmButton = {
                TextButton(onClick = {
                    copiedSourcesToConfirmDelete = null
                    scope.launch {
                        val deleted = withContext(Dispatchers.IO) {
                            sources.count { it.delete() }
                        }
                        refreshTrigger++
                        Toast.makeText(
                            context,
                            context.getString(R.string.toast_deleted_count, deleted),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { copiedSourcesToConfirmDelete = null }) {
                    Text(stringResource(R.string.action_keep))
                }
            }
        )
    }

    if (showBatchShareSheet) {
        ShareOptionsSheet(
            fileCount = selectedFiles.size,
            hasOrf = selectedEntries.any { it.isRaw },
            onShareJpeg = {
                showBatchShareSheet = false
                scope.launch {
                    Toast.makeText(context, context.getString(R.string.toast_preparing_jpg), Toast.LENGTH_SHORT).show()
                    val ok = FileShareHelper.shareAsJpeg(context, selectedFiles)
                    if (!ok) {
                        Toast.makeText(context, context.getString(R.string.toast_share_failed), Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onShareOriginal = {
                showBatchShareSheet = false
                if (!FileShareHelper.shareOriginal(context, selectedFiles)) {
                    Toast.makeText(context, context.getString(R.string.toast_share_failed), Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { showBatchShareSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterSortSheet(
    enabledTypes: Set<FileTypeFilter>,
    sortOrder: SortOrder,
    onEnabledTypesChange: (Set<FileTypeFilter>) -> Unit,
    onSortOrderChange: (SortOrder) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.filter_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { onEnabledTypesChange(setOf(FileTypeFilter.RAW)) }) {
                        Text(stringResource(R.string.filter_orf_only))
                    }
                    TextButton(onClick = {
                        onEnabledTypesChange(FileTypeFilter.entries.toSet())
                        onSortOrderChange(SortOrder.NEWEST)
                    }) {
                        Text(stringResource(R.string.filter_all))
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.filter_file_types),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
                FileTypeFilter.entries.forEach { type ->
                    val checked = type in enabledTypes
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                val next = if (checked) enabledTypes - type else enabledTypes + type
                                if (next.isNotEmpty()) onEnabledTypesChange(next)
                            }
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { isChecked ->
                                val next = if (isChecked) enabledTypes + type else enabledTypes - type
                                if (next.isNotEmpty()) onEnabledTypesChange(next)
                            }
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(type.labelRes),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }
            }

            HorizontalDivider()

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.filter_sort_order),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
                SortOrder.entries.forEach { order ->
                    val selected = sortOrder == order
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSortOrderChange(order) }
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = { onSortOrderChange(order) }
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(order.labelRes),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ThemeSettingsSheet(
    config: AppThemeConfig,
    saveTargetLabel: String,
    onChangeSaveTarget: () -> Unit,
    onConfigChange: (AppThemeConfig) -> Unit,
    onOpenAppDefaults: () -> Unit,
    onDismiss: () -> Unit
) {
    val availablePalettes = remember {
        AccentPalette.entries.filter {
            it != AccentPalette.DYNAMIC || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.settings_appearance),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = config.mode == mode,
                            onClick = { onConfigChange(config.copy(mode = mode)) },
                            label = { Text(stringResource(mode.labelRes)) }
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.settings_accent),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    availablePalettes.forEach { palette ->
                        val selected = config.accent == palette
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant
                                )
                                .border(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable { onConfigChange(config.copy(accent = palette)) }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(palette.swatchColor),
                                contentAlignment = Alignment.Center
                            ) {
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                            }
                            Text(
                                text = stringResource(palette.labelRes),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            if (config.mode != ThemeMode.LIGHT) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.settings_dark_bg),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DarkBackgroundStyle.entries.forEach { style ->
                            FilterChip(
                                selected = config.darkBg == style,
                                onClick = { onConfigChange(config.copy(darkBg = style)) },
                                label = { Text(stringResource(style.labelRes)) }
                            )
                        }
                    }
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.save_target_folder_label),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = saveTargetLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(onClick = onChangeSaveTarget) {
                    Text(stringResource(R.string.action_change))
                }
            }

            HorizontalDivider()

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.settings_default_app_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = stringResource(R.string.settings_default_app_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onOpenAppDefaults()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_open_defaults))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SaveOptionsSheet(
    hasOrf: Boolean,
    targetFolderLabel: String,
    onChangeTargetFolder: () -> Unit,
    onSaveOriginal: () -> Unit,
    onExportJpg: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = stringResource(R.string.save_sheet_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
                    .clickable(onClick = onChangeTargetFolder)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Folder,
                    contentDescription = null,
                    tint = Color(0xFFFFCA28),
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.save_target_folder_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = targetFolderLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(onClick = onChangeTargetFolder) {
                    Text(stringResource(R.string.action_change))
                }
            }
            SheetActionRow(
                icon = Icons.Default.Download,
                title = stringResource(R.string.save_original_title),
                subtitle = stringResource(R.string.save_original_subtitle, targetFolderLabel),
                onClick = onSaveOriginal
            )
            if (hasOrf) {
                SheetActionRow(
                    icon = Icons.Default.Image,
                    title = stringResource(R.string.save_jpg_title),
                    subtitle = stringResource(R.string.save_jpg_subtitle),
                    onClick = onExportJpg
                )
            }
        }
    }
}

@Composable
private fun CopyConflictDialog(
    conflictCount: Int,
    targetFolderLabel: String,
    onPolicySelected: (CopyConflictPolicy) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (conflictCount == 1) stringResource(R.string.conflict_title_one)
                else stringResource(R.string.conflict_title_many, conflictCount)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.conflict_message, targetFolderLabel),
                    style = MaterialTheme.typography.bodyMedium
                )
                Button(
                    onClick = { onPolicySelected(CopyConflictPolicy.KEEP_BOTH) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.conflict_keep_both))
                }
                OutlinedButton(
                    onClick = { onPolicySelected(CopyConflictPolicy.OVERWRITE) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.conflict_overwrite))
                }
                OutlinedButton(
                    onClick = { onPolicySelected(CopyConflictPolicy.SKIP) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.conflict_skip))
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
private fun FolderPickerDialog(
    initialDir: File,
    onSelect: (File) -> Unit,
    onDismiss: () -> Unit
) {
    val internalRoot = remember { Environment.getExternalStorageDirectory() }
    var browseDir by remember {
        mutableStateOf(
            if (initialDir.exists() && initialDir.isDirectory && initialDir.absolutePath.startsWith(internalRoot.absolutePath)) {
                initialDir
            } else {
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
                    .takeIf { it.exists() } ?: internalRoot
            }
        )
    }
    var refreshTick by remember { mutableIntStateOf(0) }
    var subfolders by remember { mutableStateOf<List<File>>(emptyList()) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }

    LaunchedEffect(browseDir, refreshTick) {
        subfolders = withContext(Dispatchers.IO) {
            browseDir.listFiles().orEmpty()
                .filter { it.isDirectory && !it.name.startsWith(".") }
                .sortedBy { it.name.lowercase(Locale.ROOT) }
        }
    }

    val canGoUp = browseDir.absolutePath != internalRoot.absolutePath && browseDir.parentFile != null

    if (showNewFolderDialog) {
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text(stringResource(R.string.folder_picker_new_folder)) },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = { Text(stringResource(R.string.folder_picker_new_folder_hint)) },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val cleaned = newFolderName.trim().replace("/", "").replace("\\", "")
                        if (cleaned.isNotEmpty()) {
                            val created = File(browseDir, cleaned)
                            if (created.exists() || created.mkdirs()) {
                                browseDir = created
                                refreshTick++
                            }
                        }
                        newFolderName = ""
                        showNewFolderDialog = false
                    }
                ) { Text(stringResource(R.string.action_create)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    newFolderName = ""
                    showNewFolderDialog = false
                }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.folder_picker_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = { showNewFolderDialog = true }) {
                    Icon(
                        imageVector = Icons.Default.CreateNewFolder,
                        contentDescription = stringResource(R.string.folder_picker_new_folder)
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 200.dp, max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (canGoUp) {
                        IconButton(
                            onClick = { browseDir = browseDir.parentFile ?: internalRoot },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.nav_back),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Text(
                        text = FileShareHelper.formatDisplayPath(browseDir),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (subfolders.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.folder_picker_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        lazyListItems(subfolders, key = { it.absolutePath }) { folder ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { browseDir = folder }
                                    .padding(horizontal = 8.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Folder,
                                    contentDescription = null,
                                    tint = Color(0xFFFFCA28),
                                    modifier = Modifier.size(22.dp)
                                )
                                Text(
                                    text = folder.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSelect(browseDir) }) {
                Text(stringResource(R.string.folder_picker_select))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShareOptionsSheet(
    fileCount: Int,
    hasOrf: Boolean,
    onShareJpeg: () -> Unit,
    onShareOriginal: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = if (fileCount == 1) stringResource(R.string.action_share)
                else stringResource(R.string.share_sheet_multi_title, fileCount),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
            if (hasOrf) {
                SheetActionRow(
                    icon = Icons.Default.Image,
                    title = stringResource(R.string.share_jpg_title),
                    subtitle = stringResource(R.string.share_jpg_subtitle),
                    onClick = onShareJpeg
                )
            }
            SheetActionRow(
                icon = Icons.Default.Share,
                title = if (hasOrf) stringResource(R.string.share_orf_title)
                else stringResource(R.string.share_image_title),
                subtitle = if (hasOrf) stringResource(R.string.share_orf_subtitle)
                else stringResource(R.string.share_image_subtitle),
                onClick = onShareOriginal
            )
        }
    }
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(20.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExifInfoSheet(
    file: File,
    exif: ImageExifInfo?,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.PhotoCamera,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = stringResource(R.string.exif_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }

            if (exif == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp))
                }
            } else {
                val exposureSummary = listOfNotNull(
                    exif.focalLength,
                    exif.aperture,
                    exif.shutterSpeed,
                    exif.iso
                ).joinToString("  •  ")

                if (exposureSummary.isNotEmpty()) {
                    Text(
                        text = exposureSummary,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }

                ExifDetailRow(stringResource(R.string.exif_file), file.name)
                ExifDetailRow(stringResource(R.string.exif_size), formatFileSize(file.length()))
                exif.camera?.let { ExifDetailRow(stringResource(R.string.exif_camera), it) }
                exif.lens?.let { ExifDetailRow(stringResource(R.string.exif_lens), it) }
                exif.resolution?.let { ExifDetailRow(stringResource(R.string.exif_resolution), it) }
                exif.dateTime?.let { ExifDetailRow(stringResource(R.string.exif_captured), it) }
                ExifDetailRow(
                    stringResource(R.string.exif_path),
                    file.parentFile?.absolutePath?.removePrefix("/storage/emulated/0")?.ifEmpty { "/" } ?: "/"
                )
            }
        }
    }
}

@Composable
private fun ExifDetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(min = 105.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun FastScrollOverlay(
    totalItems: Int,
    firstVisibleIndex: Int,
    visibleItemCount: Int,
    isScrolling: Boolean,
    onScrollToIndex: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (totalItems <= visibleItemCount || visibleItemCount <= 0) return

    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var trackHeightPx by remember { mutableIntStateOf(1) }
    var isVisible by remember { mutableStateOf(false) }

    LaunchedEffect(isScrolling, isDragging) {
        if (isScrolling || isDragging) {
            isVisible = true
        } else {
            delay(1400L)
            isVisible = false
        }
    }

    val maxFirstIndex = (totalItems - visibleItemCount).coerceAtLeast(1)
    val currentFraction = if (isDragging) {
        dragFraction
    } else {
        (firstVisibleIndex.toFloat() / maxFirstIndex.toFloat()).coerceIn(0f, 1f)
    }

    val density = LocalDensity.current
    val minThumbPx = with(density) { 32.dp.roundToPx() }
    val proportionalThumbPx = ((visibleItemCount.toFloat() / totalItems.toFloat()) * trackHeightPx).toInt()
    val thumbHeightPx = proportionalThumbPx.coerceIn(minThumbPx, (trackHeightPx / 2).coerceAtLeast(minThumbPx))
    val thumbHeightDp = with(density) { thumbHeightPx.toDp() }
    val usableTrackPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1)
    val thumbOffsetY = (currentFraction * usableTrackPx).toInt()

    Box(
        modifier = modifier
            .fillMaxHeight()
            .width(24.dp)
            .padding(vertical = 6.dp)
            .onSizeChanged { trackHeightPx = it.height.coerceAtLeast(1) }
            .pointerInput(totalItems, maxFirstIndex, usableTrackPx) {
                detectVerticalDragGestures(
                    onDragStart = { pos ->
                        isDragging = true
                        val frac = ((pos.y - thumbHeightPx / 2f) / usableTrackPx).coerceIn(0f, 1f)
                        dragFraction = frac
                        onScrollToIndex((frac * maxFirstIndex).toInt().coerceIn(0, totalItems - 1))
                    },
                    onDragEnd = { isDragging = false },
                    onDragCancel = { isDragging = false },
                    onVerticalDrag = { change, _ ->
                        change.consume()
                        val frac = ((change.position.y - thumbHeightPx / 2f) / usableTrackPx).coerceIn(0f, 1f)
                        dragFraction = frac
                        onScrollToIndex((frac * maxFirstIndex).toInt().coerceIn(0, totalItems - 1))
                    }
                )
            }
    ) {
        AnimatedVisibility(
            visible = isVisible || isDragging,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 2.dp)
                        .offset { IntOffset(0, thumbOffsetY) }
                        .width(if (isDragging) 4.5.dp else 3.dp)
                        .height(thumbHeightDp)
                        .clip(CircleShape)
                        .background(
                            if (isDragging) MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                        )
                )
            }
        }
    }
}

@Composable
private fun BreadcrumbBar(
    breadcrumbs: List<Pair<String, File>>,
    onNavigate: (File) -> Unit
) {
    val scrollState = rememberScrollState()
    LaunchedEffect(breadcrumbs) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
            .horizontalScroll(scrollState)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        breadcrumbs.forEachIndexed { index, (label, dir) ->
            val isLast = index == breadcrumbs.lastIndex
            if (index > 0) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = 2.dp)
                        .size(16.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (isLast) FontWeight.Bold else FontWeight.Medium,
                color = if (isLast) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(enabled = !isLast) { onNavigate(dir) }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun FolderListRow(folder: File, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = Icons.Default.Folder,
            contentDescription = null,
            tint = Color(0xFFFFCA28),
            modifier = Modifier.size(36.dp)
        )
        Text(
            text = folder.name,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ImageListRow(
    entry: FileEntry,
    imageLoader: ImageLoader,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val context = LocalContext.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            )
            .then(
                if (isSelected) Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp))
                else Modifier
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (isSelectionMode) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.primary
                        else Color.Transparent
                    )
                    .border(
                        1.5.dp,
                        if (isSelected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }

        AsyncImage(
            model = remember(entry.file.absolutePath, entry.lastModified) {
                ImageRequest.Builder(context)
                    .data(entry.file)
                    .size(180)
                    .memoryCacheKey("${entry.file.absolutePath}_${entry.lastModified}_180")
                    .build()
            },
            imageLoader = imageLoader,
            contentDescription = entry.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        )

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = entry.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${formatFileSize(entry.size)} • ${formatModifiedDate(entry.lastModified)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (entry.isRaw) {
            Text(
                text = entry.badgeText,
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .background(Color(0xFF1565C0), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun FolderTile(folder: File, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.Folder,
            contentDescription = null,
            tint = Color(0xFFFFCA28),
            modifier = Modifier.size(44.dp)
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = folder.name,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ImageTile(
    entry: FileEntry,
    imageLoader: ImageLoader,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val context = LocalContext.current

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .then(
                if (isSelected) Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp))
                else Modifier
            )
            .clickable(onClick = onClick)
    ) {
        AsyncImage(
            model = remember(entry.file.absolutePath, entry.lastModified) {
                ImageRequest.Builder(context)
                    .data(entry.file)
                    .size(360)
                    .memoryCacheKey("${entry.file.absolutePath}_${entry.lastModified}_360")
                    .build()
            },
            imageLoader = imageLoader,
            contentDescription = entry.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )

        if (isSelected) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f))
            )
        }

        if (isSelectionMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.primary
                        else Color(0x88000000)
                    )
                    .border(1.5.dp, Color.White, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }

        if (entry.isRaw) {
            Text(
                text = entry.badgeText,
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(5.dp)
                    .background(Color(0xCC1565C0), RoundedCornerShape(4.dp))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            )
        }

        Text(
            text = entry.name,
            color = Color.White,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color(0x99000000))
                .padding(horizontal = 5.dp, vertical = 3.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FullScreenViewer(
    initialFile: File,
    allImages: List<File>,
    imageLoader: ImageLoader,
    saveTargetDir: File,
    onSaveTargetDirChange: (File) -> Unit,
    onClose: () -> Unit,
    onFileChanged: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val safeImages = remember(allImages, initialFile) {
        allImages.ifEmpty { listOf(initialFile) }
    }
    val initialIndex = remember(initialFile, safeImages) {
        safeImages.indexOfFirst { it.absolutePath == initialFile.absolutePath }.coerceAtLeast(0)
    }
    val pagerState = rememberPagerState(initialPage = initialIndex) { safeImages.size }
    val currentFile = safeImages.getOrNull(pagerState.currentPage) ?: initialFile
    val isRaw = RawPreviewExtractor.isRawFile(currentFile)
    val isExternalFile = FileShareHelper.isExternalStorageFile(currentFile)
    val saveTargetLabel = remember(saveTargetDir) { FileShareHelper.formatDisplayPath(saveTargetDir) }

    var isZoomed by remember { mutableStateOf(false) }
    var showChrome by remember { mutableStateOf(true) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showShareSheet by remember { mutableStateOf(false) }
    var showSaveSheet by remember { mutableStateOf(false) }
    var showFolderPicker by remember { mutableStateOf(false) }
    var pendingSingleAction by remember { mutableStateOf<String?>(null) } // "copy" or "jpg"
    var pendingSingleConflict by remember { mutableStateOf<Pair<File, File>?>(null) }
    var copiedSingleToConfirmDelete by remember { mutableStateOf<Pair<File, String>?>(null) }
    var showExifSheet by remember { mutableStateOf(false) }

    fun executeSingleCopy(fileToCopy: File, chosenDir: File, policy: CopyConflictPolicy) {
        val chosenLabel = FileShareHelper.formatDisplayPath(chosenDir)
        scope.launch {
            Toast.makeText(
                context,
                context.getString(R.string.toast_copying_count, 1, chosenLabel),
                Toast.LENGTH_SHORT
            ).show()
            val copiedSources = FileShareHelper.copyFilesToInternalStorage(context, listOf(fileToCopy), chosenDir, policy)
            if (copiedSources.isNotEmpty()) {
                copiedSingleToConfirmDelete = copiedSources.first() to chosenLabel
            } else if (policy == CopyConflictPolicy.SKIP) {
                Toast.makeText(context, context.getString(R.string.toast_all_skipped), Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, context.getString(R.string.toast_copy_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }
    var exifInfo by remember { mutableStateOf<ImageExifInfo?>(null) }

    LaunchedEffect(pagerState.currentPage) {
        isZoomed = false
    }

    LaunchedEffect(showExifSheet, currentFile) {
        if (showExifSheet) {
            exifInfo = null
            exifInfo = withContext(Dispatchers.IO) {
                RawPreviewExtractor.extractExifInfo(currentFile)
            }
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text(stringResource(R.string.delete_single_title)) },
            text = {
                Text(stringResource(R.string.delete_single_message, currentFile.name, formatFileSize(currentFile.length())))
            },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteDialog = false
                    if (currentFile.delete()) {
                        Toast.makeText(context, context.getString(R.string.toast_deleted), Toast.LENGTH_SHORT).show()
                        onFileChanged()
                        onClose()
                    } else {
                        Toast.makeText(context, context.getString(R.string.toast_delete_failed), Toast.LENGTH_SHORT).show()
                    }
                }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = !isZoomed,
            modifier = Modifier.fillMaxSize()
        ) { page ->
            val pageFile = safeImages[page]
            ZoomableImagePage(
                file = pageFile,
                imageLoader = imageLoader,
                isActivePage = page == pagerState.currentPage,
                onTap = { showChrome = !showChrome },
                onZoomChanged = { zoomed ->
                    if (page == pagerState.currentPage) isZoomed = zoomed
                }
            )
        }

        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color(0xAA000000),
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White,
                    actionIconContentColor = Color.White
                ),
                title = {
                    Column {
                        Text(currentFile.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp)
                        Text(
                            text = "${formatFileSize(currentFile.length())} • ${pagerState.currentPage + 1} / ${safeImages.size}",
                            fontSize = 11.sp,
                            color = Color.LightGray
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.nav_close))
                    }
                },
                actions = {
                    IconButton(onClick = { showExifSheet = true }) {
                        Icon(Icons.Default.Info, contentDescription = stringResource(R.string.action_exif_info))
                    }
                }
            )
        }

        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xAA000000))
                    .navigationBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ViewerActionButton(
                    icon = Icons.Default.Share,
                    label = stringResource(R.string.action_share),
                    onClick = { showShareSheet = true }
                )
                if (isExternalFile || isRaw) {
                    ViewerActionButton(
                        icon = Icons.Default.Download,
                        label = if (isExternalFile) stringResource(R.string.action_save_to_device)
                        else stringResource(R.string.action_jpg_export_short),
                        onClick = {
                            if (isExternalFile) {
                                showSaveSheet = true
                            } else {
                                scope.launch {
                                    val saved = withContext(Dispatchers.IO) {
                                        RawPreviewExtractor.exportPreviewToJpeg(context, currentFile, saveTargetDir)
                                    }
                                    if (saved != null) {
                                        onFileChanged()
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.toast_saved_file, saved.name),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.toast_export_failed),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            }
                        }
                    )
                }
                ViewerActionButton(
                    icon = Icons.Default.Delete,
                    label = stringResource(R.string.action_delete),
                    onClick = { showDeleteDialog = true }
                )
            }
        }
    }

    if (showSaveSheet) {
        SaveOptionsSheet(
            hasOrf = isRaw,
            targetFolderLabel = saveTargetLabel,
            onChangeTargetFolder = { showFolderPicker = true },
            onSaveOriginal = {
                showSaveSheet = false
                pendingSingleAction = "copy"
                showFolderPicker = true
            },
            onExportJpg = {
                showSaveSheet = false
                pendingSingleAction = "jpg"
                showFolderPicker = true
            },
            onDismiss = { showSaveSheet = false }
        )
    }

    if (showFolderPicker) {
        FolderPickerDialog(
            initialDir = saveTargetDir,
            onSelect = { chosenDir ->
                onSaveTargetDirChange(chosenDir)
                showFolderPicker = false
                val chosenLabel = FileShareHelper.formatDisplayPath(chosenDir)
                val action = pendingSingleAction
                pendingSingleAction = null
                if (action == "copy") {
                    scope.launch {
                        val conflicts = withContext(Dispatchers.IO) {
                            FileShareHelper.countExistingConflicts(listOf(currentFile), chosenDir)
                        }
                        if (conflicts > 0) {
                            pendingSingleConflict = currentFile to chosenDir
                        } else {
                            executeSingleCopy(currentFile, chosenDir, CopyConflictPolicy.KEEP_BOTH)
                        }
                    }
                } else if (action == "jpg") {
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            RawPreviewExtractor.exportPreviewToJpeg(context, currentFile, chosenDir)
                        }
                        if (saved != null) {
                            onFileChanged()
                            Toast.makeText(
                                context,
                                context.getString(R.string.toast_saved_file, saved.name),
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            Toast.makeText(
                                context,
                                context.getString(R.string.toast_export_failed),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            },
            onDismiss = {
                pendingSingleAction = null
                showFolderPicker = false
            }
        )
    }

    pendingSingleConflict?.let { (fileToCopy, targetDir) ->
        CopyConflictDialog(
            conflictCount = 1,
            targetFolderLabel = FileShareHelper.formatDisplayPath(targetDir),
            onPolicySelected = { policy ->
                pendingSingleConflict = null
                executeSingleCopy(fileToCopy, targetDir, policy)
            },
            onDismiss = { pendingSingleConflict = null }
        )
    }

    copiedSingleToConfirmDelete?.let { (sourceFile, targetLabel) ->
        AlertDialog(
            onDismissRequest = { copiedSingleToConfirmDelete = null },
            title = { Text(stringResource(R.string.delete_source_after_copy_title)) },
            text = {
                Text(stringResource(R.string.delete_source_after_copy_message, 1, targetLabel))
            },
            confirmButton = {
                TextButton(onClick = {
                    copiedSingleToConfirmDelete = null
                    scope.launch {
                        val deleted = withContext(Dispatchers.IO) { sourceFile.delete() }
                        if (deleted) {
                            Toast.makeText(context, context.getString(R.string.toast_deleted), Toast.LENGTH_SHORT).show()
                            onFileChanged()
                            onClose()
                        } else {
                            Toast.makeText(context, context.getString(R.string.toast_delete_failed), Toast.LENGTH_SHORT).show()
                        }
                    }
                }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { copiedSingleToConfirmDelete = null }) {
                    Text(stringResource(R.string.action_keep))
                }
            }
        )
    }

    if (showShareSheet) {
        ShareOptionsSheet(
            fileCount = 1,
            hasOrf = isRaw,
            onShareJpeg = {
                showShareSheet = false
                scope.launch {
                    Toast.makeText(context, context.getString(R.string.toast_preparing_jpg), Toast.LENGTH_SHORT).show()
                    val ok = FileShareHelper.shareAsJpeg(context, listOf(currentFile))
                    if (!ok) {
                        Toast.makeText(context, context.getString(R.string.toast_share_failed), Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onShareOriginal = {
                showShareSheet = false
                if (!FileShareHelper.shareOriginal(context, listOf(currentFile))) {
                    Toast.makeText(context, context.getString(R.string.toast_share_failed), Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { showShareSheet = false }
        )
    }

    if (showExifSheet) {
        ExifInfoSheet(
            file = currentFile,
            exif = exifInfo,
            onDismiss = { showExifSheet = false }
        )
    }
}

@Composable
private fun ViewerActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = Color.White,
            modifier = Modifier.size(22.dp)
        )
        Text(
            text = label,
            color = Color.White,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun ZoomableImagePage(
    file: File,
    imageLoader: ImageLoader,
    isActivePage: Boolean,
    onTap: () -> Unit,
    onZoomChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    var scale by remember(file.absolutePath) { mutableFloatStateOf(1f) }
    var offset by remember(file.absolutePath) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    fun clampOffset(raw: Offset, currentScale: Float): Offset {
        if (currentScale <= 1.02f || containerSize.width == 0 || containerSize.height == 0) {
            return Offset.Zero
        }
        val maxX = (containerSize.width * (currentScale - 1f)) / 2f
        val maxY = (containerSize.height * (currentScale - 1f)) / 2f
        return Offset(
            x = raw.x.coerceIn(-maxX, maxX),
            y = raw.y.coerceIn(-maxY, maxY)
        )
    }

    LaunchedEffect(isActivePage) {
        if (!isActivePage && scale != 1f) {
            scale = 1f
            offset = Offset.Zero
        }
    }

    LaunchedEffect(scale) {
        onZoomChanged(scale > 1.02f)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .pointerInput(file.absolutePath) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { tapPos ->
                        if (scale > 1.1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            val targetScale = 2.5f
                            val center = Offset(containerSize.width / 2f, containerSize.height / 2f)
                            val targetOffset = (center - tapPos) * (targetScale - 1f)
                            scale = targetScale
                            offset = clampOffset(targetOffset, targetScale)
                        }
                    }
                )
            }
            .pointerInput(file.absolutePath) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var multiTouchActive = false
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressedCount = event.changes.count { it.pressed }
                        if (pressedCount >= 2) {
                            multiTouchActive = true
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = true)
                            val oldScale = scale
                            val newScale = (oldScale * zoomChange).coerceIn(1f, 8f)
                            val center = Offset(containerSize.width / 2f, containerSize.height / 2f)
                            val scaleRatio = if (oldScale > 0f) newScale / oldScale else 1f
                            val focalOffset = (centroid - center - offset) * (scaleRatio - 1f)
                            scale = newScale
                            offset = clampOffset(offset + panChange - focalOffset, newScale)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (pressedCount == 1 && scale > 1.02f && !multiTouchActive) {
                            val panChange = event.calculatePan()
                            if (panChange != Offset.Zero) {
                                offset = clampOffset(offset + panChange, scale)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = remember(file.absolutePath) {
                ImageRequest.Builder(context)
                    .data(file)
                    .build()
            },
            imageLoader = imageLoader,
            contentDescription = file.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offset.x,
                    translationY = offset.y
                )
        )
    }
}
