@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.example.filebrowser.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.filebrowser.R
import com.example.filebrowser.data.storage.FileEntry
import com.example.filebrowser.data.storage.formatBytes
import com.example.filebrowser.data.storage.isPreviewableImage
import com.example.filebrowser.data.storage.isProbablyText
import com.example.filebrowser.data.storage.EntryKind
import com.example.filebrowser.data.storage.formatDateTime
import com.example.filebrowser.data.storage.kind
import com.example.filebrowser.domain.model.*
import com.example.filebrowser.ui.AppViewModel
import java.util.Comparator

@Composable
fun AppNavigationRail(
    navItems: List<NavLocation>,
    activeNav: NavLocation?,
    onNavigate: (NavLocation) -> Unit,
    modifier: Modifier = Modifier
) {
    NavigationRail(
        modifier = modifier.fillMaxHeight(),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        navItems.forEach { item ->
            NavigationRailItem(
                selected = item == activeNav,
                onClick = { onNavigate(item) },
                icon = {
                    Icon(
                        when (item) {
                            is NavLocation.Storage -> Icons.Default.Storage
                            is NavLocation.Folder -> Icons.Default.Folder
                            is NavLocation.Analyzer -> Icons.Default.Analytics
                        },
                        contentDescription = item.name
                    )
                },
                label = { Text(item.name) }
            )
        }
    }
}

private fun entryComparator(sort: SortSpec): Comparator<FileEntry> =
    object : Comparator<FileEntry> {
        override fun compare(a: FileEntry, b: FileEntry): Int {
            if (sort.foldersFirst && a.isDirectory != b.isDirectory) {
                return if (a.isDirectory) -1 else 1
            }
            val base = when (sort.field) {
                SortField.NAME -> a.name.lowercase().compareTo(b.name.lowercase())
                SortField.SIZE -> a.sizeBytes.compareTo(b.sizeBytes)
                SortField.DATE -> a.modifiedMillis.compareTo(b.modifiedMillis)
                SortField.EXTENSION -> a.extension.orEmpty().compareTo(b.extension.orEmpty())
            }
            return if (sort.order == SortOrder.DESC) -base else base
        }
    }

@Composable
fun PaneView(
    paneId: PaneId,
    appViewModel: AppViewModel,
    isDualPane: Boolean,
    onOpenExternal: (FileEntry) -> Unit,
    onAddFolder: (PaneId) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val panes by appViewModel.panes.collectAsState()
    val state = panes[paneId] ?: return
    val otherPane = if (paneId == PaneId.A) PaneId.B else PaneId.A
    val otherUri = panes[otherPane]?.currentUri
    val error = state.error
    val folderLabel = state.stack.getOrNull(state.index)?.name
        ?: state.currentUri?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: "Root"
    val limitedMode by appViewModel.limitedMode.collectAsState()
    val visibleEntries = remember(state.entries, state.sort, state.filterQuery) {
        val query = state.filterQuery.trim().lowercase()
        state.entries
            .filter { query.isEmpty() || it.name.lowercase().contains(query) }
            .sortedWith(entryComparator(state.sort))
    }

    val listState = rememberLazyListState()
    LaunchedEffect(state.currentUri) { listState.scrollToItem(0) }

    val activePane by appViewModel.activePane.collectAsState()
    val isActive = paneId == activePane
    Column(modifier = modifier
        .fillMaxSize()
        .border(2.dp, if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
        .clickable { appViewModel.setActivePane(paneId) }) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    IconButton(onClick = { appViewModel.goBack(paneId) }, enabled = state.index > 0) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    IconButton(onClick = { appViewModel.goForward(paneId) }, enabled = state.index < state.stack.lastIndex) {
                        Icon(Icons.AutoMirrored.Filled.Forward, contentDescription = "Forward")
                    }
                    Text(
                        text = folderLabel,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (limitedMode) {
                        IconButton(onClick = { onAddFolder(paneId) }) {
                            Icon(Icons.Default.CreateNewFolder, contentDescription = "Add folder")
                        }
                    }
                    if (state.isMultiSelect) {
                        IconButton(onClick = { appViewModel.clearSelection(paneId) }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear selection")
                        }
                    }
                }
                if (state.isMultiSelect) {
                    SelectionToolbar(
                        count = state.selectedUris.size,
                        canCrossPane = isDualPane && otherUri != null,
                        canExtract = state.entries.count { state.selectedUris.contains(it.uri) && it.isZip } == 1,
                        canRename = state.selectedUris.size == 1,
                        onCopy = { if (otherUri != null) appViewModel.copySelected(paneId, otherUri) },
                        onMove = { if (otherUri != null) appViewModel.moveSelected(paneId, otherUri) },
                        onZip = { appViewModel.zipSelected(paneId) },
                        onExtract = {
                            val zip = state.entries.firstOrNull { state.selectedUris.contains(it.uri) && it.isZip }
                            if (zip != null) appViewModel.extractZip(paneId, zip.uri)
                        },
                        onRename = {
                            val first = state.entries.firstOrNull { state.selectedUris.contains(it.uri) }
                            if (first != null) appViewModel.startRename(first)
                        },
                        onDelete = {
                            val entries = state.entries.filter { state.selectedUris.contains(it.uri) }
                            appViewModel.confirmDelete(entries)
                        },
                        onSelectAll = { appViewModel.selectAll(paneId) }
                    )
                }
            }
        }

        when {
            limitedMode && state.currentUri == null -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "Add a folder to browse",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { onAddFolder(paneId) }) {
                        Text("Add folder")
                    }
                }
            }
            state.isLoading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            error != null -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = error,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(16.dp)
                    )
                    Button(onClick = { onRetry() }) {
                        Text("Retry")
                    }
                }
            }
            state.entries.isEmpty() -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "This folder is empty",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp)
                )
            }
            visibleEntries.isEmpty() -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "No matches",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp)
                )
            }
            else -> LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                items(visibleEntries) { entry ->
                    EntryRow(
                        entry = entry,
                        selected = state.selectedUris.contains(entry.uri),
                        onClick = {
                            if (state.isMultiSelect) {
                                appViewModel.toggleSelect(paneId, entry.uri)
                            } else {
                                when {
                                    entry.isDirectory -> appViewModel.navigateTo(paneId, entry.uri, entry.name)
                                    entry.isPreviewableImage() || entry.isProbablyText() -> appViewModel.openViewer(entry)
                                    else -> onOpenExternal(entry)
                                }
                            }
                        },
                        onLongClick = { appViewModel.toggleSelect(paneId, entry.uri) },
                        onInfo = { appViewModel.showInspector(entry) },
                        onRename = { appViewModel.startRename(entry) },
                        onDelete = { appViewModel.confirmDelete(listOf(entry)) }
                    )
                }
            }
        }
    }
}

