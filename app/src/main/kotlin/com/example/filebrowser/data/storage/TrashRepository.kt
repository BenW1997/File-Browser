package com.example.filebrowser.data.storage

import com.example.filebrowser.domain.model.TrashItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow

class TrashRepository {
    private val _trashItems = MutableStateFlow<List<TrashItem>>(emptyList())
    val trashItems: StateFlow<List<TrashItem>> = _trashItems.asStateFlow()

    fun getTrashItems(): Flow<List<TrashItem>> = _trashItems

    suspend fun moveToTrash(entries: List<TrashItem>) {
        _trashItems.value = _trashItems.value + entries
    }

    suspend fun clearTrash() {
        _trashItems.value = emptyList()
    }
}