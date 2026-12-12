package com.example.filebrowser.data.ops

import com.example.filebrowser.data.storage.*
import com.example.filebrowser.domain.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class RenamePlan(
    val originalUri: String,
    val newName: String
)

/**
 * Storage-agnostic filesystem operations. Providers are resolved by URI scheme,
 * so the same call works for `file://` (direct FS) and `content://` (SAF) targets.
 */
class FileOps(
    private val providers: Map<String, StorageProvider>
) {

    private fun getProvider(uri: String): StorageProvider? = when {
        uri.startsWith("file://") -> providers.values.firstOrNull { it is LocalProvider } ?: LocalProvider()
        uri.startsWith("content://") -> providers.values.firstOrNull { it is SafProvider }
        else -> null
    }

    private fun join(parent: String, name: String): String =
        if (parent.endsWith("/")) "$parent$name" else "$parent/$name"

    suspend fun copyOrMove(
        entries: List<FileEntry>,
        destParentUri: String,
        move: Boolean
    ): Flow<OpProgress> = flow {
        val total = entries.size.toLong().coerceAtLeast(1L)
        val verb = if (move) "Moving" else "Copying"
        val destProvider = getProvider(destParentUri) ?: throw IOException("No provider for $destParentUri")
        entries.forEachIndexed { index, entry ->
            val provider = getProvider(entry.uri) ?: throw IOException("No provider for ${entry.uri}")
            emit(OpProgress("$verb ${entry.name}", index.toFloat() / total, index.toLong(), total))
            try {
                copyTree(provider, entry, destParentUri, move, destProvider)
            } catch (e: Exception) {
                throw IOException("Failed to ${if (move) "move" else "copy"} ${entry.name}: ${e.message}", e)
            }
        }
        emit(OpProgress("Done", 1f, total, total))
    }.flowOn(Dispatchers.IO)

    private suspend fun copyTree(
        provider: StorageProvider,
        entry: FileEntry,
        destParentUri: String,
        move: Boolean,
        destProvider: StorageProvider
    ) {
        if (entry.isDirectory) {
            val created = destProvider.createDirectory(destParentUri, entry.name)
            val destSub = created.getOrNull()
                ?: throw IOException("Could not create folder ${entry.name}: ${created.errorMessage}")
            provider.list(entry.uri).forEach { child ->
                copyTree(getProvider(child.uri) ?: provider, child, destSub, move, destProvider)
            }
            if (move) deleteTree(provider, entry.uri)
        } else {
            provider.openInput(entry.uri).use { input ->
                destProvider.openOutput(join(destParentUri, entry.name)).use { output ->
                    input.copyTo(output)
                }
            }
            if (move) provider.delete(entry.uri)
        }
    }

    private suspend fun deleteTree(provider: StorageProvider, uri: String) {
        if (provider.isDirectory(uri)) {
            provider.list(uri).forEach { child -> deleteTree(provider, child.uri) }
        }
        provider.delete(uri)
    }

    suspend fun batchRename(plans: List<RenamePlan>): StorageResult<Unit> {
        return try {
            plans.forEach { plan ->
                val provider = getProvider(plan.originalUri) ?: throw IOException("No provider for ${plan.originalUri}")
                val result = provider.rename(plan.originalUri, plan.newName)
                if (result is StorageResult.Err) throw IOException(result.message)
            }
            StorageResult.Ok(Unit)
        } catch (e: Exception) {
            StorageResult.Err(e.message ?: "Rename failed", e)
        }
    }

    suspend fun zip(entries: List<FileEntry>, destParentUri: String): Flow<OpProgress> = flow {
        val destProvider = getProvider(destParentUri) ?: throw IOException("No provider for $destParentUri")
        val timestamp = System.currentTimeMillis()
        var archiveName = "Archive_${timestamp}.zip"
        var suffix = 1
        while (destProvider.exists(join(destParentUri, archiveName))) {
            archiveName = "Archive_${timestamp}_$suffix.zip"
            suffix++
        }
        val items = mutableListOf<ZipItem>()
        entries.forEach { entry ->
            val src = getProvider(entry.uri) ?: throw IOException("No provider for ${entry.uri}")
            flattenForZip(src, entry, "", items)
        }
        val total = items.size.toLong().coerceAtLeast(1L)
        destProvider.openOutput(join(destParentUri, archiveName)).buffered().use { out ->
            ZipOutputStream(out).use { zipOut ->
                items.forEachIndexed { i, item ->
                    zipOut.putNextEntry(ZipEntry(item.entryName))
                    if (!item.isDirectory) {
                        item.provider.openInput(item.uri).use { input -> input.copyTo(zipOut) }
                    }
                    zipOut.closeEntry()
                    emit(OpProgress("Zipping ${item.entryName}", (i + 1).toFloat() / total, i + 1L, total))
                }
            }
        }
        emit(OpProgress("Created $archiveName", 1f, total, total))
    }.flowOn(Dispatchers.IO)

    private suspend fun flattenForZip(
        provider: StorageProvider,
        entry: FileEntry,
        prefix: String,
        out: MutableList<ZipItem>
    ) {
        val name = prefix + entry.name
        out.add(ZipItem(provider, entry.uri, if (entry.isDirectory) "$name/" else name, entry.isDirectory))
        if (entry.isDirectory) {
            val childPrefix = "$name/"
            provider.list(entry.uri).forEach { child ->
                flattenForZip(getProvider(child.uri) ?: provider, child, childPrefix, out)
            }
        }
    }

    private data class ZipItem(
        val provider: StorageProvider,
        val uri: String,
        val entryName: String,
        val isDirectory: Boolean
    )

    suspend fun extract(zipUri: String, sourceParent: String?, destParentUri: String): Flow<OpProgress> = flow {
        val src = getProvider(zipUri) ?: throw IOException("No provider for $zipUri")
        val dest = getProvider(destParentUri) ?: throw IOException("No provider for $destParentUri")
        var count = 0L
        src.openInput(zipUri).buffered().use { input ->
            ZipInputStream(input).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val name = entry.name
                    if (name.endsWith("/")) {
                        dest.createDirectory(destParentUri, name.trimEnd('/'))
                    } else {
                        val parentRel = name.substringBeforeLast('/', "")
                        if (parentRel.isNotEmpty()) {
                            var cur = destParentUri
                            for (part in parentRel.split("/")) {
                                if (part.isEmpty()) continue
                                cur = dest.createDirectory(cur, part).getOrNull() ?: join(cur, part)
                            }
                        }
                        dest.openOutput(join(destParentUri, name)).use { zis.copyTo(it) }
                        count++
                        emit(OpProgress("Extracting $name", -1f, count, -1L))
                    }
                    zis.closeEntry()
                }
            }
        }
        emit(OpProgress("Extracted $count items", 1f, count, count))
    }.flowOn(Dispatchers.IO)

    suspend fun computeHash(uri: String, algo: HashAlgorithm): String = withContext(Dispatchers.IO) {
        val provider = getProvider(uri) ?: throw IOException("No provider for $uri")
        provider.openInput(uri).use { input ->
            val digest = MessageDigest.getInstance(algo.jcaName)
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }
    }

    suspend fun hash(uri: String, algo: HashAlgorithm): Flow<OpProgress> = flow {
        emit(OpProgress(computeHash(uri, algo), 1f, 0L, 0L))
    }.flowOn(Dispatchers.IO)

    suspend fun search(uri: String, query: String, regex: Boolean, recursive: Boolean): Flow<OpProgress> = flow {
        val provider = getProvider(uri) ?: throw IOException("No provider for $uri")
        val regexObj = if (regex) Regex(query, RegexOption.IGNORE_CASE) else null
        var matches = 0
        suspend fun walk(dirUri: String) {
            val children = runCatching { provider.list(dirUri) }.getOrNull() ?: return
            for (item in children) {
                val hit = if (regexObj != null) regexObj.containsMatchIn(item.name)
                else item.name.contains(query, ignoreCase = true)
                if (hit) {
                    matches++
                    emit(OpProgress(item.name, -1f, matches.toLong(), -1L))
                }
                if (recursive && item.isDirectory) walk(item.uri)
            }
        }
        walk(uri)
        emit(OpProgress("Found $matches matches", 1f, matches.toLong(), matches.toLong()))
    }.flowOn(Dispatchers.IO)

    private suspend fun directorySize(provider: StorageProvider, uri: String): Long {
        val children = runCatching { provider.list(uri) }.getOrNull() ?: return 0L
        var total = 0L
        for (child in children) {
            total += if (child.isDirectory) directorySize(provider, child.uri) else child.sizeBytes
        }
        return total
    }

    suspend fun directorySize(uri: String): Long = withContext(Dispatchers.IO) {
        val provider = getProvider(uri) ?: return@withContext 0L
        directorySize(provider, uri)
    }

    suspend fun folderSizes(uri: String): List<FolderSizeRow> = withContext(Dispatchers.IO) {
        val provider = getProvider(uri) ?: return@withContext emptyList()
        provider.list(uri)
            .map { entry ->
                val size = if (entry.isDirectory) directorySize(provider, entry.uri) else entry.sizeBytes
                FolderSizeRow(entry.name, size)
            }
            .sortedByDescending { it.sizeBytes }
    }

    suspend fun analyze(uri: String): Flow<OpProgress> = flow {
        val provider = getProvider(uri) ?: throw IOException("No provider for $uri")
        val children = provider.list(uri)
        val total = children.size.toLong().coerceAtLeast(1L)
        var done = 0L
        var bytes = 0L
        for (child in children) {
            bytes += if (child.isDirectory) directorySize(provider, child.uri) else child.sizeBytes
            done++
            emit(OpProgress("Scanned ${child.name}", done.toFloat() / total, bytes, -1L))
        }
        emit(OpProgress("Done", 1f, bytes, bytes))
    }.flowOn(Dispatchers.IO)
}