@Composable
private fun EntryRow(
    entry: FileEntry,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onInfo: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val date = formatDateTime(entry.modifiedMillis)
    val secondary = if (entry.isDirectory) "Folder"
        else if (date == "—") formatBytes(entry.sizeBytes)
        else "${formatBytes(entry.sizeBytes)} · $date"
    var showMenu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            when (entry.kind()) {
                EntryKind.FOLDER -> Icons.Default.Folder
                EntryKind.ZIP -> Icons.Default.Archive
                EntryKind.IMAGE -> Icons.Default.Image
                EntryKind.VIDEO -> Icons.Default.Movie
                EntryKind.AUDIO -> Icons.Default.AudioFile
                EntryKind.TEXT -> Icons.Default.Description
                EntryKind.OTHER -> Icons.AutoMirrored.Filled.InsertDriveFile
            },
            contentDescription = null,
            tint = if (entry.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(36.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            Text(
                secondary,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        when {
            selected -> Icon(Icons.Default.CheckCircle, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary)
            else -> {
                IconButton(onClick = { showMenu = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "More actions")
                }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Details") },
                        onClick = { onInfo(); showMenu = false }
                    )
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        onClick = { onRename(); showMenu = false }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete") },
                        onClick = { onDelete(); showMenu = false }
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectionToolbar(
    count: Int,
    canCrossPane: Boolean,
    canExtract: Boolean,
    canRename: Boolean,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onZip: () -> Unit,
    onExtract: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onSelectAll: () -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("$count selected", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
        IconButton(onClick = onDelete) {
            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
        }
        IconButton(onClick = { showMenu = true }) {
            Icon(Icons.Default.MoreVert, contentDescription = "More actions")
        }
        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
            DropdownMenuItem(
                text = { Text("Select all") },
                onClick = { onSelectAll(); showMenu = false }
            )
            DropdownMenuItem(
                text = { Text("Copy to other pane") },
                onClick = { onCopy(); showMenu = false },
                enabled = canCrossPane
            )
            DropdownMenuItem(
                text = { Text("Move to other pane") },
                onClick = { onMove(); showMenu = false },
                enabled = canCrossPane
            )
            DropdownMenuItem(
                text = { Text("Zip selection") },
                onClick = { onZip(); showMenu = false }
            )
            DropdownMenuItem(
                text = { Text("Extract zip") },
                onClick = { onExtract(); showMenu = false },
                enabled = canExtract
            )
            DropdownMenuItem(
                text = { Text("Rename") },
                onClick = { onRename(); showMenu = false },
                enabled = canRename
            )
        }
    }
}

@Composable
fun ViewerOverlay(
    state: ViewerState,
    appViewModel: AppViewModel,
    modifier: Modifier = Modifier
) {
    when (state) {
        is ViewerState.Image -> {
            val fileName = state.uri.substringAfterLast('/').ifBlank { "Image" }
            var pan by remember(state.uri) { mutableStateOf(Offset.Zero) }
            BoxWithConstraints(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                val density = LocalDensity.current
                val vpW = maxWidth.value * density.density
                val vpH = maxHeight.value * density.density
                AsyncImage(
                    model = state.uri,
                    contentDescription = fileName,
                    modifier = Modifier.fillMaxSize()
                        .graphicsLayer(scaleX = state.zoom, scaleY = state.zoom, translationX = pan.x, translationY = pan.y)
                        .pointerInput(state.uri) {
                            detectTransformGestures { _, panChange, zoomChange, _ ->
                                val newZoom = (state.zoom * zoomChange).coerceIn(0.5f, 5f)
                                appViewModel.setViewerZoom(newZoom)
                                val nextY = pan.y + panChange.y
                                if (newZoom <= 1.05f && nextY > vpH * 0.28f) {
                                    appViewModel.dismissViewer()
                                    pan = Offset.Zero
                                } else {
                                    val maxX = vpW * (newZoom - 1f).coerceAtLeast(0f) / 2f
                                    val maxY = vpH * (newZoom - 1f).coerceAtLeast(0f) / 2f
                                    val clampMaxY = if (newZoom <= 1.05f) vpH * 0.35f else maxY
                                    pan = Offset((pan.x + panChange.x).coerceIn(-maxX, maxX), nextY.coerceIn(-maxY, clampMaxY))
                                }
                            }
                        },
                    contentScale = ContentScale.Fit
                )
                Row(
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { appViewModel.setViewerZoom(state.zoom - 0.25f) }) {
                        Icon(Icons.Default.Remove, contentDescription = "Zoom out")
                    }
                    Text(
                        "${(state.zoom * 100).toInt()}%",
                        color = MaterialTheme.colorScheme.onBackground,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.semantics { contentDescription = "Zoom ${(state.zoom * 100).toInt()} percent" }
                    )
                    IconButton(onClick = { appViewModel.setViewerZoom(state.zoom + 0.25f) }) {
                        Icon(Icons.Default.Add, contentDescription = "Zoom in")
                    }
                    IconButton(onClick = { appViewModel.dismissViewer() }) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }
            }
        }

        is ViewerState.Text -> {
            var preview by remember(state.uri) { mutableStateOf<TextPreview?>(null) }
            var errored by remember(state.uri) { mutableStateOf(false) }
            var retryTick by remember(state.uri) { mutableStateOf(0) }
            LaunchedEffect(state.uri, retryTick) {
                errored = false
                preview = appViewModel.loadTextPreview(state.uri)
                errored = preview == null
            }
            Box(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                val current = preview
                when {
                    errored -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                "Could not load file",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { retryTick++ }) {
                                    Text("Retry")
                                }
                                OutlinedButton(onClick = { appViewModel.dismissViewer() }) {
                                    Text("Close")
                                }
                            }
                        }
                    }
                    current == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    else -> Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                state.uri,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall
                            )
                            IconButton(onClick = { appViewModel.toggleViewerWrap() }) {
                                Icon(
                                    Icons.Default.FormatLineSpacing,
                                    contentDescription = if (state.wrap) "Unwrap lines" else "Wrap lines",
                                    tint = if (state.wrap) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { appViewModel.dismissViewer() }) {
                                Icon(Icons.Default.Close, contentDescription = "Close")
                            }
                        }
                        if (current.truncated) {
                            Text(
                                "Truncated at 256 KB",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp)
                            )
                        }
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            val lines = current.text.lines()
                            itemsIndexed(lines) { index, line ->
                                Row(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        "${index + 1}",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        textAlign = TextAlign.End,
                                        modifier = Modifier.widthIn(min = 48.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        line,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = if (state.wrap) Int.MAX_VALUE else 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        ViewerState.Idle -> { /* viewer closed */ }
    }
}

@Composable
fun AnalyzerSheet(
    state: AnalyzerUiState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val error = state.error
    val maxSize = state.rows.maxOfOrNull { it.sizeBytes } ?: 0L
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier.fillMaxHeight(0.7f),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Storage Analyzer", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close") }
            }
            Text(
                state.dirUri,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(8.dp))
            when {
                state.isComputing -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        TextButton(onClick = onDismiss) {
                            Text("Cancel")
                        }
                    }
                }
                error != null -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(error, color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { onRetry() }) {
                            Text("Retry")
                        }
                    }
                }
                else -> if (state.rows.isEmpty() || maxSize <= 0L) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No files found", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(state.rows) { row ->
                            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(row.name, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        formatBytes(row.sizeBytes),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                LinearProgressIndicator(
                                    progress = { (row.sizeBytes.toFloat() / maxSize.toFloat()).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PermissionGate(
    onGrant: () -> Unit,
    onLimited: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            Icons.Default.Folder,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(72.dp)
        )
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.permission_gate_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.permission_gate_body),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onGrant, modifier = Modifier.fillMaxWidth()) { Text("Grant all-files access") }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onLimited, modifier = Modifier.fillMaxWidth()) { Text("Continue in limited mode") }
    }
}