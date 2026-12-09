package com.example.filebrowser.data.storage

import java.text.DateFormat
import java.util.Date

/**
 * Uniform description of a filesystem item, independent of the backing store
 * (local file, SAF document, MediaStore row, or ZIP entry).
 * [uri] is always the canonical string form: `file://`, `content://`, or `zips://`.
 */
data class FileEntry(
    val uri: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val modifiedMillis: Long,
    val mimeType: String,
) {
    val extension: String?
        get() {
            val i = name.lastIndexOf('.')
            return if (i > 0 && i < name.length - 1) name.substring(i + 1).lowercase() else null
        }

    val isZip: Boolean get() = extension == "zip"
}

enum class EntryKind { FOLDER, ZIP, IMAGE, VIDEO, AUDIO, TEXT, OTHER }

private val TEXT_EXTENSIONS = setOf(
    "txt", "md", "markdown", "json", "xml", "yaml", "yml", "ini", "cfg", "conf",
    "log", "csv", "tsv", "properties", "kt", "kts", "java", "c", "h", "cpp", "py",
    "js", "ts", "sh", "bat", "ps1", "sql", "html", "htm", "css", "toml", "gitignore",
)

private val ARCHIVE_EXTENSIONS = setOf("zip", "jar", "apk", "tar", "gz", "tgz", "bz2", "xz", "7z", "rar")

fun FileEntry.kind(): EntryKind = when {
    isDirectory -> EntryKind.FOLDER
    isZip -> EntryKind.ZIP
    mimeType.startsWith("image/") -> EntryKind.IMAGE
    mimeType.startsWith("video/") -> EntryKind.VIDEO
    mimeType.startsWith("audio/") -> EntryKind.AUDIO
    mimeType.startsWith("text/") || extension in TEXT_EXTENSIONS -> EntryKind.TEXT
    else -> EntryKind.OTHER
}

fun FileEntry.isProbablyText(): Boolean = kind() == EntryKind.TEXT || kind() == EntryKind.OTHER && sizeBytes < 10L * 1024 * 1024 && extension in TEXT_EXTENSIONS

fun FileEntry.isPreviewableImage(): Boolean = kind() == EntryKind.IMAGE

/** Human-readable byte size, e.g. "1.5 MB". */
fun formatBytes(size: Long): String = when {
    size < 0 -> "?"
    size < 1024L -> "$size B"
    size < 1024L * 1024L -> "${size / 1024L} KB"
    size < 1024L * 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", size / 1024.0 / 1024.0)
    size < 1024L * 1024L * 1024L * 1024L -> String.format(java.util.Locale.US, "%.2f GB", size / 1024.0 / 1024.0 / 1024.0)
    else -> String.format(java.util.Locale.US, "%.2f TB", size / 1024.0 / 1024.0 / 1024.0 / 1024.0)
}

private val dateFormat: DateFormat = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)

fun formatDateTime(millis: Long): String =
    if (millis <= 0) "—" else dateFormat.format(Date(millis))

/** Best-effort MIME type guess from a file name. */
object Mimes {
    private val byExtension = mapOf(
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif",
        "webp" to "image/webp", "bmp" to "image/bmp", "heic" to "image/heic", "heif" to "image/heif",
        "svg" to "image/svg+xml", "ico" to "image/x-icon", "tif" to "image/tiff", "tiff" to "image/tiff",
        "mp4" to "video/mp4", "m4v" to "video/mp4", "mkv" to "video/x-matroska", "avi" to "video/x-msvideo",
        "webm" to "video/webm", "mov" to "video/quicktime", "3gp" to "video/3gpp",
        "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "wav" to "audio/wav", "flac" to "audio/flac",
        "aac" to "audio/aac", "ogg" to "audio/ogg", "opus" to "audio/opus", "mid" to "audio/midi",
        "txt" to "text/plain", "md" to "text/markdown", "json" to "application/json",
        "xml" to "application/xml", "yaml" to "text/yaml", "yml" to "text/yaml",
        "csv" to "text/csv", "log" to "text/plain", "html" to "text/html", "htm" to "text/html",
        "css" to "text/css", "js" to "text/javascript", "ts" to "text/plain", "kt" to "text/plain",
        "java" to "text/plain", "py" to "text/plain", "c" to "text/plain", "cpp" to "text/plain",
        "h" to "text/plain", "sh" to "text/plain", "sql" to "text/plain", "toml" to "text/plain",
        "ini" to "text/plain", "cfg" to "text/plain", "conf" to "text/plain", "properties" to "text/plain",
        "zip" to "application/zip", "jar" to "application/java-archive", "apk" to "application/vnd.android.package-archive",
        "tar" to "application/x-tar", "gz" to "application/gzip", "tgz" to "application/gzip",
        "bz2" to "application/x-bzip2", "xz" to "application/x-xz", "7z" to "application/x-7z-compressed",
        "rar" to "application/vnd.rar", "pdf" to "application/pdf", "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel", "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    )

    fun guess(name: String, isDirectory: Boolean): String {
        if (isDirectory) return "directory"
        val ext = name.substringAfterLast('.', "").lowercase()
        return byExtension[ext] ?: "application/octet-stream"
    }
}