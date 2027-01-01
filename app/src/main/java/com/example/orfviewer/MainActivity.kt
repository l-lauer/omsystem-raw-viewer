package com.example.orfviewer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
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
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as lazyListItems
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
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
    ORF(R.string.file_type_orf, setOf("orf")),
    JPEG(R.string.file_type_jpeg, setOf("jpg", "jpeg")),
    PNG_WEBP(R.string.file_type_png_webp, setOf("png", "webp")),
    DNG(R.string.file_type_dng, setOf("dng"))
}

class MainActivity : ComponentActivity() {

    private val hasStoragePermission = mutableStateOf(false)
    private val externalOpenedFile = mutableStateOf<File?>(null)
    private val externalOpenedDir = mutableStateOf<File?>(null)

    private fun handleIncomingIntent(intent: Intent?) {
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

        val imageLoader = ImageLoader.Builder(this)
            .components { add(OrfFetcher.Factory()) }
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

private val SUPPORTED_EXTENSIONS = setOf("orf", "jpg", "jpeg", "png", "webp", "dng")

private fun isSupportedImage(file: File): Boolean =
    file.isFile && file.extension.lowercase(Locale.ROOT) in SUPPORTED_EXTENSIONS

private fun getStorageRoots(context: Context): List<File> {
    val roots = linkedSetOf<File>()
    roots.add(Environment.getExternalStorageDirectory())
    context.getExternalFilesDirs(null).filterNotNull().forEach { dir ->
        val idx = dir.absolutePath.indexOf("/Android/data")
        if (idx > 0) {
            val root = File(dir.absolutePath.substring(0, idx))
            if (root.exists() && root.canRead()) roots.add(root)
        }
    }
    return roots.toList()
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
    initialExternalDir: File?,
    onExternalDirConsumed: () -> Unit,
    onOpenAppDefaults: () -> Unit,
    onThemeConfigChange: (AppThemeConfig) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val storageRoots = remember { getStorageRoots(context) }
    val internalRoot = remember { Environment.getExternalStorageDirectory() }
    var currentDir by remember {
        mutableStateOf(
            initialExternalDir
                ?: File(internalRoot, "DCIM").takeIf { it.exists() }
                ?: internalRoot
        )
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

    val activeExtensions = remember(enabledTypes) {
        enabledTypes.flatMap { it.extensions }.toSet()
    }
    val hasActiveFilter = enabledTypes.size != FileTypeFilter.entries.size || sortOrder != SortOrder.NEWEST

    LaunchedEffect(currentDir) {
        selectedPaths = emptySet()
    }

    val items by remember(currentDir, refreshTrigger, activeExtensions, sortOrder) {
        derivedStateOf {
            val all = currentDir.listFiles().orEmpty()
            val folders = all.filter { it.isDirectory && !it.name.startsWith(".") }
                .sortedBy { it.name.lowercase(Locale.ROOT) }
            val filteredImages = all.filter { file ->
                file.isFile && file.extension.lowercase(Locale.ROOT) in activeExtensions
            }
            val sortedImages = when (sortOrder) {
                SortOrder.NEWEST -> filteredImages.sortedByDescending { it.lastModified() }
                SortOrder.OLDEST -> filteredImages.sortedBy { it.lastModified() }
                SortOrder.NAME -> filteredImages.sortedBy { it.name.lowercase(Locale.ROOT) }
                SortOrder.SIZE -> filteredImages.sortedByDescending { it.length() }
            }
            folders + sortedImages
        }
    }

    val imageList = remember(items) { items.filter { it.isFile } }
    val selectedFiles = remember(selectedPaths, imageList) {
        imageList.filter { it.absolutePath in selectedPaths }
    }
    val isSelectionMode = selectedPaths.isNotEmpty()
    val canGoUp = currentDir.parentFile != null && storageRoots.none { it.absolutePath == currentDir.absolutePath }

    BackHandler(enabled = selectedImage != null || isSelectionMode || canGoUp) {
        when {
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
            onClose = { selectedImage = null },
            onFileChanged = { refreshTrigger++ }
        )
        return
    }

    val rootIndex = storageRoots.indexOfFirst { it.absolutePath == currentDir.absolutePath }
    val dirTitle = when {
        rootIndex == 0 -> stringResource(R.string.all_files)
        rootIndex > 0 -> stringResource(R.string.sd_card_numbered, rootIndex)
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
            val onlyOrf = enabledTypes == setOf(FileTypeFilter.ORF)
            add(
                when {
                    onlyOrf -> stringResource(R.string.count_orf, imageCount)
                    imageCount == 1 -> stringResource(R.string.count_image_one)
                    else -> stringResource(R.string.count_image_many, imageCount)
                }
            )
        }
    }.joinToString(" • ").ifEmpty {
        if (enabledTypes.size < FileTypeFilter.entries.size) stringResource(R.string.no_matching_files)
        else stringResource(R.string.empty_folder)
    }
    val internalLabel = stringResource(R.string.internal_storage)
    val breadcrumbs = remember(currentDir, storageRoots, internalLabel) {
        val activeRootIdx = storageRoots.indexOfFirst { root ->
            currentDir.absolutePath == root.absolutePath ||
                currentDir.absolutePath.startsWith(root.absolutePath + File.separator)
        }.coerceAtLeast(0)
        val activeRoot = storageRoots[activeRootIdx]
        val rootLabel = if (activeRootIdx == 0) internalLabel
        else context.getString(R.string.sd_card_numbered, activeRootIdx)
        val chain = mutableListOf(rootLabel to activeRoot)
        if (currentDir.absolutePath != activeRoot.absolutePath) {
            val rel = currentDir.absolutePath
                .removePrefix(activeRoot.absolutePath)
                .trimStart(File.separatorChar)
            var acc = activeRoot
            for (segment in rel.split(File.separatorChar).filter { it.isNotEmpty() }) {
                acc = File(acc, segment)
                chain.add(segment to acc)
            }
        }
        chain
    }

    if (showBatchDeleteDialog) {
        val totalSize = selectedFiles.sumOf { it.length() }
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
                            if (selectedFiles.any { it.extension.equals("orf", ignoreCase = true) }) {
                                showBatchShareSheet = true
                            } else {
                                FileShareHelper.shareOriginal(context, selectedFiles)
                            }
                        }) {
                            Icon(Icons.Default.Share, contentDescription = stringResource(R.string.action_share))
                        }
                        if (selectedFiles.any { it.extension.equals("orf", ignoreCase = true) }) {
                            IconButton(onClick = {
                                val orfs = selectedFiles.filter { it.extension.equals("orf", ignoreCase = true) }
                                scope.launch {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.toast_exporting_count, orfs.size),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    val exported = withContext(Dispatchers.IO) {
                                        orfs.count { OrfPreviewExtractor.exportPreviewToJpeg(context, it) != null }
                                    }
                                    selectedPaths = emptySet()
                                    refreshTrigger++
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.toast_exported_count, exported),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }) {
                                Icon(Icons.Default.Download, contentDescription = stringResource(R.string.action_export_jpg))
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
                        if (canGoUp) {
                            IconButton(onClick = { currentDir = currentDir.parentFile ?: internalRoot }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.nav_back))
                            }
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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                storageRoots.forEachIndexed { idx, root ->
                    FilterChip(
                        selected = currentDir.absolutePath == root.absolutePath,
                        onClick = { currentDir = root },
                        label = {
                            Text(
                                if (idx == 0) stringResource(R.string.internal_storage)
                                else stringResource(R.string.sd_card_numbered, idx)
                            )
                        },
                        leadingIcon = { Icon(Icons.Default.SdStorage, null, Modifier.size(16.dp)) }
                    )
                }
                listOf("DCIM", "Pictures", "Download").forEach { name ->
                    val folder = File(internalRoot, name)
                    if (folder.exists()) {
                        FilterChip(
                            selected = currentDir.absolutePath == folder.absolutePath,
                            onClick = { currentDir = folder },
                            label = { Text(name) }
                        )
                    }
                }
            }

