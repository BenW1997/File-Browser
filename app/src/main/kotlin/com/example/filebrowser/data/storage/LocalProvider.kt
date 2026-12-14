package com.example.filebrowser.data.storage

import android.net.Uri
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Direct file-system provider, used when the app holds MANAGE_EXTERNAL_STORAGE.
 * Covers internal storage (/storage/emulated/0) and USB OTG volumes (/storage/<id>).
 */
class LocalProvider : StorageProvider {

    private fun file(uri: String): File =
        Uri.parse(uri).path?.let(::File) ?: throw IOException("Not a file URI: $uri")

    override suspend fun list(parentUri: String): List<FileEntry> = withContext(Dispatchers.IO) {
        val dir = file(parentUri)
        if (!dir.isDirectory) throw IOException("Not a directory: $parentUri")
        (dir.listFiles()?.toList() ?: emptyList())
            .filter { it.exists() }
            .filterNot { it.isDirectory && it.name == ".filebrowser_trash" }
            .map { it.toEntry() }
    }

    override suspend fun openInput(uri: String): InputStream = withContext(Dispatchers.IO) {
        file(uri).inputStream()
    }

    override suspend fun openOutput(uri: String): OutputStream = withContext(Dispatchers.IO) {
        file(uri).outputStream()
    }

    override suspend fun rename(uri: String, newName: String): StorageResult<Unit> = withContext(Dispatchers.IO) {
        val f = file(uri)
        val target = File(f.parentFile ?: File("."), newName)
        if (target.exists()) return@withContext StorageResult.Err("'$newName' already exists")
        if (f.renameTo(target)) StorageResult.Ok(Unit) else StorageResult.Err("Rename failed: ${f.name}")
    }

    override suspend fun delete(uri: String): StorageResult<Unit> = withContext(Dispatchers.IO) {
        val f = file(uri)
        if (!f.exists()) return@withContext StorageResult.Err("Already gone: $uri")
        var ok = true
        f.walkBottomUp().forEach { if (!it.delete() && it.exists()) ok = false }
        if (ok) StorageResult.Ok(Unit) else StorageResult.Err("Delete failed: $uri")
    }

    override suspend fun createDirectory(parentUri: String, name: String): StorageResult<String> =
        withContext(Dispatchers.IO) {
            try {
                val dir = File(file(parentUri), name)
                if (dir.mkdirs() || dir.isDirectory) StorageResult.Ok(Uri.fromFile(dir).toString())
                else StorageResult.Err("Cannot create folder '$name'")
            } catch (e: Exception) {
                StorageResult.Err("Cannot create folder '$name': ${e.message}", e)
            }
        }

    override suspend fun createFile(parentUri: String, name: String): StorageResult<String> =
        withContext(Dispatchers.IO) {
            try {
                val f = File(file(parentUri), name)
                if (f.createNewFile()) StorageResult.Ok(Uri.fromFile(f).toString())
                else StorageResult.Err("Cannot create file '$name'")
            } catch (e: Exception) {
                StorageResult.Err("Cannot create file '$name': ${e.message}", e)
            }
        }

    override suspend fun exists(uri: String): Boolean = withContext(Dispatchers.IO) { file(uri).exists() }

    override suspend fun isDirectory(uri: String): Boolean = withContext(Dispatchers.IO) { file(uri).isDirectory }

    override suspend fun details(uri: String): FileDetails? = withContext(Dispatchers.IO) {
        val f = file(uri)
        if (!f.exists()) return@withContext null

        FileDetails(
            uri = uri,
            name = f.name,
            isDirectory = f.isDirectory,
            sizeBytes = f.length(),
            onDiskBytes = f.length(),
            createdMillis = f.lastModified(),
            modifiedMillis = f.lastModified(),
            accessedMillis = f.lastModified(),
            mimeType = Mimes.guess(f.name, f.isDirectory),
            canRead = f.canRead(),
            canWrite = f.canWrite(),
            permissions = null,
            owner = null,
        )
    }

    override suspend fun parentOf(uri: String): String? = withContext(Dispatchers.IO) {
        file(uri).parentFile?.takeIf { it.exists() }?.let { Uri.fromFile(it).toString() }
    }

    private fun File.toEntry(): FileEntry = FileEntry(
        uri = Uri.fromFile(this).toString(),
        name = name,
        isDirectory = isDirectory,
        sizeBytes = if (isDirectory) 0L else length(),
        modifiedMillis = lastModified(),
        mimeType = Mimes.guess(name, isDirectory),
    )
}