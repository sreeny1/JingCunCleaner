package com.jingcun.cleaner.fs

import java.io.File
import java.util.Locale

/** 文件分类（分类快捷入口 + 列表图标判定） */
enum class FileCategory(val title: String) {
    APK("安装包"),
    IMAGE("图片"),
    VIDEO("视频"),
    AUDIO("音频"),
    DOC("文档"),
    DOWNLOAD("下载"),
}

/**
 * 扩展名 → 分类/MIME 判定（零依赖自研，参考 Material Files 的按扩展名分类思路）。
 * APK 分类条目复用 APK 模块的全卷扫描（MediaStore 不索引 U盘），由 UI 层接线。
 */
object FileClassifier {

    private val imageExts = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif")
    private val videoExts = setOf("mp4", "mkv", "avi", "mov", "wmv", "flv", "ts", "webm", "3gp", "m4v")
    private val audioExts = setOf("mp3", "flac", "wav", "aac", "ogg", "m4a", "wma", "amr", "opus")
    private val docExts = setOf(
        "pdf", "txt", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
        "md", "log", "csv", "json", "xml", "html", "htm", "epub", "rtf",
    )
    private val archiveExts = setOf("zip", "rar", "7z", "tar", "gz", "xz", "bz2")

    /** 扩展名分类；APK 单列（车机最常用），其余按图片/视频/音频/文档/压缩包 */
    fun categoryOf(file: File): FileCategory? {
        if (file.isDirectory) return null
        val ext = file.extension.lowercase(Locale.ROOT)
        return when (ext) {
            "apk" -> FileCategory.APK
            in imageExts -> FileCategory.IMAGE
            in videoExts -> FileCategory.VIDEO
            in audioExts -> FileCategory.AUDIO
            in docExts -> FileCategory.DOC
            in archiveExts -> null // 压缩包无快捷入口，仅用于图标
            else -> null
        }
    }

    /** 文件是否为压缩包（列表图标用） */
    fun isArchive(file: File): Boolean =
        !file.isDirectory && file.extension.lowercase(Locale.ROOT) in archiveExts

    /** 扩展名 → MIME（系统 MimeTypeMap，未知返回 application/octet-stream） */
    fun mimeOf(file: File): String {
        if (file.isDirectory) return ""
        val ext = file.extension.lowercase(Locale.ROOT)
        val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        return mime ?: "application/octet-stream"
    }
}
