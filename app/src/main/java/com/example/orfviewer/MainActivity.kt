package com.example.orfviewer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val hasStoragePermission = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hasStoragePermission.value = Environment.isExternalStorageManager()

        val imageLoader = ImageLoader.Builder(this)
            .components { add(OrfFetcher.Factory()) }
            .crossfade(true)
            .build()

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    if (hasStoragePermission.value) {
                        OrfFileManagerApp(imageLoader = imageLoader)
                    } else {
                        PermissionScreen(onRequestPermission = { openAllFilesSettings() })
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hasStoragePermission.value = Environment.isExternalStorageManager()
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
    return if (mb >= 1.0) String.format(Locale.GERMANY, "%.1f MB", mb)
    else "${bytes / 1024} KB"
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
            text = "Speicherzugriff erforderlich",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Um Olympus .ORF-Dateien in allen Ordnern und auf SD-Karten anzuzeigen, benötigt die App Zugriff auf alle Dateien.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onRequestPermission) {
            Text("Zugriff erlauben")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OrfFileManagerApp(imageLoader: ImageLoader) {
    val context = LocalContext.current
    val storageRoots = remember { getStorageRoots(context) }
    val internalRoot = remember { Environment.getExternalStorageDirectory() }
    var currentDir by remember {
        mutableStateOf(
            File(internalRoot, "DCIM").takeIf { it.exists() } ?: internalRoot
        )
    }
    var refreshTrigger by remember { mutableIntStateOf(0) }
    var selectedImage by remember { mutableStateOf<File?>(null) }

    val items by remember(currentDir, refreshTrigger) {
        derivedStateOf {
            val all = currentDir.listFiles().orEmpty()
            val folders = all.filter { it.isDirectory && !it.name.startsWith(".") }
                .sortedBy { it.name.lowercase(Locale.ROOT) }
            val images = all.filter { isSupportedImage(it) }
                .sortedByDescending { it.lastModified() }
            folders + images
        }
    }

    val imageList = remember(items) { items.filter { it.isFile } }
    val canGoUp = currentDir.parentFile != null && storageRoots.none { it.absolutePath == currentDir.absolutePath }

    BackHandler(enabled = selectedImage != null || canGoUp) {
        if (selectedImage != null) {
            selectedImage = null
        } else if (canGoUp) {
            currentDir = currentDir.parentFile ?: internalRoot
        }
    }

    if (selectedImage != null) {
        FullScreenViewer(
            initialFile = selectedImage!!,
            allImages = imageList,
            imageLoader = imageLoader,
            onClose = { selectedImage = null },
            onFileChanged = {
                refreshTrigger++
            }
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = currentDir.name.ifEmpty { "Speicher" },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = currentDir.absolutePath.removePrefix("/storage/emulated/0").ifEmpty { "/" },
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
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück")
                        }
                    }
                }
            )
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
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                storageRoots.forEachIndexed { idx, root ->
                    FilterChip(
                        selected = currentDir.absolutePath == root.absolutePath,
                        onClick = { currentDir = root },
                        label = { Text(if (idx == 0) "Intern" else "SD-Karte ${idx}") },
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

            if (items.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Keine Ordner oder Bilder in diesem Verzeichnis",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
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
                            FolderTile(folder = item, onClick = { currentDir = item })
                        } else {
                            ImageTile(
                                file = item,
                                imageLoader = imageLoader,
                                onClick = { selectedImage = item }
                            )
                        }
                    }
                }
            }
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
private fun ImageTile(file: File, imageLoader: ImageLoader, onClick: () -> Unit) {
    val context = LocalContext.current
    val isOrf = file.extension.equals("orf", ignoreCase = true)

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF1E1E1E))
            .clickable(onClick = onClick)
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

    var currentIndex by remember(initialFile) {
        mutableIntStateOf(allImages.indexOfFirst { it.absolutePath == initialFile.absolutePath }.coerceAtLeast(0))
    }
    val currentFile = allImages.getOrNull(currentIndex) ?: initialFile

    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var showDeleteDialog by remember { mutableStateOf(false) }

    LaunchedEffect(currentFile) {
        scale = 1f
        offset = Offset.Zero
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Datei löschen?") },
            text = { Text("${currentFile.name} (${formatFileSize(currentFile.length())}) wird unwiderruflich gelöscht.") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteDialog = false
                    if (currentFile.delete()) {
                        Toast.makeText(context, "Gelöscht", Toast.LENGTH_SHORT).show()
                        onFileChanged()
                        onClose()
                    } else {
                        Toast.makeText(context, "Löschen fehlgeschlagen", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Löschen", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) { Text("Abbrechen") }
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(currentFile) {
                    detectTapGestures(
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
                .pointerInput(currentFile) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val newScale = (scale * zoom).coerceIn(1f, 6f)
                        scale = newScale
                        offset = if (newScale > 1f) offset + pan else Offset.Zero
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = remember(currentFile.absolutePath) {
                    ImageRequest.Builder(context)
                        .data(currentFile)
                        .build()
                },
                imageLoader = imageLoader,
                contentDescription = currentFile.name,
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

        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0x99000000)),
            title = {
                Column {
                    Text(currentFile.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp)
                    Text(
                        text = "${formatFileSize(currentFile.length())} • ${currentIndex + 1} /${allImages.size.coerceAtLeast(1)}",
                        fontSize = 11.sp,
                        color = Color.LightGray
                    )
                }
            },
            navigationIcon = {
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.Close, contentDescription = "Schließen", tint = Color.White)
                }
            },
            actions = {
                if (currentFile.extension.equals("orf", ignoreCase = true)) {
                    IconButton(onClick = {
                        scope.launch {
                            val saved = withContext(Dispatchers.IO) {
                                OrfPreviewExtractor.exportPreviewToJpeg(context, currentFile)
                            }
                            if (saved != null) {
                                onFileChanged()
                                Toast.makeText(context, "Gespeichert: ${saved.name}", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, "Export fehlgeschlagen", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }) {
                        Icon(Icons.Default.Download, contentDescription = "Als JPG speichern", tint = Color.White)
                    }
                }
                IconButton(onClick = { showDeleteDialog = true }) {
                    Icon(Icons.Default.Delete, contentDescription = "Löschen", tint = Color.White)
                }
            }
        )

        if (allImages.size > 1) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color(0x99000000))
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = { if (currentIndex > 0) currentIndex-- },
                    enabled = currentIndex > 0
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Vorheriges", tint = Color.White)
                }
                IconButton(
                    onClick = { if (currentIndex < allImages.lastIndex) currentIndex++ },
                    enabled = currentIndex < allImages.lastIndex
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Nächstes", tint = Color.White)
                }
            }
        }
    }
}