            BreadcrumbBar(
                breadcrumbs = breadcrumbs,
                onNavigate = { target -> currentDir = target }
            )

            if (items.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (enabledTypes.size < FileTypeFilter.entries.size)
                            stringResource(R.string.empty_filtered_hint)
                        else stringResource(R.string.empty_dir_hint),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else if (themeConfig.viewMode == ViewMode.LIST) {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    lazyListItems(items, key = { it.absolutePath }) { item ->
                        if (item.isDirectory) {
                            FolderListRow(
                                folder = item,
                                onClick = { if (!isSelectionMode) currentDir = item }
                            )
                        } else {
                            val isSelected = item.absolutePath in selectedPaths
                            ImageListRow(
                                file = item,
                                imageLoader = imageLoader,
                                isSelectionMode = isSelectionMode,
                                isSelected = isSelected,
                                onClick = {
                                    if (isSelectionMode) {
                                        selectedPaths = if (isSelected) {
                                            selectedPaths - item.absolutePath
                                        } else {
                                            selectedPaths + item.absolutePath
                                        }
                                    } else {
                                        selectedImage = item
                                    }
                                },
                                onLongClick = {
                                    selectedPaths = if (isSelected) {
                                        selectedPaths - item.absolutePath
                                    } else {
                                        selectedPaths + item.absolutePath
                                    }
                                }
                            )
                        }
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 115.dp),
                    contentPadding = PaddingValues(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(items, key = { it.absolutePath }) { item ->
                        if (item.isDirectory) {
                            FolderTile(
                                folder = item,
                                onClick = {
                                    if (!isSelectionMode) currentDir = item
                                }
                            )
                        } else {
                            val isSelected = item.absolutePath in selectedPaths
                            ImageTile(
                                file = item,
                                imageLoader = imageLoader,
                                isSelectionMode = isSelectionMode,
                                isSelected = isSelected,
                                onClick = {
                                    if (isSelectionMode) {
                                        selectedPaths = if (isSelected) {
                                            selectedPaths - item.absolutePath
                                        } else {
                                            selectedPaths + item.absolutePath
                                        }
                                    } else {
                                        selectedImage = item
                                    }
                                },
                                onLongClick = {
                                    selectedPaths = if (isSelected) {
                                        selectedPaths - item.absolutePath
                                    } else {
                                        selectedPaths + item.absolutePath
                                    }
                                }
                            )
                        }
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
            onConfigChange = onThemeConfigChange,
            onOpenAppDefaults = onOpenAppDefaults,
            onDismiss = { showSettingsSheet = false }
        )
    }

    if (showBatchShareSheet) {
        ShareOptionsSheet(
            fileCount = selectedFiles.size,
            hasOrf = selectedFiles.any { it.extension.equals("orf", ignoreCase = true) },
            canOpenWith = false,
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
                FileShareHelper.shareOriginal(context, selectedFiles)
            },
            onOpenWith = {},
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
                    TextButton(onClick = { onEnabledTypesChange(setOf(FileTypeFilter.ORF)) }) {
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
private fun ShareOptionsSheet(
    fileCount: Int,
    hasOrf: Boolean,
    canOpenWith: Boolean,
    onShareJpeg: () -> Unit,
    onShareOriginal: () -> Unit,
    onOpenWith: () -> Unit,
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
                text = if (fileCount == 1) stringResource(R.string.share_sheet_single_title)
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
            if (canOpenWith) {
                SheetActionRow(
                    icon = Icons.AutoMirrored.Filled.OpenInNew,
                    title = stringResource(R.string.open_with_title),
                    subtitle = stringResource(R.string.open_with_subtitle),
                    onClick = onOpenWith
                )
            }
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ImageListRow(
    file: File,
    imageLoader: ImageLoader,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val context = LocalContext.current
    val isOrf = file.extension.equals("orf", ignoreCase = true)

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
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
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
            model = remember(file.absolutePath, file.lastModified()) {
                ImageRequest.Builder(context)
                    .data(file)
                    .size(180)
                    .build()
            },
            imageLoader = imageLoader,
            contentDescription = file.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        )

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = file.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${formatFileSize(file.length())} • ${formatModifiedDate(file.lastModified())}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (isOrf) {
            Text(
                text = "ORF",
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ImageTile(
    file: File,
    imageLoader: ImageLoader,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val context = LocalContext.current
    val isOrf = file.extension.equals("orf", ignoreCase = true)

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .then(
                if (isSelected) Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp))
                else Modifier
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        AsyncImage(
            model = remember(file.absolutePath, file.lastModified()) {
                ImageRequest.Builder(context)
                    .data(file)
                    .size(360)
                    .build()
            },
            imageLoader = imageLoader,
            contentDescription = file.name,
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

        if (isOrf) {
            Text(
                text = "ORF",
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
            text = file.name,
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
    val isOrf = currentFile.extension.equals("orf", ignoreCase = true)

    var isZoomed by remember { mutableStateOf(false) }
    var showChrome by remember { mutableStateOf(true) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showShareSheet by remember { mutableStateOf(false) }
    var showExifSheet by remember { mutableStateOf(false) }
    var exifInfo by remember { mutableStateOf<ImageExifInfo?>(null) }

    LaunchedEffect(pagerState.currentPage) {
        isZoomed = false
    }

    LaunchedEffect(showExifSheet, currentFile) {
        if (showExifSheet) {
            exifInfo = null
            exifInfo = withContext(Dispatchers.IO) {
                OrfPreviewExtractor.extractExifInfo(currentFile)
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
                ViewerActionButton(
                    icon = Icons.AutoMirrored.Filled.OpenInNew,
                    label = stringResource(R.string.action_open_with),
                    onClick = { FileShareHelper.openWith(context, currentFile) }
                )
                if (isOrf) {
                    ViewerActionButton(
                        icon = Icons.Default.Download,
                        label = stringResource(R.string.action_jpg_export_short),
                        onClick = {
                            scope.launch {
                                val saved = withContext(Dispatchers.IO) {
                                    OrfPreviewExtractor.exportPreviewToJpeg(context, currentFile)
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

    if (showShareSheet) {
        ShareOptionsSheet(
            fileCount = 1,
            hasOrf = isOrf,
            canOpenWith = true,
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
                FileShareHelper.shareOriginal(context, listOf(currentFile))
            },
            onOpenWith = {
                showShareSheet = false
                FileShareHelper.openWith(context, currentFile)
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

    LaunchedEffect(isActivePage) {
        if (!isActivePage && scale != 1f) {
            scale = 1f
            offset = Offset.Zero
        }
    }

    LaunchedEffect(scale) {
        onZoomChanged(scale > 1.05f)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(file.absolutePath) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = {
                        if (scale > 1.1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.5f
                        }
                    }
                )
            }
            .pointerInput(file.absolutePath) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pointerCount = event.changes.count { it.pressed }
                        if (pointerCount >= 2 || scale > 1.05f) {
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val newScale = (scale * zoomChange).coerceIn(1f, 6f)
                            scale = newScale
                            offset = if (newScale > 1.05f) offset + panChange else Offset.Zero
                            if (pointerCount >= 2 || newScale > 1.05f) {
                                event.changes.forEach { it.consume() }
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
