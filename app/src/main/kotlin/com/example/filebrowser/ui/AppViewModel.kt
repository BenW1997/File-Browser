package com.example.filebrowser.ui

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.filebrowser.data.ops.*
import com.example.filebrowser.data.storage.*
import com.example.filebrowser.domain.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppViewModel(
    private val savedStateHandle: SavedStateHandle,
    private val fileOps: FileOps,
    private val storageProvider: StorageProvider,
    private val trashRepo: TrashRepository
) : ViewModel() {

    private val internalRoot = "file:///storage/emulated/0"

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

    private val _activePane = MutableStateFlow(PaneId.A)
    val activePane: StateFlow<PaneId> = _activePane.asStateFlow()

    private val _opProgress = MutableStateFlow<OpProgress?>(null)
    val opProgress: StateFlow<OpProgress?> = _opProgress.asStateFlow()

    private val _inspector = MutableStateFlow<InspectorState>(InspectorState.Idle)
    val inspector: StateFlow<InspectorState> = _inspector.asStateFlow()

    private val _viewer = MutableStateFlow<ViewerState>(ViewerState.Idle)
    val viewer: StateFlow<ViewerState> = _viewer.asStateFlow()

    private val _analyzer = MutableStateFlow<AnalyzerUiState?>(null)
    val analyzer: StateFlow<AnalyzerUiState?> = _analyzer.asStateFlow()

    private val _deleteConfirmVisible = MutableStateFlow(false)
    val deleteConfirmVisible: StateFlow<Boolean> = _deleteConfirmVisible.asStateFlow()
    private val _pendingDeleteUris = MutableStateFlow<Set<String>>(emptySet())

    private val _renameDialogVisible = MutableStateFlow(false)
    val renameDialogVisible: StateFlow<Boolean> = _renameDialogVisible.asStateFlow()
    private val _renameText = MutableStateFlow("")
    val renameText: StateFlow<String> = _renameText.asStateFlow()
    private val _pendingRename = MutableStateFlow<Pair<FileEntry?, String?>>(null to null)

    private val _theme = MutableStateFlow(false)
    val theme: StateFlow<Boolean> = _theme.asStateFlow()

    private val _permissions = MutableStateFlow(false)
    val permissions: StateFlow<Boolean> = _permissions.asStateFlow()

    private val _bookmarks = MutableStateFlow<List<String>>(emptyList())
    val bookmarks: StateFlow<List<String>> = _bookmarks.asStateFlow()
    private val _recent = MutableStateFlow<List<String>>(emptyList())
    val recent: StateFlow<List<String>> = _recent.asStateFlow()
    private val _trashItems = MutableStateFlow<List<TrashItem>>(emptyList())
    val trashItems: StateFlow<List<TrashItem>> = _trashItems.asStateFlow()

    private val activeJobs = mutableMapOf<String, Job>()

    val navItems: List<NavLocation> = listOf(
        NavLocation.Storage("Internal", internalRoot),
        NavLocation.Bookmark("Downloads", "$internalRoot/Download"),
        NavLocation.Recent("DCIM", "$internalRoot/DCIM"),
        NavLocation.Archive("Archives", internalRoot),
        NavLocation.Analyzer("Analyzer", internalRoot)
    )

    init {
        restoreState()
        observeTrash()
    }

    private fun restoreState() {
        _bookmarks.value = savedStateHandle.get<List<String>>("bookmarks") ?: emptyList()
        _recent.value = savedStateHandle.get<List<String>>("recent") ?: emptyList()
        _theme.value = savedStateHandle.get<Boolean>("theme") ?: false
        _permissions.value = savedStateHandle.get<Boolean>("permissions") ?: false
    }

    private fun observeTrash() {
        trashRepo.getTrashItems()
            .onEach { _trashItems.value = it }
            .launchIn(viewModelScope)
    }

    // ----- Navigation -----

    fun setActivePane(pane: PaneId) { _activePane.value = pane }

    fun handleNavLocation(pane: PaneId, loc: NavLocation) {
        when (loc) {
            is NavLocation.Analyzer -> runAnalyzer(pane, loc.uri)
            else -> navigateTo(pane, loc.uri, loc.name)
        }
    }

    fun navigateTo(pane: PaneId, uri: String, name: String) {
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
                    isMultiSelect = false
                )
            }
            fetchEntries(pane, uri)
        }
    }

    fun goBack(pane: PaneId) {
        val state = _panes.value[pane] ?: return
        if (state.index > 0) {
            val prev = state.stack[state.index - 1]
            updatePane(pane) { it.copy(index = state.index - 1, currentUri = prev.uri) }
            viewModelScope.launch(Dispatchers.IO) { fetchEntries(pane, prev.uri) }
        }
    }

    private suspend fun fetchEntries(pane: PaneId, uri: String) {
        updatePane(pane) { it.copy(isLoading = true, error = null) }
        try {
            val entries = storageProvider.list(uri)
            updatePane(pane) { it.copy(entries = entries, isLoading = false, currentUri = uri) }
        } catch (e: Exception) {
            updatePane(pane) { it.copy(isLoading = false, error = e.localizedMessage) }
        }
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
        updatePane(pane) { it.copy(selectedUris = it.entries.map { e -> e.uri }.toSet(), isMultiSelect = true) }
    }

    fun clearSelection(pane: PaneId) {
        updatePane(pane) { it.copy(selectedUris = emptySet(), isMultiSelect = false) }
    }

    // ----- File operations -----

    private fun launchFileOp(tag: String, block: suspend () -> Unit) {
        activeJobs[tag]?.cancel()
        activeJobs[tag] = viewModelScope.launch(Dispatchers.IO) {
            try {
                block()
            } catch (e: Exception) {
                _opProgress.value = OpProgress(e.localizedMessage ?: "Operation failed", 0f, 0L, 0L)
                return@launch
            }
            _opProgress.value = null
        }
    }

    private fun selectedEntries(pane: PaneId): List<FileEntry> {
        val state = _panes.value[pane] ?: return emptyList()
        return state.entries.filter { state.selectedUris.contains(it.uri) }
    }

    fun copySelected(pane: PaneId, destUri: String) {
        val selected = selectedEntries(pane)
        if (selected.isEmpty()) return
        launchFileOp("copy") {
            fileOps.copyOrMove(selected, destUri, false).collect { _opProgress.value = it }
            fetchEntries(pane, _panes.value[pane]?.currentUri ?: "")
        }
    }

    fun moveSelected(pane: PaneId, destUri: String) {
        val selected = selectedEntries(pane)
        if (selected.isEmpty()) return
        launchFileOp("move") {
            fileOps.copyOrMove(selected, destUri, true).collect { _opProgress.value = it }
            fetchEntries(pane, _panes.value[pane]?.currentUri ?: "")
        }
    }

    fun zipSelected(pane: PaneId) {
        val selected = selectedEntries(pane)
        if (selected.isEmpty()) return
        val dest = _panes.value[pane]?.currentUri ?: return
        launchFileOp("zip") {
            fileOps.zip(selected, dest).collect { _opProgress.value = it }
            fetchEntries(pane, dest)
        }
    }

    fun extractZip(pane: PaneId, zipUri: String) {
        val dest = _panes.value[pane]?.currentUri ?: return
        launchFileOp("extract") {
            fileOps.extract(zipUri, null, dest).collect { _opProgress.value = it }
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
            fileOps.batchRename(listOf(RenamePlan(entry.uri, newName)))
            fetchEntries(pane, _panes.value[pane]?.currentUri ?: "")
        }
    }

    fun onRenameTextChange(text: String) { _renameText.value = text }
    fun dismissRename() {
        _renameDialogVisible.value = false
        _pendingRename.value = null to null
    }

    fun confirmDelete(uris: Set<String>) {
        _pendingDeleteUris.value = uris
        _deleteConfirmVisible.value = true
    }

    fun executeDelete(pane: PaneId) {
        val uris = _pendingDeleteUris.value
        val currentUri = _panes.value[pane]?.currentUri
        launchFileOp("delete") {
            uris.forEach { storageProvider.delete(it) }
            if (currentUri != null) fetchEntries(pane, currentUri)
        }
        _deleteConfirmVisible.value = false
        _pendingDeleteUris.value = emptySet()
    }

    fun cancelDelete() {
        _deleteConfirmVisible.value = false
        _pendingDeleteUris.value = emptySet()
    }

    // ----- Inspector -----

    fun showInspector(entry: FileEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            _inspector.value = InspectorState.Loading
            try {
                val details = storageProvider.details(entry.uri)
                if (details != null) {
                    val hashes = computeHashes(entry)
                    _inspector.value = InspectorState.Loaded(entry, details, hashes)
                } else {
                    _inspector.value = InspectorState.Error("Could not read details for ${entry.name}")
                }
            } catch (e: Exception) {
                _inspector.value = InspectorState.Error(e.localizedMessage ?: "Could not read details")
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

    fun dismissInspector() { _inspector.value = InspectorState.Idle }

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

    suspend fun loadTextPreview(uri: String, maxBytes: Int = 262_144): String? = withContext(Dispatchers.IO) {
        runCatching {
            storageProvider.openInput(uri).use { input ->
                val buffer = ByteArray(maxBytes)
                var read = 0
                while (read < maxBytes) {
                    val n = input.read(buffer, read, maxBytes - read)
                    if (n == -1) break
                    read += n
                }
                String(buffer, 0, read, Charsets.UTF_8)
            }
        }.getOrNull()
    }

    // ----- Analyzer -----

    fun runAnalyzer(pane: PaneId, uri: String) {
        _analyzer.value = AnalyzerUiState(dirUri = uri, isComputing = true, rows = emptyList(), error = null)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val rows = fileOps.folderSizes(uri)
                _analyzer.value = AnalyzerUiState(dirUri = uri, isComputing = false, rows = rows, error = null)
            } catch (e: Exception) {
                _analyzer.value = AnalyzerUiState(dirUri = uri, isComputing = false, rows = emptyList(), error = e.localizedMessage)
            }
        }
    }

    fun dismissAnalyzer() { _analyzer.value = null }

    // ----- Misc -----

    fun toggleTheme() { _theme.value = !_theme.value }
    fun setPermissions(granted: Boolean) { _permissions.value = granted }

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
                val trash = TrashRepository()
                val local = LocalProvider()
                val saf = SafProvider(app)
                val ops = FileOps(mapOf("local" to local, "saf" to saf))
                return AppViewModel(SavedStateHandle(), ops, local, trash) as T
            }
        }
    }
}