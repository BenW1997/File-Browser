package com.example.filebrowser.domain.model

import androidx.compose.runtime.Immutable
import com.example.filebrowser.data.storage.FileDetails
import com.example.filebrowser.data.storage.FileEntry

enum class PaneId { A, B }

@Immutable
data class PaneNode(
    val uri: String,
    val name: String
)

enum class SortField { NAME, SIZE, DATE, EXTENSION }
enum class SortOrder { ASC, DESC }

@Immutable
data class SortSpec(
    val field: SortField = SortField.NAME,
    val order: SortOrder = SortOrder.ASC,
    val foldersFirst: Boolean = true
)

@Immutable
data class SearchState(
    val regex: Boolean = false,
    val recursive: Boolean = false,
    val isActive: Boolean = false
)

data class OpProgress(
    val status: String,
    val progress: Float,
    val bytesDone: Long,
    val bytesTotal: Long
)

data class FolderSizeRow(
    val name: String,
    val sizeBytes: Long
)

@Immutable
data class FolderCounts(
    val folders: Int,
    val items: Int
)

data class PaneUiState(
    val stack: List<PaneNode>,
    val index: Int,
    val currentUri: String?,
    val entries: List<FileEntry>,
    val isLoading: Boolean = false,
    val error: String? = null,
    val selectedUris: Set<String> = emptySet(),
    val isMultiSelect: Boolean = false,
    val sort: SortSpec = SortSpec(),
    val filterQuery: String = "",
    val searchState: SearchState = SearchState(),
    val searchResults: List<FileEntry>? = null,
    val folderCounts: Map<String, FolderCounts> = emptyMap(),
    val scrollKey: String? = null
)

sealed interface InspectorState {
    data object Idle : InspectorState
    data object Loading : InspectorState
    data class Loaded(
        val entry: FileEntry,
        val details: FileDetails,
        val hashes: Map<String, String>,
        val hashesComputing: Boolean,
        val folderItemCount: Int? = null,
        val folderSizeBytes: Long? = null
    ) : InspectorState
    data class Error(val message: String) : InspectorState
}

sealed interface ViewerState {
    data object Idle : ViewerState
    data class Image(val uri: String, val zoom: Float) : ViewerState
    data class Text(val uri: String, val isMonospace: Boolean, val wrap: Boolean) : ViewerState
}

data class TextPreview(val text: String, val truncated: Boolean)

data class AnalyzerUiState(
    val dirUri: String,
    val isComputing: Boolean,
    val rows: List<FolderSizeRow>,
    val error: String?
)

data class TrashItem(
    val id: String,
    val originalUri: String,
    val trashUri: String,
    val name: String,
    val sizeBytes: Long,
    val timestamp: Long,
    val isDirectory: Boolean
)