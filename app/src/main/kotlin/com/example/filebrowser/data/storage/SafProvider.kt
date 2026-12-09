package com.example.filebrowser.data.storage

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Provider over user-picked SAF trees (fallback when MANAGE_EXTERNAL_STORAGE is denied,
 * and the source of bookmarked external folders).
 */
class SafProvider(private val context: Context) : StorageProvider {

    private fun parse(uri: String): Uri = Uri.parse(uri)

    private fun doc(uri: String): DocumentFile =
        DocumentFile.fromSingleUri(context, parse(uri))
            ?: throw IOException("Cannot resolve document: $uri")

    private fun tree(uri: String): DocumentFile? =
        DocumentFile.fromTreeUri(context, parse(uri))

    override suspend fun list(parentUri: String): List<FileEntry> = withContext(Dispatchers.IO) {
        val t = tree(parentUri) ?: throw IOException("Not a SAF folder: $parentUri")
        t.listFiles().map { d ->
            val name = d.name ?: "?"
            FileEntry(
                uri = d.uri.toString(),
                name = name,
                isDirectory = d.isDirectory,
                sizeBytes = if (d.isDirectory) 0L else d.length(),
                modifiedMillis = d.lastModified(),
                mimeType = d.type ?: Mimes.guess(name, d.isDirectory),
            )
        }
    }

    override suspend fun openInput(uri: String): InputStream = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(parse(uri)) ?: throw IOException("Cannot open: $uri")
    }

    override suspend fun openOutput(uri: String): OutputStream = withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(parse(uri)) ?: throw IOException("Cannot write: $uri")
    }

    override suspend fun rename(uri: String, newName: String): StorageResult<Unit> = withContext(Dispatchers.IO) {
        try {
            val d = doc(uri)
            if (d.renameTo(newName)) StorageResult.Ok(Unit) else StorageResult.Err("Rename failed: $uri")
        } catch (e: Exception) {
            StorageResult.Err("Rename failed: ${e.message}", e)
        }
    }

    override suspend fun delete(uri: String): StorageResult<Unit> = withContext(Dispatchers.IO) {
        try {
            if (doc(uri).delete()) StorageResult.Ok(Unit) else StorageResult.Err("Delete failed: $uri")
        } catch (e: Exception) {
            StorageResult.Err("Delete failed: ${e.message}", e)
        }
    }

    override suspend fun createDirectory(parentUri: String, name: String): StorageResult<String> =
        withContext(Dispatchers.IO) {
            val t = tree(parentUri) ?: return@withContext StorageResult.Err("Not a SAF folder: $parentUri")
            val existing = t.listFiles().firstOrNull { it.name == name && it.isDirectory }
                ?: t.createDirectory(name)
            if (existing != null) StorageResult.Ok(existing.uri.toString()) else StorageResult.Err("Cannot create folder '$name'")
        }

    override suspend fun createFile(parentUri: String, name: String): StorageResult<String> =
        withContext(Dispatchers.IO) {
            val t = tree(parentUri) ?: return@withContext StorageResult.Err("Not a SAF folder: $parentUri")
            val d = t.createFile(Mimes.guess(name, false), name)
            if (d != null) StorageResult.Ok(d.uri.toString()) else StorageResult.Err("Cannot create file '$name'")
        }

    override suspend fun exists(uri: String): Boolean = withContext(Dispatchers.IO) {
        runCatching { doc(uri).exists() }.getOrNull() ?: false
    }

    override suspend fun isDirectory(uri: String): Boolean = withContext(Dispatchers.IO) {
        runCatching { doc(uri).isDirectory }.getOrNull() ?: false
    }

    override suspend fun details(uri: String): FileDetails? = withContext(Dispatchers.IO) {
        runCatching {
            val d = doc(uri)
            if (!d.exists()) return@runCatching null
            val name = d.name ?: "?"
            FileDetails(
                uri = uri,
                name = name,
                isDirectory = d.isDirectory,
                sizeBytes = if (d.isDirectory) 0L else d.length(),
                onDiskBytes = if (d.isDirectory) 0L else d.length(),
                createdMillis = d.lastModified(),
                modifiedMillis = d.lastModified(),
                accessedMillis = d.lastModified(),
                mimeType = d.type ?: Mimes.guess(name, d.isDirectory),
                canRead = true,
                canWrite = d.canWrite(),
            )
        }.getOrNull()
    }

    override suspend fun parentOf(uri: String): String? = withContext(Dispatchers.IO) {
        runCatching { doc(uri).parentFile?.uri?.toString() }.getOrNull()
    }
}