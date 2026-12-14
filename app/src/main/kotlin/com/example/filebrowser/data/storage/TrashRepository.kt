package com.example.filebrowser.data.storage

import android.content.SharedPreferences
import com.example.filebrowser.domain.model.TrashItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Trash metadata store. Items are persisted to SharedPreferences so the trash
 * survives process death; the actual files live under `.filebrowser_trash` on
 * internal storage (see FileOps.moveToTrash / restoreFromTrash).
 */
class TrashRepository(private val prefs: SharedPreferences) {

    private val _trashItems = MutableStateFlow(load())
    val trashItems: StateFlow<List<TrashItem>> = _trashItems.asStateFlow()

    fun getTrashItems(): Flow<List<TrashItem>> = _trashItems

    fun addAll(items: List<TrashItem>) {
        if (items.isEmpty()) return
        _trashItems.value = _trashItems.value + items
        persist()
    }

    fun remove(id: String) {
        _trashItems.value = _trashItems.value.filterNot { it.id == id }
        persist()
    }

    fun clear() {
        _trashItems.value = emptyList()
        prefs.edit().remove(KEY).apply()
    }

    private fun load(): List<TrashItem> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return raw.split(RECORD_SEP).mapNotNull { record ->
            val p = record.split(FIELD_SEP)
            if (p.size != 7) return@mapNotNull null
            TrashItem(
                id = p[0],
                originalUri = p[1],
                trashUri = p[2],
                name = p[3],
                sizeBytes = p[4].toLongOrNull() ?: 0L,
                timestamp = p[5].toLongOrNull() ?: 0L,
                isDirectory = p[6] == "1",
            )
        }
    }

    private fun persist() {
        val raw = _trashItems.value.joinToString(RECORD_SEP) { item ->
            listOf(
                item.id, item.originalUri, item.trashUri, item.name,
                item.sizeBytes.toString(), item.timestamp.toString(),
                if (item.isDirectory) "1" else "0",
            ).joinToString(FIELD_SEP)
        }
        prefs.edit().putString(KEY, raw).apply()
    }

    private companion object {
        const val KEY = "trash_items"
        const val RECORD_SEP = "\u001E"
        const val FIELD_SEP = "\u001F"
    }
}