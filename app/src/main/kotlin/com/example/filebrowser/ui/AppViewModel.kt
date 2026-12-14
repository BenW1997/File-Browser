package com.example.filebrowser.ui

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.filebrowser.R
import com.example.filebrowser.data.ops.*
import com.example.filebrowser.data.storage.*
import com.example.filebrowser.domain.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppViewModel(
    private val appContext: Context,
    private val fileOps: FileOps,
    private val local: LocalProvider,
    private val saf: SafProvider,
    private val prefs: SharedPreferences,
    private val trashRepo: TrashRepository
) : ViewModel() {

    private val internalRoot = "file:///storage/emulated/0"

    private fun browseProvider(uri: String): StorageProvider? = when {
        uri.startsWith("file://") -> local
        uri.startsWith("content://") -> saf
        else -> null
    }

    private fun initialState(uri: String) = PaneUiState(
        stack = listOf(PaneNode(uri, "Internal")),
        index = 0,
        currentUri = uri,
        entries = emptyList()
    )

    private val _panes = MutableStateFlow<Map<PaneId, PaneUiState>>(
        mapOf(PaneId.A to initialState(internalRoot), PaneId.B to initialState(internalRoot))
    )
    val panes: StateFlow<Map<PaneId, PaneUiState>> = _panes.asStateFlow()

    private val _limitedMode = MutableStateFlow(false)
    val limitedMode: StateFlow<Boolean> = _limitedMode.asStateFlow()

    private val _pickedRoots = MutableStateFlow(readPickedRoots())
    val pickedRoots: StateFlow<List<PaneNode>> = _pickedRoots.asStateFlow()

    private fun readPickedRoots(): List<PaneNode> {
        val raw = prefs.getString("picked_root_names", null) ?: return emptyList()
        return raw.split('\u001E').mapNotNull { entry ->
            val parts = entry.split('\u001F')
            if (parts.size == 2) PaneNode(uri = parts[1], name = parts[0]) else null
        }
    }

    fun enterLimitedMode() {
        _limitedMode.value = true
        val reset: (PaneUiState) -> PaneUiState = { pane ->
            pane.copy(stack = emptyList(), index = 0, currentUri = null, entries = emptyList(), selectedUris = emptySet(), isMultiSelect = false)
        }
        updatePane(PaneId.A, reset)
        updatePane(PaneId.B, reset)
    }

    fun addPickedRoot(uri: String, name: String) {
        val current = _pickedRoots.value.toMutableList()
        if (current.none { it.uri == uri }) {
            current.add(PaneNode(uri, name))
            _pickedRoots.value = current
            val raw = current.joinToString("\u001E") { "${it.name}\u001F${it.uri}" }
            prefs.edit().putString("picked_root_names", raw).apply()
        }
    }

    private val _activePane = MutableStateFlow(PaneId.A)
    val activePane: StateFlow<PaneId> = _activePane.asStateFlow()

    private val _opProgress = MutableStateFlow<OpProgress?>(null)
    val opProgress: StateFlow<OpProgress?> = _opProgress.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun consumeMessage() { _message.value = null }

    fun showMessage(msg: String) { _message.value = msg }

    private val _inspector = MutableStateFlow<InspectorState>(InspectorState.Idle)
    val inspector: StateFlow<InspectorState> = _inspector.asStateFlow()

    private val _viewer = MutableStateFlow<ViewerState>(ViewerState.Idle)
    val viewer: StateFlow<ViewerState> = _viewer.asStateFlow()

    private val _analyzer = MutableStateFlow<AnalyzerUiState?>(null)
    val analyzer: StateFlow<AnalyzerUiState?> = _analyzer.asStateFlow()

    private val _deleteConfirmVisible = MutableStateFlow(false)
    val deleteConfirmVisible: StateFlow<Boolean> = _deleteConfirmVisible.asStateFlow()
    private val _pendingDeleteEntries = MutableStateFlow<List<FileEntry>>(emptyList())
    val pendingDeleteEntries: StateFlow<List<FileEntry>> = _pendingDeleteEntries.asStateFlow()

    private val _renameDialogVisible = MutableStateFlow(false)
    val renameDialogVisible: StateFlow<Boolean> = _renameDialogVisible.asStateFlow()
    private val _renameText = MutableStateFlow("")
    val renameText: StateFlow<String> = _renameText.asStateFlow()
    private val _pendingRename = MutableStateFlow<Pair<FileEntry?, String?>>(null to null)

    private val _createDialogVisible = MutableStateFlow(false)
    val createDialogVisible: StateFlow<Boolean> = _createDialogVisible.asStateFlow()
    private val _createIsFolder = MutableStateFlow(true)
    val createIsFolder: StateFlow<Boolean> = _createIsFolder.asStateFlow()
    private val _createName = MutableStateFlow("")
    val createName: StateFlow<String> = _createName.asStateFlow()

    private val _zipDialogVisible = MutableStateFlow(false)
    val zipDialogVisible: StateFlow<Boolean> = _zipDialogVisible.asStateFlow()
    private val _zipName = MutableStateFlow("")
    val zipName: StateFlow<String> = _zipName.asStateFlow()

    private val _theme = MutableStateFlow(prefs.getBoolean("theme_dark", false))
    val theme: StateFlow<Boolean> = _theme.asStateFlow()

    private val _forceSinglePane = MutableStateFlow(prefs.getBoolean("force_single_pane", false))
    val forceSinglePane: StateFlow<Boolean> = _forceSinglePane.asStateFlow()

    private val _permissions = MutableStateFlow(false)
    val permissions: StateFlow<Boolean> = _permissions.asStateFlow()

    private val _trashItems = MutableStateFlow<List<TrashItem>>(emptyList())
    val trashItems: StateFlow<List<TrashItem>> = _trashItems.asStateFlow()

    private val activeJobs = mutableMapOf<String, Job>()
    private val folderCountJobs = mutableMapOf<PaneId, Job>()

    init {
        restoreUiState()
        observeTrash()
        // Load the initial panes so the app does not render "folder is empty" on first open.
        viewModelScope.launch(Dispatchers.IO) {
            _panes.value.forEach { (pane, state) -> state.currentUri?.let { fetchEntries(pane, it) } }
        }
    }

    private fun restoreUiState() {
        _activePane.value = if (prefs.getString("active_pane", "A") == "B") PaneId.B else PaneId.A
        val a = readPaneState(PaneId.A) ?: initialState(internalRoot)
        val b = readPaneState(PaneId.B) ?: initialState(internalRoot)
        _panes.value = mapOf(PaneId.A to a, PaneId.B to b)
    }

    private fun paneKey(pane: PaneId) = "pane_${pane.name}"

    private fun readPaneState(pane: PaneId): PaneUiState? {
        val raw = prefs.getString(paneKey(pane), null) ?: return null
        val parts = raw.split('\u001F')
        if (parts.size != 5) return null
        val stack = parts[0].split('\u001E').mapNotNull { node ->
            val np = node.split('\u001F')
            if (np.size == 2) PaneNode(uri = np[1], name = np[0]) else null
        }
        if (stack.isEmpty()) return null
        val fields = SortField.values()
        val orders = SortOrder.values()
        val fieldIdx = parts[3].toIntOrNull() ?: 0
        val orderIdx = parts[4].toIntOrNull() ?: 0
        return PaneUiState(
            stack = stack,
            index = (parts[1].toIntOrNull() ?: 0).coerceIn(0, stack.lastIndex),
            currentUri = parts[2].ifEmpty { null },
            entries = emptyList(),
            sort = SortSpec(
                field = if (fieldIdx in fields.indices) fields[fieldIdx] else SortField.NAME,
                order = if (orderIdx in orders.indices) orders[orderIdx] else SortOrder.ASC,
            ),
        )
    }

    private fun persistUiState() {
        _panes.value.forEach { (pane, state) ->
            val stackRaw = state.stack.joinToString("\u001E") { "${it.name}\u001F${it.uri}" }
            val raw = listOf(
                stackRaw,
                state.index.toString(),
                state.currentUri ?: "",
                state.sort.field.ordinal.toString(),
                state.sort.order.ordinal.toString(),
            ).joinToString("\u001F")
            prefs.edit().putString(paneKey(pane), raw).apply()
        }
        prefs.edit().putString("active_pane", _activePane.value.name).apply()
    }

    private fun observeTrash() {
        trashRepo.getTrashItems()
            .onEach { _trashItems.value = it }
            .launchIn(viewModelScope)
    }

    // ----- Navigation -----

    fun setActivePane(pane: PaneId) {
        _activePane.value = pane
        persistUiState()
    }

    fun setSort(pane: PaneId, field: SortField, order: SortOrder) {
        updatePane(pane) { it.copy(sort = it.sort.copy(field = field, order = order)) }
        persistUiState()
    }

    fun setFilterQuery(pane: PaneId, query: String) {
        updatePane(pane) { it.copy(filterQuery = query) }
        refreshSearch(pane)
    }

    fun setSearchOptions(pane: PaneId, regex: Boolean, recursive: Boolean) {
        updatePane(pane) { it.copy(searchState = it.searchState.copy(regex = regex, recursive = recursive, isActive = recursive)) }
        refreshSearch(pane)
    }

    private val searchJobs = mutableMapOf<PaneId, Job>()

    /** Debounced recursive search; plain (non-recursive) filtering stays in the UI layer. */
    private fun refreshSearch(pane: PaneId) {
        searchJobs[pane]?.cancel()
        val state = _panes.value[pane] ?: return
        val uri = state.currentUri
        val query = state.filterQuery.trim()
        if (uri == null || !state.searchState.recursive || query.isEmpty()) {
            updatePane(pane) { it.copy(searchResults = null) }
            return
        }
        searchJobs[pane] = viewModelScope.launch(Dispatchers.IO) {
            delay(250)
            val results = fileOps.searchEntries(uri, query, state.searchState.regex, true)
            if (coroutineContext.isActive) updatePane(pane) { it.copy(searchResults = results) }
        }
    }

    fun openAnalyzer(pane: PaneId) {
        runAnalyzer(pane, _panes.value[pane]?.currentUri ?: internalRoot)
    }

    fun navigateTo(pane: PaneId, uri: String, name: String) {
        searchJobs[pane]?.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            val state = _panes.value[pane] ?: return@launch
            val newNode = PaneNode(uri, name)
            val newStack = state.stack.take(state.index + 1) + newNode
            updatePane(pane) {
                it.copy(
                    stack = newStack,
                    index = newStack.lastIndex,
                    currentUri = uri,
                    isLoading = true,
                    error = null,
                    selectedUris = emptySet(),
                    isMultiSelect = false,
                    filterQuery = "",
                    searchResults = null
                )
            }
            persistUiState()
            fetchEntries(pane, uri)
        }
    }

    fun goBack(pane: PaneId) {
        val state = _panes.value[pane] ?: return
        if (state.index > 0) {
            searchJobs[pane]?.cancel()
            val prev = state.stack[state.index - 1]
            updatePane(pane) { it.copy(index = state.index - 1, currentUri = prev.uri, filterQuery = "", searchResults = null) }
            persistUiState()
            viewModelScope.launch(Dispatchers.IO) { fetchEntries(pane, prev.uri) }
        }
    }

    fun goForward(pane: PaneId) {
        val state = _panes.value[pane] ?: return
        if (state.index < state.stack.lastIndex) {
            searchJobs[pane]?.cancel()
            val next = state.stack[state.index + 1]
            updatePane(pane) { it.copy(index = state.index + 1, currentUri = next.uri, filterQuery = "", searchResults = null) }
            persistUiState()
            viewModelScope.launch(Dispatchers.IO) { fetchEntries(pane, next.uri) }
        }
    }

    fun backPressed() {
        when {
            _viewer.value !is ViewerState.Idle -> dismissViewer()
            _inspector.value !is InspectorState.Idle -> dismissInspector()
            _analyzer.value != null -> dismissAnalyzer()
            else -> {
                val pane = _activePane.value
                val state = _panes.value[pane]
                when {
                    state?.isMultiSelect == true -> clearSelection(pane)
                    (state?.index ?: 0) > 0 -> goBack(pane)
                }
            }
        }
    }

    val canHandleBack: StateFlow<Boolean> = combine(
        _viewer, _inspector, _analyzer, _panes, _activePane
    ) { viewer, inspector, analyzer, panes, activePane ->
        viewer !is ViewerState.Idle ||
            inspector !is InspectorState.Idle ||
            analyzer != null ||
            panes[activePane]?.let { it.isMultiSelect || it.index > 0 } == true
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private suspend fun fetchEntries(pane: PaneId, uri: String) {
        folderCountJobs[pane]?.cancel()
        updatePane(pane) { it.copy(isLoading = true, error = null, folderCounts = emptyMap()) }
        try {
            val entries = browseProvider(uri)?.list(uri) ?: emptyList()
            updatePane(pane) { it.copy(entries = entries, isLoading = false, currentUri = uri) }
            refreshFolderCounts(pane, entries)
        } catch (e: Exception) {
            updatePane(pane) { it.copy(isLoading = false, error = e.localizedMessage) }
        }
    }

    /** Counts children of each folder row asynchronously; rows fill in as counts arrive. */
    private fun refreshFolderCounts(pane: PaneId, entries: List<FileEntry>) {
        folderCountJobs[pane]?.cancel()
        val dirs = entries.filter { it.isDirectory }
        if (dirs.isEmpty()) return
        folderCountJobs[pane] = viewModelScope.launch(Dispatchers.IO) {
            coroutineScope {
                dirs.map { dir ->
                    async {
                        val children = runCatching { browseProvider(dir.uri)?.list(dir.uri) }.getOrNull()
                        if (children != null) {
                            val folders = children.count { it.isDirectory }
                            updatePane(pane) {
                                it.copy(folderCounts = it.folderCounts + (dir.uri to FolderCounts(folders, children.size - folders)))
                            }
                        }
                    }
                }.awaitAll()
            }
        }
    }

    fun retryPane(pane: PaneId) {
        val uri = _panes.value[pane]?.currentUri ?: return
        viewModelScope.launch(Dispatchers.IO) { fetchEntries(pane, uri) }
    }

    // ----- Selection -----

    fun toggleSelect(pane: PaneId, uri: String) {
        updatePane(pane) { state ->
            val newSelection =
                if (state.selectedUris.contains(uri)) state.selectedUris - uri else state.selectedUris + uri
            state.copy(selectedUris = newSelection, isMultiSelect = newSelection.isNotEmpty())
        }
    }

    fun selectAll(pane: PaneId) {
        updatePane(pane) { it.copy(selectedUris = (it.searchResults ?: it.entries).map { e -> e.uri }.toSet(), isMultiSelect = true) }
    }

    fun clearSelection(pane: PaneId) {
        updatePane(pane) { it.copy(selectedUris = emptySet(), isMultiSelect = false) }
    }

    // ----- File operations -----

    private fun launchFileOp(tag: String, block: suspend () -> Unit) {
        if (activeJobs[tag]?.isActive == true) {
            _message.value = appContext.getString(R.string.operation_already_running)
            return
        }
        activeJobs[tag] = viewModelScope.launch(Dispatchers.IO) {
            try {
                block()
            } catch (e: Exception) {
                _opProgress.value = null
                _message.value = e.localizedMessage ?: appContext.getString(R.string.operation_failed)
                return@launch
            }
            _opProgress.value = null
        }
    }

    fun dismissOpProgress() { _opProgress.value = null }

    private fun selectedEntries(pane: PaneId): List<FileEntry> {
        val state = _panes.value[pane] ?: return emptyList()
        val source = state.searchResults ?: state.entries
        return source.filter { state.selectedUris.contains(it.uri) }
    }

    fun copySelected(pane: PaneId, destUri: String) {
        val selected = selectedEntries(pane)
        if (selected.isEmpty()) return
        launchFileOp("copy") {
            fileOps.copyOrMove(selected, destUri, false).collect { _opProgress.value = it }
            _message.value = appContext.resources.getQuantityString(R.plurals.copied_items, selected.size, selected.size)
            fetchEntries(pane, _panes.value[pane]?.currentUri ?: "")
        }
    }

    fun moveSelected(pane: PaneId, destUri: String) {
        val selected = selectedEntries(pane)
        if (selected.isEmpty()) return
        launchFileOp("move") {
            fileOps.copyOrMove(selected, destUri, true).collect { _opProgress.value = it }
            _message.value = appContext.resources.getQuantityString(R.plurals.moved_items, selected.size, selected.size)
            fetchEntries(pane, _panes.value[pane]?.currentUri ?: "")
        }
    }

    fun zipSelected(pane: PaneId, baseName: String? = null) {
        val selected = selectedEntries(pane)
        if (selected.isEmpty()) return
        val dest = _panes.value[pane]?.currentUri ?: return
        launchFileOp("zip") {
            fileOps.zip(selected, dest, baseName).collect { _opProgress.value = it }
            _message.value = appContext.getString(R.string.archive_created)
            fetchEntries(pane, dest)
        }
    }

    fun showZipDialog() {
        _zipName.value = ""
        _zipDialogVisible.value = true
    }

    fun onZipTextChange(text: String) { _zipName.value = text }

    fun dismissZip() { _zipDialogVisible.value = false }

    fun executeZip(pane: PaneId) {
        val name = _zipName.value.trim().ifEmpty { null }
        _zipDialogVisible.value = false
        zipSelected(pane, name)
    }

    fun extractZip(pane: PaneId, zipUri: String) {
        val dest = _panes.value[pane]?.currentUri ?: return
        launchFileOp("extract") {
            fileOps.extract(zipUri, null, dest).collect { _opProgress.value = it }
            _message.value = appContext.getString(R.string.extraction_complete)
            fetchEntries(pane, dest)
        }
    }

    fun startRename(entry: FileEntry) {
        _pendingRename.value = entry to entry.name
        _renameText.value = entry.name
        _renameDialogVisible.value = true
    }

    fun executeRename(newName: String, pane: PaneId) {
        val entry = _pendingRename.value.first
        _renameDialogVisible.value = false
        if (entry == null || newName.isBlank()) return
        launchFileOp("rename") {
            val result = fileOps.batchRename(listOf(RenamePlan(entry.uri, newName)))
            val errMsg = result.errorMessage
            if (errMsg != null) _message.value = errMsg
            fetchEntries(pane, _panes.value[pane]?.currentUri ?: "")
        }
    }

    fun onRenameTextChange(text: String) { _renameText.value = text }
    fun dismissRename() {
        _renameDialogVisible.value = false
        _pendingRename.value = null to null
    }

    fun showCreateDialog(isFolder: Boolean) {
        _createIsFolder.value = isFolder
        _createName.value = ""
        _createDialogVisible.value = true
    }

    fun onCreateTextChange(text: String) { _createName.value = text }

    fun dismissCreate() { _createDialogVisible.value = false }

    fun executeCreate(pane: PaneId) {
        val name = _createName.value.trim()
        if (name.isEmpty()) return
        val parentUri = _panes.value[pane]?.currentUri
        val isFolder = _createIsFolder.value
        _createDialogVisible.value = false
        if (parentUri == null) {
            _message.value = appContext.getString(R.string.cannot_create_location)
            return
        }
        launchFileOp("create") {
            val provider = browseProvider(parentUri)
            val result = if (isFolder) provider?.createDirectory(parentUri, name) else provider?.createFile(parentUri, name)
            when {
                result == null -> _message.value = appContext.getString(R.string.cannot_create_location)
                result is StorageResult.Err -> _message.value = result.message
                else -> {
                    fetchEntries(pane, parentUri)
                    _message.value = if (isFolder) "Created folder \"$name\"" else "Created file \"$name\""
                }
            }
        }
    }

    fun confirmDelete(entries: List<FileEntry>) {
        _pendingDeleteEntries.value = entries
        _deleteConfirmVisible.value = true
    }

    fun executeDelete(pane: PaneId) {
        val entries = _pendingDeleteEntries.value
        val currentUri = _panes.value[pane]?.currentUri
        _deleteConfirmVisible.value = false
        _pendingDeleteEntries.value = emptyList()
        if (entries.isEmpty()) return
        launchFileOp("delete") {
            val localEntries = entries.filter { it.uri.startsWith("file://") }
            val safEntries = entries.filter { !it.uri.startsWith("file://") }
            val errors = mutableListOf<String>()
            var trashed = 0
            if (localEntries.isNotEmpty()) {
                val outcome = fileOps.moveToTrash(localEntries)
                trashRepo.addAll(outcome.moved)
                trashed = outcome.moved.size
                errors.addAll(outcome.errors)
            }
            safEntries.forEach { entry ->
                val errMsg = browseProvider(entry.uri)?.delete(entry.uri)?.errorMessage
                if (errMsg != null) errors.add(errMsg)
            }
            val inspected = (_inspector.value as? InspectorState.Loaded)?.entry
            if (inspected != null && entries.any { it.uri == inspected.uri }) dismissInspector()
            when {
                errors.isNotEmpty() -> _message.value = appContext.getString(R.string.deleted_with_errors, errors.joinToString())
                safEntries.isNotEmpty() -> _message.value = appContext.resources.getQuantityString(R.plurals.permanently_deleted, safEntries.size, safEntries.size)
                trashed > 0 -> _message.value = appContext.resources.getQuantityString(R.plurals.moved_items, trashed, trashed)
            }
            if (currentUri != null) fetchEntries(pane, currentUri)
        }
    }

    fun cancelDelete() {
        _deleteConfirmVisible.value = false
        _pendingDeleteEntries.value = emptyList()
    }

    // ----- Inspector -----

    private var inspectorJob: Job? = null

    fun showInspector(entry: FileEntry) {
        inspectorJob?.cancel()
        inspectorJob = viewModelScope.launch(Dispatchers.IO) {
            _inspector.value = InspectorState.Loading
            try {
                val details = browseProvider(entry.uri)?.details(entry.uri)
                if (details == null) {
                    if (coroutineContext.isActive) _inspector.value = InspectorState.Error("Could not read details for ${entry.name}")
                    return@launch
                }
                if (entry.isDirectory) {
                    val count = browseProvider(entry.uri)?.list(entry.uri)?.size ?: 0
                    if (coroutineContext.isActive) _inspector.value = InspectorState.Loaded(entry, details, emptyMap(), hashesComputing = false, folderItemCount = count)
                    val size = fileOps.directorySize(entry.uri)
                    if (coroutineContext.isActive) _inspector.value = InspectorState.Loaded(entry, details, emptyMap(), hashesComputing = false, folderItemCount = count, folderSizeBytes = size)
                } else {
                    if (coroutineContext.isActive) _inspector.value = InspectorState.Loaded(entry, details, emptyMap(), hashesComputing = true)
                    val hashes = computeHashes(entry)
                    if (coroutineContext.isActive) _inspector.value = InspectorState.Loaded(entry, details, hashes, hashesComputing = false)
                }
            } catch (e: Exception) {
                if (coroutineContext.isActive) _inspector.value = InspectorState.Error(e.localizedMessage ?: "Could not read details")
            }
        }
    }

    private suspend fun computeHashes(entry: FileEntry): Map<String, String> {
        if (entry.isDirectory || entry.sizeBytes <= 0L) return emptyMap()
        return try {
            mapOf(
                HashAlgorithm.MD5.displayName to fileOps.computeHash(entry.uri, HashAlgorithm.MD5),
                HashAlgorithm.SHA256.displayName to fileOps.computeHash(entry.uri, HashAlgorithm.SHA256)
            )
        } catch (e: Exception) {
            emptyMap()
        }
    }

    fun dismissInspector() {
        inspectorJob?.cancel()
        _inspector.value = InspectorState.Idle
    }

    // ----- Viewer -----

    fun openViewer(entry: FileEntry) {
        when {
            entry.mimeType.startsWith("image/") -> _viewer.value = ViewerState.Image(entry.uri, 1f)
            entry.isProbablyText() -> _viewer.value = ViewerState.Text(entry.uri, true, false)
        }
    }

    fun dismissViewer() { _viewer.value = ViewerState.Idle }

    fun setViewerZoom(zoom: Float) {
        val current = _viewer.value
        if (current is ViewerState.Image) _viewer.value = current.copy(zoom = zoom.coerceIn(0.5f, 5f))
    }

    fun toggleViewerWrap() {
        val current = _viewer.value
        if (current is ViewerState.Text) _viewer.value = current.copy(wrap = !current.wrap)
    }

    suspend fun loadTextPreview(uri: String, maxBytes: Int = 262_144): TextPreview? = withContext(Dispatchers.IO) {
        runCatching {
            val stream = browseProvider(uri)?.openInput(uri)
            stream?.use { input ->
                val buffer = ByteArray(maxBytes + 1)
                var read = 0
                while (read < buffer.size) {
                    val n = input.read(buffer, read, buffer.size - read)
                    if (n == -1) break
                    read += n
                }
                val truncated = read > maxBytes
                val text = String(buffer, 0, minOf(read, maxBytes), Charsets.UTF_8)
                TextPreview(text, truncated)
            }
        }.getOrNull()
    }

    // ----- Analyzer -----

    private var analyzerJob: Job? = null

    fun runAnalyzer(pane: PaneId, uri: String) {
        analyzerJob?.cancel()
        _analyzer.value = AnalyzerUiState(dirUri = uri, isComputing = true, rows = emptyList(), error = null)
        analyzerJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val rows = fileOps.folderSizes(uri)
                if (coroutineContext.isActive) _analyzer.value = AnalyzerUiState(dirUri = uri, isComputing = false, rows = rows, error = null)
            } catch (e: Exception) {
                if (coroutineContext.isActive) _analyzer.value = AnalyzerUiState(dirUri = uri, isComputing = false, rows = emptyList(), error = e.localizedMessage)
            }
        }
    }

    fun dismissAnalyzer() {
        analyzerJob?.cancel()
        _analyzer.value = null
    }

    // ----- Trash -----

    private val _trashVisible = MutableStateFlow(false)
    val trashVisible: StateFlow<Boolean> = _trashVisible.asStateFlow()

    fun openTrash() { _trashVisible.value = true }

    fun dismissTrash() { _trashVisible.value = false }

    fun restoreTrashItem(item: TrashItem) {
        launchFileOp("restore") {
            val errMsg = fileOps.restoreFromTrash(item).errorMessage
            if (errMsg != null) {
                _message.value = errMsg
            } else {
                trashRepo.remove(item.id)
                _message.value = appContext.getString(R.string.restored)
                val pane = _activePane.value
                fetchEntries(pane, _panes.value[pane]?.currentUri ?: internalRoot)
            }
        }
    }

    fun deleteForever(item: TrashItem) {
        launchFileOp("trash_delete") {
            val errMsg = fileOps.deleteFromTrash(item).errorMessage
            if (errMsg != null) _message.value = errMsg else trashRepo.remove(item.id)
        }
    }

    fun emptyTrash() {
        val items = _trashItems.value
        if (items.isEmpty()) return
        launchFileOp("trash_empty") {
            items.forEach { fileOps.deleteFromTrash(it) }
            trashRepo.clear()
            _message.value = appContext.getString(R.string.trash_cleared)
        }
    }

    // ----- Misc -----

    fun toggleTheme() {
        _theme.value = !_theme.value
        prefs.edit().putBoolean("theme_dark", _theme.value).apply()
    }

    fun togglePaneMode() {
        _forceSinglePane.value = !_forceSinglePane.value
        prefs.edit().putBoolean("force_single_pane", _forceSinglePane.value).apply()
    }
    fun setPermissions(granted: Boolean) {
        val wasGranted = _permissions.value
        _permissions.value = granted
        // Storage access just became available: load any panes that were never
        // fetched (first launch with access already granted, or after granting in Settings).
        if (granted && !wasGranted) {
            viewModelScope.launch(Dispatchers.IO) {
                _panes.value.forEach { (pane, state) ->
                    val uri = state.currentUri
                    if (uri != null && state.entries.isEmpty() && !state.isLoading && state.error == null) {
                        fetchEntries(pane, uri)
                    }
                }
            }
        }
    }

    private fun updatePane(pane: PaneId, transform: (PaneUiState) -> PaneUiState) {
        _panes.value = _panes.value.toMutableMap().apply {
            put(pane, transform(_panes.value[pane]!!))
        }
    }

    override fun onCleared() {
        super.onCleared()
        activeJobs.values.forEach { it.cancel() }
    }

    companion object {
        fun factory(app: Application): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val prefs = app.getSharedPreferences("file_browser_prefs", Context.MODE_PRIVATE)
                val trash = TrashRepository(prefs)
                val local = LocalProvider()
                val saf = SafProvider(app)
                val ops = FileOps(mapOf("local" to local, "saf" to saf))
                return AppViewModel(app, ops, local, saf, prefs, trash) as T
            }
        }
    }
}