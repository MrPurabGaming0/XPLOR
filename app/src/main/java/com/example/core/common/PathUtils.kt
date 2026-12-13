package com.example.core.common

import java.util.Locale

object PathUtils {
    const val PRIMARY_STORAGE = "/storage/emulated/0"
    const val ANDROID_DIR = "$PRIMARY_STORAGE/Android"
    const val ANDROID_DATA_DIR = "$PRIMARY_STORAGE/Android/data"
    const val ANDROID_OBB_DIR = "$PRIMARY_STORAGE/Android/obb"
    const val ANDROID_MEDIA_DIR = "$PRIMARY_STORAGE/Android/media"

    private val ALLOWED_ROOTS = listOf(
        "/storage/emulated/0",
        "/sdcard",
        "/storage"
    )

    fun normalize(rawPath: String): String {
        val cleaned = rawPath.replace('\u0000', '_').trim()
        if (cleaned.isEmpty()) return PRIMARY_STORAGE
        val mapped = if (cleaned == "/sdcard" || cleaned.startsWith("/sdcard/")) {
            PRIMARY_STORAGE + cleaned.removePrefix("/sdcard")
        } else {
            cleaned
        }
        val segments = ArrayDeque<String>()
        for (part in mapped.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (segments.isNotEmpty()) segments.removeLast()
                else -> segments.addLast(part)
            }
        }
        return if (segments.isEmpty()) "/" else "/" + segments.joinToString("/")
    }

    fun isValidFileName(name: String): Boolean {
        if (name.isBlank() || name == "." || name == "..") return false
        if (name.contains('/') || name.contains('\u0000')) return false
        if (name.length > 255) return false
        return true
    }

    fun isWithinStorageBoundary(path: String): Boolean {
        val normalized = normalize(path)
        if (normalized == "/storage" || normalized == "/storage/emulated") return true
        return ALLOWED_ROOTS.any { root ->
            normalized == root || normalized.startsWith("$root/")
        }
    }

    fun isRestrictedAndroidPath(path: String): Boolean {
        val normalized = normalize(path)
        return normalized == ANDROID_DATA_DIR ||
            normalized.startsWith("$ANDROID_DATA_DIR/") ||
            normalized == ANDROID_OBB_DIR ||
            normalized.startsWith("$ANDROID_OBB_DIR/")
    }

    fun isSafCandidatePath(path: String): Boolean = isRestrictedAndroidPath(path)

    fun parentOf(path: String): String? {
        val normalized = normalize(path)
        if (normalized == "/" || normalized == PRIMARY_STORAGE) return null
        val idx = normalized.lastIndexOf('/')
        return if (idx <= 0) "/" else normalized.substring(0, idx)
    }

    fun nameOf(path: String): String {
        val normalized = normalize(path)
        if (normalized == "/") return "/"
        return normalized.substringAfterLast('/')
    }

    fun join(parent: String, childName: String): String {
        require(isValidFileName(childName)) { "Invalid file name: $childName" }
        val base = normalize(parent).trimEnd('/')
        return "$base/$childName"
    }

    fun breadcrumbs(path: String): List<Pair<String, String>> {
        val normalized = normalize(path)
        if (!normalized.startsWith(PRIMARY_STORAGE)) {
            val parts = normalized.trimStart('/').split('/').filter { it.isNotEmpty() }
            val result = mutableListOf("/" to "/")
            var acc = ""
            for (part in parts) {
                acc += "/$part"
                result += part to acc
            }
            return result
        }
        val result = mutableListOf("Internal" to PRIMARY_STORAGE)
        val remainder = normalized.removePrefix(PRIMARY_STORAGE).trimStart('/')
        if (remainder.isNotEmpty()) {
            var acc = PRIMARY_STORAGE
            for (segment in remainder.split('/')) {
                if (segment.isNotEmpty()) {
                    acc = "$acc/$segment"
                    result += segment to acc
                }
            }
        }
        return result
    }

    fun relativePathForSaf(path: String): String? {
        val normalized = normalize(path)
        if (!normalized.startsWith(PRIMARY_STORAGE)) return null
        return normalized.removePrefix(PRIMARY_STORAGE).trimStart('/')
    }

    fun escapePosixArg(value: String): String {
        require(!value.contains('\u0000')) { "Null byte not allowed in path/argument" }
        return "'" + value.replace("'", "'\"'\"'") + "'"
    }

    fun uniqueConflictName(existingNames: Set<String>, desiredName: String): String {
        if (desiredName !in existingNames) return desiredName
        val dotIndex = desiredName.lastIndexOf('.')
        val stem = if (dotIndex > 0) desiredName.substring(0, dotIndex) else desiredName
        val ext = if (dotIndex > 0) desiredName.substring(dotIndex) else ""
        var counter = 1
        while (true) {
            val candidate = "$stem ($counter)$ext"
            if (candidate !in existingNames) return candidate
            counter++
        }
    }

    fun isDescendantOrSelf(parentPath: String, candidatePath: String): Boolean {
        val p = normalize(parentPath)
        val c = normalize(candidatePath)
        return c == p || c.startsWith("$p/")
    }
}

