package com.jingcun.cleaner.fs

import com.jingcun.cleaner.apk.FileOps
import com.jingcun.cleaner.apk.ShizukuDelete
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** 冲突策略：覆盖 / 跳过 / 重命名为 xxx(1)（一次操作统一应用，UI 预检冲突后选择） */
enum class ConflictAction { REPLACE, SKIP, RENAME }

/** 传输方向：复制 / 移动（跨卷移动 = 复制 + 删除源，复用 FileOps 回退链） */
enum class TransferMode(val title: String) { COPY("复制"), MOVE("移动") }

/** 单项传输结果 */
data class TransferItemResult(
    val source: File,
    val ok: Boolean,
    /** ok=true 且源未删除：复制成功但源删除被系统限制（卓易通环境） */
    val sourceLocked: Boolean = false,
    val reason: String = "",
)

/** 批量传输汇总 */
data class TransferReport(
    val results: List<TransferItemResult>,
    val totalBytes: Long,
) {
    val okCount: Int get() = results.count { it.ok }
    val lockedCount: Int get() = results.count { it.sourceLocked }
    val failCount: Int get() = results.count { !it.ok }
    val skippedCount: Int get() = results.count { !it.ok && it.reason == SKIPPED }

    companion object {
        const val SKIPPED = "已跳过"
    }
}

/**
 * 文件系统操作五原语（docs/FILE_MANAGER_PLAN.md §三.4）：
 * list / copy / move / delete / rename(+mkdir)，全异步、带字节级进度、可取消。
 *
 * 失败处理延续 OTA 规范第 4 条：所有失败必须携带诊断证据；
 * 删除与移动复用 [FileOps] 多策略回退链（File → NIO → Shizuku），
 * 卓易通等兼容环境自动降级（COPIED_SOURCE_LOCKED：副本真实有效，不回滚）。
 */
object VfsOps {

    // ---- list ----

    /** 列目录：目录在前，名称字典序；IO 线程；失败返回空（错误证据由调用方 StatFs/异常兜底） */
    suspend fun listChildren(dir: File, showHidden: Boolean): List<File> = withContext(Dispatchers.IO) {
        runCatching {
            val children = dir.listFiles() ?: return@withContext emptyList()
            children
                .filter { showHidden || !it.name.startsWith(".") }
                .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
        }.getOrDefault(emptyList())
    }

    // ---- mkdir / rename / delete ----

    /** 新建目录：返回 null=成功；否则失败原因 */
    suspend fun mkdir(parent: File, name: String): String? = withContext(Dispatchers.IO) {
        val target = File(parent, sanitizeName(name))
        when {
            target.exists() -> "同名文件夹已存在"
            !runCatching { target.mkdirs() || target.mkdir() }.getOrDefault(false) ->
                "创建失败（${if (parentReadOnly(parent)) "目标卷只读" else "系统拒绝"}）"
            else -> null
        }
    }

    /** 重命名：返回 null=成功；否则失败原因 */
    suspend fun rename(src: File, newName: String): String? = withContext(Dispatchers.IO) {
        val clean = sanitizeName(newName)
        if (clean.isBlank()) return@withContext "名称不能为空"
        val target = File(src.parentFile, clean)
        if (target.exists() && target.absolutePath != src.absolutePath) return@withContext "同名文件已存在"
        val ok = runCatching { src.renameTo(target) }.getOrDefault(false)
        if (ok && target.exists()) return@withContext null
        // NIO 兜底（部分代理 FS 放行）
        val nio = runCatching {
            java.nio.file.Files.move(src.toPath(), target.toPath())
        }.isSuccess
        if (nio && target.exists()) return@withContext null
        "重命名失败（${if (parentReadOnly(src.parentFile) || isReadOnlyDir(src)) "目标卷只读" else "系统拒绝，兼容环境可能限制重命名"}）"
    }

