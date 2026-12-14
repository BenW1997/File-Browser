package com.example.filebrowser

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import androidx.activity.ComponentActivity
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import android.content.ActivityNotFoundException
import androidx.documentfile.provider.DocumentFile
import androidx.core.content.FileProvider
import java.io.File
import com.example.filebrowser.data.storage.FileEntry
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.ViewModelProvider
import com.example.filebrowser.R
import com.example.filebrowser.domain.model.*
import com.example.filebrowser.ui.AppViewModel
import com.example.filebrowser.ui.components.*
import com.example.filebrowser.ui.theme.FileBrowserTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val appViewModel: AppViewModel = viewModel(factory = AppViewModel.factory(application))
            val theme by appViewModel.theme.collectAsState()
            FileBrowserTheme(darkTheme = !theme, useOledTheme = true) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppContent(appViewModel)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val appViewModel = ViewModelProvider(this, AppViewModel.factory(application))
            .get(AppViewModel::class.java)
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
        appViewModel.setPermissions(granted)
    }
}

@Composable
private fun AppContent(appViewModel: AppViewModel) {
    val permissions by appViewModel.permissions.collectAsState()
    val limitedMode by appViewModel.limitedMode.collectAsState()
    val context = LocalContext.current

    // Seed the gate from the actual OS permission state so an already-granted
    // MANAGE_EXTERNAL_STORAGE is not re-prompted on every launch.
    LaunchedEffect(Unit) {
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
        if (granted) appViewModel.setPermissions(true)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
        appViewModel.setPermissions(granted)
    }

    if (!permissions && !limitedMode) {
        PermissionGate(
            onGrant = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    )
                    permissionLauncher.launch(intent)
                } else {
                    appViewModel.setPermissions(true)
                }
            },
            onLimited = { appViewModel.enterLimitedMode() }
        )
    } else {
        MainContent(appViewModel)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainContent(appViewModel: AppViewModel) {
    val activePane by appViewModel.activePane.collectAsState()
    val panes by appViewModel.panes.collectAsState()
    val activeSort = panes[activePane]?.sort
    val inspector by appViewModel.inspector.collectAsState()
    val viewer by appViewModel.viewer.collectAsState()
    val analyzer by appViewModel.analyzer.collectAsState()
    val opProgress by appViewModel.opProgress.collectAsState()
    val deleteConfirmVisible by appViewModel.deleteConfirmVisible.collectAsState()
    val pendingDeleteEntries by appViewModel.pendingDeleteEntries.collectAsState()
    val renameDialogVisible by appViewModel.renameDialogVisible.collectAsState()
    val renameText by appViewModel.renameText.collectAsState()
    val createDialogVisible by appViewModel.createDialogVisible.collectAsState()
    val createIsFolder by appViewModel.createIsFolder.collectAsState()
    val createName by appViewModel.createName.collectAsState()
    val message by appViewModel.message.collectAsState()
    val canHandleBack by appViewModel.canHandleBack.collectAsState()
    val theme by appViewModel.theme.collectAsState()
    val forceSinglePane by appViewModel.forceSinglePane.collectAsState()
    val trashVisible by appViewModel.trashVisible.collectAsState()
    val trashItems by appViewModel.trashItems.collectAsState()
    val zipDialogVisible by appViewModel.zipDialogVisible.collectAsState()
    val zipName by appViewModel.zipName.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(message) {
        val msg = message
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            appViewModel.consumeMessage()
        }
    }

    BackHandler(enabled = canHandleBack) { appViewModel.backPressed() }

    val context = LocalContext.current
    val onOpenExternal: (FileEntry) -> Unit = { entry ->
        val uri = if (entry.uri.startsWith("content://")) {
            Uri.parse(entry.uri)
        } else {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(entry.uri.removePrefix("file://")))
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, entry.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            appViewModel.showMessage(context.getString(R.string.no_app_to_open))
        }
    }

    val onShare: (FileEntry) -> Unit = { entry ->
        val uri = if (entry.uri.startsWith("content://")) {
            Uri.parse(entry.uri)
        } else {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(entry.uri.removePrefix("file://")))
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            setDataAndType(uri, entry.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            appViewModel.showMessage(context.getString(R.string.no_app_to_share))
        }
    }

    var pendingPickPane by remember { mutableStateOf<PaneId?>(null) }
    val treeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        val pane = pendingPickPane
        if (treeUri != null && pane != null) {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
            val name = DocumentFile.fromTreeUri(context, treeUri)?.name ?: treeUri.lastPathSegment ?: "Folder"
            appViewModel.addPickedRoot(treeUri.toString(), name)
            appViewModel.navigateTo(pane, treeUri.toString(), name)
        }
        pendingPickPane = null
    }
    val onAddFolder: (PaneId) -> Unit = { pane ->
        pendingPickPane = pane
        treeLauncher.launch(null)
    }

    var searchOpen by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                if (searchOpen) {
                    TextField(
                        value = panes[activePane]?.filterQuery ?: "",
                        onValueChange = { appViewModel.setFilterQuery(activePane, it) },
                        placeholder = { Text(stringResource(R.string.search_this_folder)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Text(
                        stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2
                    )
                }
            },
            actions = {
                var sortOpen by remember { mutableStateOf(false) }
                var createOpen by remember { mutableStateOf(false) }
                IconButton(onClick = { appViewModel.openAnalyzer(activePane) }) {
                    Icon(
                        Icons.Default.Analytics,
                        contentDescription = stringResource(R.string.storage_analyzer)
                    )
                }
                IconButton(onClick = { createOpen = true }) {
                    Icon(Icons.Default.Add, contentDescription = stringResource(R.string.create))
                }
                DropdownMenu(expanded = createOpen, onDismissRequest = { createOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.new_folder)) },
                        onClick = {
                            appViewModel.showCreateDialog(true)
                            createOpen = false
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.new_file)) },
                        onClick = {
                            appViewModel.showCreateDialog(false)
                            createOpen = false
                        }
                    )
                }
                IconButton(onClick = { sortOpen = true }) {
                    Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = stringResource(R.string.sort))
                }
                DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }) {
                    listOf(
                        stringResource(R.string.name) to SortField.NAME,
                        stringResource(R.string.size) to SortField.SIZE,
                        stringResource(R.string.date) to SortField.DATE,
                        stringResource(R.string.extension) to SortField.EXTENSION
                    ).forEach { (label, field) ->
                        DropdownMenuItem(
                            text = { Text(label) },
                            leadingIcon = if (activeSort?.field == field) {
                                { Icon(Icons.Default.Check, contentDescription = null) }
                            } else null,
                            onClick = {
                                appViewModel.setSort(activePane, field, activeSort?.order ?: SortOrder.ASC)
                                sortOpen = false
                            }
                        )
                    }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.ascending)) },
                        leadingIcon = if (activeSort?.order == SortOrder.ASC) {
                            { Icon(Icons.Default.Check, contentDescription = null) }
                        } else null,
                        onClick = {
                            appViewModel.setSort(activePane, activeSort?.field ?: SortField.NAME, SortOrder.ASC)
                            sortOpen = false
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.descending)) },
                        leadingIcon = if (activeSort?.order == SortOrder.DESC) {
                            { Icon(Icons.Default.Check, contentDescription = null) }
                        } else null,
                        onClick = {
                            appViewModel.setSort(activePane, activeSort?.field ?: SortField.NAME, SortOrder.DESC)
                            sortOpen = false
                        }
                    )
                }
                IconButton(onClick = {
                    searchOpen = !searchOpen
                    if (!searchOpen) appViewModel.setFilterQuery(activePane, "")
                }) {
                    Icon(
                        if (searchOpen) Icons.Default.Close else Icons.Default.Search,
                        contentDescription = if (searchOpen) stringResource(R.string.close_search) else stringResource(R.string.search)
                    )
                }
                IconButton(onClick = { appViewModel.toggleTheme() }) {
                    Icon(
                        if (theme) Icons.Default.DarkMode else Icons.Default.LightMode,
                        contentDescription = if (theme) stringResource(R.string.theme_dark) else stringResource(R.string.theme_light)
                    )
                }
                IconButton(onClick = { appViewModel.openTrash() }) {
                    Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.trash))
                }
                if (LocalConfiguration.current.screenWidthDp >= 600) {
                    IconButton(onClick = { appViewModel.togglePaneMode() }) {
                        Icon(
                            Icons.Default.ViewColumn,
                            contentDescription = stringResource(
                                if (forceSinglePane) R.string.pane_show_dual else R.string.pane_collapse_single
                            )
                        )
                    }
                }
            }
        )
        if (searchOpen) {
            val searchState = panes[activePane]?.searchState
            if (searchState != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = searchState.recursive,
                        onClick = { appViewModel.setSearchOptions(activePane, searchState.regex, !searchState.recursive) },
                        label = { Text(stringResource(R.string.search_recursive)) }
                    )
                    FilterChip(
                        selected = searchState.regex,
                        onClick = { appViewModel.setSearchOptions(activePane, !searchState.regex, searchState.recursive) },
                        label = { Text(stringResource(R.string.search_regex)) }
                    )
                }
            }
        }
        BoxWithConstraints(modifier = Modifier.fillMaxSize().weight(1f)) {
            val isCompact = maxWidth < 600.dp
            val showDualPane = maxWidth >= 600.dp && !forceSinglePane
            Column(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        if (showDualPane) {
                            PaneView(PaneId.A, appViewModel, showDualPane, onOpenExternal, onAddFolder, onShare, onRetry = { appViewModel.retryPane(PaneId.A) }, modifier = Modifier.weight(1f))
                            Spacer(
                                Modifier
                                    .width(1.dp)
                                    .fillMaxHeight()
                                    .background(MaterialTheme.colorScheme.outlineVariant)
                            )
                            PaneView(PaneId.B, appViewModel, showDualPane, onOpenExternal, onAddFolder, onShare, onRetry = { appViewModel.retryPane(PaneId.B) }, modifier = Modifier.weight(1f))
                        } else {
                            PaneView(activePane, appViewModel, showDualPane, onOpenExternal, onAddFolder, onShare, onRetry = { appViewModel.retryPane(activePane) }, modifier = Modifier.weight(1f))
                        }
                    }

                    if (inspector !is InspectorState.Idle) {
                        val inspectorEntry = (inspector as? InspectorState.Loaded)?.entry
                        if (isCompact) {
                            InspectorSheet(
                                state = inspector,
                                onDismiss = { appViewModel.dismissInspector() },
                                onRename = { inspectorEntry?.let { appViewModel.startRename(it) } },
                                onDelete = { inspectorEntry?.let { appViewModel.confirmDelete(listOf(it)) } },
                                onShare = { inspectorEntry?.let(onShare) }
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.scrim)
                                    .clickable { appViewModel.dismissInspector() }
                            )
                            InspectorView(
                                state = inspector,
                                onDismiss = { appViewModel.dismissInspector() },
                                onRename = { inspectorEntry?.let { appViewModel.startRename(it) } },
                                onDelete = { inspectorEntry?.let { appViewModel.confirmDelete(listOf(it)) } },
                                onShare = { inspectorEntry?.let(onShare) },
                                modifier = Modifier.align(Alignment.CenterEnd)
                            )
                        }
                    }

                    if (viewer !is ViewerState.Idle) {
                        ViewerOverlay(viewer, appViewModel, Modifier.align(Alignment.Center))
                    }

                    analyzer?.let { state ->
                        AnalyzerSheet(state, onDismiss = { appViewModel.dismissAnalyzer() }, onRetry = { appViewModel.runAnalyzer(activePane, state.dirUri) })
                    }

                    if (trashVisible) {
                        TrashSheet(
                            items = trashItems,
                            onDismiss = { appViewModel.dismissTrash() },
                            onRestore = { appViewModel.restoreTrashItem(it) },
                            onDeleteForever = { appViewModel.deleteForever(it) },
                            onEmptyTrash = { appViewModel.emptyTrash() }
                        )
                    }

                    opProgress?.let { progress ->
                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = MaterialTheme.shapes.medium
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        progress.status,
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (progress.bytesTotal > 0L) {
                                        Text(
                                            "(${progress.bytesDone}/${progress.bytesTotal})",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(onClick = { appViewModel.dismissOpProgress() }) {
                                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.dismiss))
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                if (progress.progress >= 0f) {
                                    LinearProgressIndicator(
                                        progress = { progress.progress.coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                } else {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }

                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }
            }
        }
    }

    if (deleteConfirmVisible) {
        val names = pendingDeleteEntries.map { it.name }
        val shown = if (names.size > 5) names.take(5) else names
        val suffix = if (names.size > 5) stringResource(R.string.and_n_more, names.size - 5) else ""
        AlertDialog(
            onDismissRequest = { appViewModel.cancelDelete() },
            title = { Text(LocalContext.current.resources.getQuantityString(R.plurals.delete_confirm_title, names.size, names.size)) },
            text = {
                Column {
                    Text("${shown.joinToString()}$suffix", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    if (pendingDeleteEntries.any { !it.uri.startsWith("file://") }) {
                        Text(stringResource(R.string.saf_permanent_warning), color = MaterialTheme.colorScheme.error)
                    } else {
                        Text(stringResource(R.string.moved_to_trash_note), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { appViewModel.executeDelete(activePane) }) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { appViewModel.cancelDelete() }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    if (renameDialogVisible) {
        AlertDialog(
            onDismissRequest = { appViewModel.dismissRename() },
            title = { Text(stringResource(R.string.rename)) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { appViewModel.onRenameTextChange(it) },
                    label = { Text(stringResource(R.string.new_name)) },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = { appViewModel.executeRename(renameText, activePane) }) { Text(stringResource(R.string.rename)) }
            },
            dismissButton = {
                TextButton(onClick = { appViewModel.dismissRename() }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    if (createDialogVisible) {
        AlertDialog(
            onDismissRequest = { appViewModel.dismissCreate() },
            title = { Text(if (createIsFolder) stringResource(R.string.new_folder) else stringResource(R.string.new_file)) },
            text = {
                OutlinedTextField(
                    value = createName,
                    onValueChange = { appViewModel.onCreateTextChange(it) },
                    label = { Text(stringResource(R.string.name)) },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = { appViewModel.executeCreate(activePane) }) { Text(stringResource(R.string.create)) }
            },
            dismissButton = {
                TextButton(onClick = { appViewModel.dismissCreate() }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    if (zipDialogVisible) {
        AlertDialog(
            onDismissRequest = { appViewModel.dismissZip() },
            title = { Text(stringResource(R.string.zip_selection)) },
            text = {
                OutlinedTextField(
                    value = zipName,
                    onValueChange = { appViewModel.onZipTextChange(it) },
                    label = { Text(stringResource(R.string.zip_name_label)) },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = { appViewModel.executeZip(activePane) }) { Text(stringResource(R.string.zip_action)) }
            },
            dismissButton = {
                TextButton(onClick = { appViewModel.dismissZip() }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}