object MimeTypes {
    private val ARCHIVE_EXTS = setOf("zip", "7z", "tar", "gz", "tgz", "bz2", "tbz2", "xz", "txz", "rar")
    private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "svg")
    private val VIDEO_EXTS = setOf("mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v")
    private val AUDIO_EXTS = setOf("mp3", "flac", "wav", "ogg", "m4a", "aac", "opus")
    private val DOC_EXTS = setOf("pdf", "txt", "md", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "csv")
    private val CODE_EXTS = setOf("kt", "java", "xml", "json", "yaml", "yml", "properties", "conf", "ini", "log", "sh", "gradle", "kts", "html", "css", "js")

    fun extensionOf(name: String): String {
        val lower = name.lowercase(Locale.US)
        if (lower.endsWith(".tar.gz")) return "tar.gz"
        if (lower.endsWith(".tar.bz2")) return "tar.bz2"
        if (lower.endsWith(".tar.xz")) return "tar.xz"
        return lower.substringAfterLast('.', "")
    }

    fun categoryFor(name: String): FileCategory {
        val ext = extensionOf(name)
        return when {
            ext == "apk" || ext == "apks" || ext == "xapk" -> FileCategory.APK
            ext in ARCHIVE_EXTS || ext == "tar.gz" || ext == "tar.bz2" || ext == "tar.xz" -> FileCategory.ARCHIVE
            ext in IMAGE_EXTS -> FileCategory.IMAGE
            ext in VIDEO_EXTS -> FileCategory.VIDEO
            ext in AUDIO_EXTS -> FileCategory.AUDIO
            ext in DOC_EXTS -> FileCategory.DOCUMENT
            ext in CODE_EXTS -> FileCategory.CODE
            ext == "so" || ext == "bin" || ext == "obb" || ext == "pak" || ext == "dat" -> FileCategory.BINARY
            else -> FileCategory.OTHER
        }
    }

    fun fromFileName(name: String): String {
        return when (extensionOf(name)) {
            "zip" -> "application/zip"
            "7z" -> "application/x-7z-compressed"
            "tar" -> "application/x-tar"
            "gz", "tgz", "tar.gz" -> "application/gzip"
            "bz2", "tbz2", "tar.bz2" -> "application/x-bzip2"
            "rar" -> "application/vnd.rar"
            "apk" -> "application/vnd.android.package-archive"
            "pdf" -> "application/pdf"
            "txt", "log", "md", "ini", "conf", "properties" -> "text/plain"
            "json" -> "application/json"
            "xml" -> "application/xml"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "mp3" -> "audio/mpeg"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            else -> "application/octet-stream"
        }
    }
}
