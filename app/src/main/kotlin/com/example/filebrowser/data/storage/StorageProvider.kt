package com.example.filebrowser.data.storage

import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** Result of a mutating storage operation. */
sealed interface StorageResult<out T> {
    data class Ok<T>(val value: T) : StorageResult<T>
    data class Err(val message: String, val cause: Throwable? = null) : StorageResult<Nothing>
}

fun <T> StorageResult<T>.getOrNull(): T? = (this as? StorageResult.Ok)?.value

val StorageResult<*>.errorMessage: String?
    get() = (this as? StorageResult.Err)?.message

/** Rich metadata for the inspector pane. */
data class FileDetails(
    val uri: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val onDiskBytes: Long,
    val createdMillis: Long,
    val modifiedMillis: Long,
    val accessedMillis: Long,
    val mimeType: String,
    val canRead: Boolean,
    val canWrite: Boolean,
    /** POSIX-style permission string (local files only), e.g. "rw-rw----". */
    val permissions: String? = null,
    val owner: String? = null,
)

enum class HashAlgorithm(val displayName: String, val jcaName: String) {
    MD5("MD5", "MD5"),
    SHA256("SHA-256", "SHA-256"),
}

/**
 * Abstraction over every backing store the app can browse.
 * All methods are suspending and safe to call from [kotlinx.coroutines.Dispatchers.IO].
 */
interface StorageProvider {
    /** Direct children of [parentUri], unsorted. */
    suspend fun list(parentUri: String): List<FileEntry>

    /** Open a read stream; the caller closes it. */
    suspend fun openInput(uri: String): InputStream

    /** Open a write stream for an existing target; the caller closes it. */
    suspend fun openOutput(uri: String): OutputStream

    /** Rename a file or directory. */
    suspend fun rename(uri: String, newName: String): StorageResult<Unit>

    /** Delete a file or directory. */
    suspend fun delete(uri: String): StorageResult<Unit>

    /** Create a folder inside [parentUri]; returns the new folder URI. */
    suspend fun createDirectory(parentUri: String, name: String): StorageResult<String>

    /** Create an empty file inside [parentUri]; returns the new file URI. */
    suspend fun createFile(parentUri: String, name: String): StorageResult<String>

    /** Check if item exists. */
    suspend fun exists(uri: String): Boolean

    /** Check if item is a directory. */
    suspend fun isDirectory(uri: String): Boolean

    /** Get metadata for an item. */
    suspend fun details(uri: String): FileDetails?

    /** Parent folder URI, or null when the item has no addressable parent. */
    suspend fun parentOf(uri: String): String?
}