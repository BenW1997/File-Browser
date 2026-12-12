package com.example.filebrowser.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import com.example.filebrowser.data.storage.EntryKind
import com.example.filebrowser.data.storage.FileEntry
import com.example.filebrowser.data.storage.kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Leading visual for a file-list row: a real thumbnail for images (Coil) and videos
 * (a frame pulled via MediaMetadataRetriever), otherwise a type-appropriate Material icon.
 * The type icon is shown while a thumbnail loads and remains on failure, so a row never
 * renders an empty box.
 */
@Composable
internal fun EntryThumbnail(entry: FileEntry, tint: Color, modifier: Modifier = Modifier) {
    val icon = entryIcon(entry)
    when (entry.kind()) {
        EntryKind.IMAGE -> Box(modifier = modifier) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.fillMaxSize())
            AsyncImage(
                model = entry.uri,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        EntryKind.VIDEO -> VideoThumbnail(entry.uri, tint, icon, modifier)
        else -> Icon(icon, contentDescription = null, tint = tint, modifier = modifier)
    }
}

@Composable
private fun VideoThumbnail(uri: String, tint: Color, fallback: ImageVector, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var frame by remember(uri) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(uri) {
        val cached = videoFrameCache.get(uri)
        if (cached != null) {
            frame = cached
        } else {
            val extracted = extractVideoFrame(context, uri)
            if (extracted != null) {
                videoFrameCache.put(uri, extracted)
                frame = extracted
            }
        }
    }
    val current = frame
    if (current != null) {
        Image(bitmap = current, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
    } else {
        Icon(fallback, contentDescription = null, tint = tint, modifier = modifier)
    }
}

/** Bounded cache of downscaled video frames so re-scrolling a list doesn't re-decode. */
private val videoFrameCache = LruCache<String, ImageBitmap>(48)

private suspend fun extractVideoFrame(context: Context, uri: String): ImageBitmap? =
    withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, Uri.parse(uri))
            val full = retriever.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            if (full == null) return@withContext null
            val maxDim = 160
            val scale = maxDim.toFloat() / maxOf(full.width, full.height)
            val tw = (full.width * scale).toInt().coerceAtLeast(1)
            val th = (full.height * scale).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(full, tw, th, true)
            if (scaled !== full) full.recycle()
            scaled.asImageBitmap()
        } catch (e: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

private fun entryIcon(entry: FileEntry): ImageVector {
    if (entry.isDirectory) return Icons.Default.Folder
    val ext = entry.extension
    if (ext != null) extensionIcon(ext)?.let { return it }
    return kindIcon(entry.kind())
}

private fun kindIcon(kind: EntryKind): ImageVector = when (kind) {
    EntryKind.FOLDER -> Icons.Default.Folder
    EntryKind.ZIP -> Icons.Default.Archive
    EntryKind.IMAGE -> Icons.Default.Image
    EntryKind.VIDEO -> Icons.Default.Movie
    EntryKind.AUDIO -> Icons.Default.AudioFile
    EntryKind.TEXT -> Icons.Default.Description
    EntryKind.OTHER -> Icons.AutoMirrored.Filled.InsertDriveFile
}

private fun extensionIcon(ext: String): ImageVector? = when (ext) {
    "pdf" -> Icons.Default.PictureAsPdf
    "doc", "docx", "rtf", "odt" -> Icons.AutoMirrored.Filled.Article
    "xls", "xlsx", "ods", "csv", "tsv" -> Icons.Default.GridOn
    "ppt", "pptx", "odp" -> Icons.Default.Slideshow
    "apk", "aab" -> Icons.Default.Android
    "zip", "jar", "tar", "gz", "tgz", "bz2", "xz", "7z", "rar", "iso" -> Icons.Default.Archive
    "mp3", "m4a", "wav", "flac", "aac", "ogg", "opus", "mid", "midi", "amr", "wma" -> Icons.Default.AudioFile
    "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "svg", "ico", "tif", "tiff", "avif" -> Icons.Default.Image
    "mp4", "m4v", "mkv", "avi", "webm", "mov", "3gp" -> Icons.Default.Movie
    "txt", "md", "markdown", "log" -> Icons.Default.Description
    "json", "xml", "yaml", "yml", "toml", "ini", "cfg", "conf", "properties", "plist" -> Icons.Default.Code
    "kt", "kts", "java", "c", "h", "cpp", "cc", "py", "js", "ts", "jsx", "tsx", "sh", "bash", "bat",
    "ps1", "sql", "html", "htm", "css", "rb", "go", "rs", "php" -> Icons.Default.Code
    else -> null
}