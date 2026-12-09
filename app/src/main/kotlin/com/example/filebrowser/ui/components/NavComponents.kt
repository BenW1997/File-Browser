@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.example.filebrowser.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.filebrowser.R
import com.example.filebrowser.data.storage.FileEntry
import com.example.filebrowser.data.storage.formatBytes
import com.example.filebrowser.domain.model.*
import com.example.filebrowser.ui.AppViewModel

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
                            is NavLocation.Bookmark -> Icons.Default.Star
                            is NavLocation.Recent -> Icons.Default.History
                            is NavLocation.Archive -> Icons.Default.Archive
                            is NavLocation.Analyzer -> Icons.Default.Info
                        },
                        contentDescription = item.name
                    )
                },
                label = { Text(item.name) }
            )
        }
    }
}

@Composable
fun PaneView(
    paneId: PaneId,
    appViewModel: AppViewModel,
    modifier: Modifier = Modifier
) {
    val panes by appViewModel.panes.collectAsState()
    val state = panes[paneId] ?: return
    val otherPane = if (paneId == PaneId.A) PaneId.B else PaneId.A
    val otherUri = panes[otherPane]?.currentUri
    val error = state.error

    Column(modifier = modifier.fillMaxSize().clickable { appViewModel.setActivePane(paneId) }) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                ) {
                    IconButton(onClick = { appViewModel.goBack(paneId) }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Text(
                        text = state.currentUri ?: "Root",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (state.isMultiSelect) {
                        IconButton(onClick = { appViewModel.clearSelection(paneId) }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear selection")
                        }
                    }
                }
                if (state.isMultiSelect) {
                    SelectionToolbar(
                        count = state.selectedUris.size,
                        canCrossPane = otherUri != null,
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
                        onDelete = { appViewModel.confirmDelete(state.selectedUris) }
                    )
                }
            }
        }

        when {
            state.isLoading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            error != null -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = error,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(16.dp)
                )
            }
            else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(state.entries) { entry ->
                    EntryRow(
                        entry = entry,
                        selected = state.selectedUris.contains(entry.uri),
                        onClick = {
                            if (entry.isDirectory) appViewModel.navigateTo(paneId, entry.uri, entry.name)
                            else appViewModel.openViewer(entry)
                        },
                        onLongClick = { appViewModel.toggleSelect(paneId, entry.uri) },
                        onInfo = { appViewModel.showInspector(entry) }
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
    onInfo: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            if (entry.isDirectory) Icons.Default.Folder else Icons.Default.Description,
            contentDescription = null,
            tint = if (entry.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(36.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            Text(
                if (entry.isDirectory) "Folder" else formatBytes(entry.sizeBytes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        when {
            selected -> Icon(Icons.Default.CheckCircle, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary)
            !entry.isDirectory -> IconButton(onClick = onInfo) {
                Icon(Icons.Default.Info, contentDescription = "Details", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SelectionToolbar(
    count: Int,
    canCrossPane: Boolean,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onZip: () -> Unit,
    onExtract: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("$count selected", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
        IconButton(onClick = onCopy, enabled = canCrossPane) {
            Icon(Icons.Default.ContentCopy, contentDescription = "Copy to other pane")
        }
        IconButton(onClick = onMove, enabled = canCrossPane) {
            Icon(Icons.AutoMirrored.Filled.Forward, contentDescription = "Move to other pane")
        }
        IconButton(onClick = onZip) { Icon(Icons.Default.Archive, contentDescription = "Zip selection") }
        IconButton(onClick = onExtract) { Icon(Icons.Default.Unarchive, contentDescription = "Extract zip") }
        IconButton(onClick = onRename) { Icon(Icons.Default.Edit, contentDescription = "Rename") }
        IconButton(onClick = onDelete) {
            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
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
            Box(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                AsyncImage(
                    model = state.uri,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize().graphicsLayer(scaleX = state.zoom, scaleY = state.zoom),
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
                        style = MaterialTheme.typography.labelMedium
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
            var text by remember(state.uri) { mutableStateOf<String?>(null) }
            LaunchedEffect(state.uri) { text = appViewModel.loadTextPreview(state.uri) }
            Box(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                val content = text
                when {
                    content == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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
                            IconButton(onClick = { appViewModel.dismissViewer() }) {
                                Icon(Icons.Default.Close, contentDescription = "Close")
                            }
                        }
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            val lines = content.lines()
                            itemsIndexed(lines) { index, line ->
                                Row(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        "${index + 1}",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        textAlign = TextAlign.End,
                                        modifier = Modifier.width(48.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        line,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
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
    modifier: Modifier = Modifier
) {
    val error = state.error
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
                    CircularProgressIndicator()
                }
                error != null -> Text(error, color = MaterialTheme.colorScheme.error)
                else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(state.rows) { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(row.name, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                formatBytes(row.sizeBytes),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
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