    /** 删除（复用 FileOps 回退链：File → NIO → Shizuku） */
    suspend fun delete(file: File, shizukuDelete: ShizukuDelete? = null): FileOps.DeleteResult =
        withContext(Dispatchers.IO) {
            if (file.isDirectory && file.canRead()) {
                // 目录：先递归清空子项（逐项走回退链），最后删目录本身
                val children = runCatching { file.listFiles() }.getOrNull().orEmpty()
                for (c in children) {
                    currentCoroutineContext().ensureActive()
                    val r = delete(c, shizukuDelete)
                    if (!r.ok) return@withContext FileOps.DeleteResult(false, "${c.name}：${r.reason}")
                }
            }
            FileOps.deleteFile(file, shizukuDelete)
        }

    // ---- copy / move ----

    /** 传输进度（字节级；UI 侧做 150ms 节流防重组风暴） */
    data class TransferProgress(
        val doneFiles: Int,
        val totalFiles: Int,
        val doneBytes: Long,
        val totalBytes: Long,
        val currentName: String,
    ) {
        val fraction: Float
            get() = if (totalBytes > 0) (doneBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
            else if (totalFiles > 0) doneFiles.toFloat() / totalFiles else 0f
    }

    /** 预检冲突：sources 中与 targetDir 现有内容同名的名称列表 */
    fun conflicts(sources: List<File>, targetDir: File): List<String> =
        sources.mapNotNull { s -> if (File(targetDir, s.name).exists()) s.name else null }

    /**
     * 批量传输（复制或移动）。逐项：冲突按统一策略处理 → 复制（128KB 缓冲）→
     * MOVE 时经 FileOps 回退链删源。
     *
     * 取消语义：协程取消时删除半成品 target 后退出（不留磁盘垃圾）；
     * 拔盘等 IO 异常如实记录已传字节对应的失败项，绝不静默失败。
     */
    suspend fun transfer(
        mode: TransferMode,
        sources: List<File>,
        targetDir: File,
        conflict: ConflictAction,
        shizukuDelete: ShizukuDelete? = null,
        onProgress: (TransferProgress) -> Unit = {},
    ): TransferReport = withContext(Dispatchers.IO) {
        val results = mutableListOf<TransferItemResult>()
        val totalBytes = sources.sumOf { pathSize(it) }
        val totalFiles = sources.sumOf { countFiles(it) }
        var doneBytes = 0L
        var doneFiles = 0
        val progress = { name: String ->
            onProgress(TransferProgress(doneFiles, totalFiles, doneBytes, totalBytes, name))
        }
        progress("")
        for (src in sources) {
            currentCoroutineContext().ensureActive()
            var target = File(targetDir, src.name)
            // 冲突处理
            if (target.exists()) {
                when (conflict) {
                    ConflictAction.SKIP -> {
                        doneBytes += pathSize(src); doneFiles += 1
                        results += TransferItemResult(src, ok = false, reason = TransferReport.SKIPPED)
                        continue
                    }
                    ConflictAction.RENAME -> {
                        target = File(targetDir, uniqueName(targetDir, src.name))
                    }
                    ConflictAction.REPLACE -> {
                        val del = delete(target, shizukuDelete)
                        if (!del.ok) {
                            doneBytes += pathSize(src); doneFiles += 1
                            results += TransferItemResult(src, ok = false, reason = "覆盖失败：${del.reason}")
                            continue
                        }
                    }
                }
            }
            // FAT32 边界：≥4GB 文件提前给准确报错（不发起注定失败的复制）
            val fat32 = VolumeManager.isFat32Family(VolumeManager.fsTypeOf(targetDir.absolutePath))
            if (fat32 && !src.isDirectory && src.length() >= VolumeManager.FAT32_LIMIT_BYTES) {
                doneFiles += 1
                results += TransferItemResult(src, ok = false, reason = "目标 U盘为 FAT32 格式，单文件最大 4GB")
                continue
            }
            val copied = copyRec(src, target, shizukuDelete) { bytes -> doneBytes += bytes; progress(src.name) }
            if (!copied.ok) {
                results += TransferItemResult(src, ok = false, reason = copied.reason)
                doneFiles += 1
                continue
            }
            if (mode == TransferMode.MOVE) {
                val del = delete(src, shizukuDelete)
                if (del.ok) {
                    results += TransferItemResult(src, ok = true)
                } else {
                    // 卓易通语义：副本真实有效不回滚；如实标记「源未删」
                    results += TransferItemResult(src, ok = true, sourceLocked = true, reason = del.reason)
                }
            } else {
                results += TransferItemResult(src, ok = true)
            }
            doneFiles += 1
            progress(src.name)
        }
        TransferReport(results, totalBytes)
    }

    /** 单文件复制结果 */
    private data class CopyOutcome(val ok: Boolean, val reason: String = "")

    /** 递归复制（文件或目录），取消时清理半成品；onDelta 回调本次新增字节数 */
    private suspend fun copyRec(
        src: File,
        target: File,
        shizukuDelete: ShizukuDelete?,
        onDelta: (Long) -> Unit,
    ): CopyOutcome {
        if (src.isDirectory) {
            if (!runCatching { target.mkdirs() || target.isDirectory }.getOrDefault(false)) {
                return CopyOutcome(false, "无法创建目录 ${target.name}（目标卷只读？）")
            }
            val children = runCatching { src.listFiles() }.getOrNull().orEmpty()
            for (c in children) {
                currentCoroutineContext().ensureActive()
                val r = copyRec(c, File(target, c.name), shizukuDelete, onDelta)
                if (!r.ok) return r
            }
            return CopyOutcome(true)
        }
        // FAT32 边界在 batch 层已拦截；目录内单个 ≥4GB 文件也在这里兜底
        if (src.length() >= VolumeManager.FAT32_LIMIT_BYTES &&
            VolumeManager.isFat32Family(VolumeManager.fsTypeOf(target.parentFile?.absolutePath ?: ""))
        ) return CopyOutcome(false, "目标 U盘为 FAT32 格式，单文件最大 4GB")
        var lastError = ""
        val copied: Boolean = try {
            target.parentFile?.let { if (!it.exists()) it.mkdirs() }
            val input = src.inputStream()
            val output = target.outputStream()
            input.use { i ->
                output.use { o ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive() // 协作式取消
                        val n = i.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        onDelta(n.toLong())
                    }
                    o.flush()
                }
            }
            target.length() == src.length()
        } catch (e: kotlinx.coroutines.CancellationException) {
            // 取消：清理半成品后必须重新抛出，保证协程真正取消
            runCatching { target.delete() }
            throw e
        } catch (e: Throwable) {
            lastError = e.message ?: e.javaClass.simpleName
            false
        }
        if (copied) return CopyOutcome(true)
        runCatching { target.delete() }
        return CopyOutcome(false, lastError.ifBlank { "复制失败" })
    }

    // ---- 工具 ----

    private fun parentReadOnly(parent: File?): Boolean =
        parent == null || !parent.canWrite()

    private fun isReadOnlyDir(dir: File): Boolean = !dir.canWrite()

    /** 文件/目录总大小（字节） */
    fun pathSize(f: File): Long = if (f.isDirectory) {
        runCatching { f.listFiles() }.getOrNull().orEmpty().sumOf { pathSize(it) }
    } else runCatching { f.length() }.getOrDefault(0L)

    /** 文件/目录递归文件数 */
    private fun countFiles(f: File): Int = if (f.isDirectory) {
        runCatching { f.listFiles() }.getOrNull().orEmpty().sumOf { countFiles(it) }.coerceAtLeast(1)
    } else 1

    /** 生成 name(1).ext / name(2).ext 形式的唯一名 */
    fun uniqueName(dir: File, name: String): String {
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (true) {
            val candidate = "$base($i)$ext"
            if (!File(dir, candidate).exists()) return candidate
            i++
        }
    }

    /** 非法文件名字符清理（FAT32：\ / : * ? " < > |） */
    private fun sanitizeName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
}
