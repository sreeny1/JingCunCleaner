package com.jingcun.cleaner.ui.files

import android.app.Application
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jingcun.cleaner.apk.ShizukuDelete
import com.jingcun.cleaner.fs.ConflictAction
import com.jingcun.cleaner.fs.FileCategory
import com.jingcun.cleaner.fs.TransferMode
import com.jingcun.cleaner.fs.TransferReport
import com.jingcun.cleaner.fs.VfsOps
import com.jingcun.cleaner.fs.VolumeInfo
import com.jingcun.cleaner.fs.VolumeManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

// ==================== 排序 ====================

enum class SortMode(val title: String) {
    NAME("名称"), TIME("时间"), SIZE("大小"), TYPE("类型"),
}

/** 列表条目（浏览列表与分类列表共用） */
data class FileEntry(
    val file: File,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val lastModified: Long,
) {
    companion object {
        fun of(file: File) = FileEntry(
            file = file,
            name = file.name,
            isDir = file.isDirectory,
            size = runCatching { if (file.isDirectory) 0L else file.length() }.getOrDefault(0L),
            lastModified = runCatching { file.lastModified() }.getOrDefault(0L),
        )
    }
}

// ==================== 操作进度 ====================

/** 当前进行中的文件操作（传输/删除），UI 顶部横幅展示并可取消 */
data class OpState(
    val running: Boolean = false,
    val title: String = "",
    val detail: String = "",
    val fraction: Float = 0f,
    val doneFiles: Int = 0,
    val totalFiles: Int = 0,
)

// ==================== 冲突请求 ====================

/** 冲突弹窗请求：预检发现同名文件，等待用户选择统一策略 */
data class ConflictRequest(
    val mode: TransferMode,
    val targetDir: File,
    val sources: List<File>,
    val names: List<String>,
)

// ==================== 浏览状态 ====================

data class FilesUiState(
    val volumes: List<VolumeInfo> = emptyList(),
    /** 当前卷（null=尚未选择，默认选主存储） */
    val currentVolume: VolumeInfo? = null,
    /** 当前目录（=卷根时显示卷内第一层） */
    val currentDir: File? = null,
    /** 面包屑：卷名 + 相对路径段 */
    val breadcrumb: List<String> = emptyList(),
    val entries: List<FileEntry> = emptyList(),
    val loading: Boolean = false,
    /** 单次提示消息（Snackbar） */
    val message: String = "",
    /** 多选模式下的选中路径 */
    val selection: Set<String> = emptySet(),
    val sortMode: SortMode = SortMode.NAME,
    val sortAsc: Boolean = true,
    val showHidden: Boolean = false,
    val gridView: Boolean = false,
    /** 分类浏览（null=普通浏览）；APK 分类由 UI 层接 ApkViewModel 扫描数据 */
    val category: FileCategory? = null,
    val categoryItems: List<FileEntry> = emptyList(),
)

/**
 * 文件页 ViewModel：卷状态机 + 目录浏览 + 文件操作任务队列。
 *
 * 设计（docs/FILE_MANAGER_PLAN.md §六）：
 * - 卷枚举/热插拔来自 [VolumeManager]，插拔 3 秒内刷新（回调触发重枚举）
 * - 操作队列暂用单个 viewModelScope Job（任务数达到痛点再演进 Service）
 * - 所有 IO 在 Dispatchers.IO；进度经 150ms 节流防低端车机重组风暴
 */
class FileViewModel(app: Application) : AndroidViewModel(app) {

    private val volumeManager = VolumeManager(app)

    /** Shizuku 删除兜底钩子（由 FilesScreen 注入 ApkViewModel 的 shell 删除通道） */
    var shizukuDelete: ShizukuDelete? = null

    private val _uiState = MutableStateFlow(FilesUiState())
    val uiState: StateFlow<FilesUiState> = _uiState.asStateFlow()

    private val _opState = MutableStateFlow(OpState())
    val opState: StateFlow<OpState> = _opState.asStateFlow()

    private val _conflictRequest = MutableStateFlow<ConflictRequest?>(null)
    val conflictRequest: StateFlow<ConflictRequest?> = _conflictRequest.asStateFlow()

    private var opJob: Job? = null
    private var unregisterHotPlug: (() -> Unit)? = null
    private var lastOpEmit = 0L

    init {
        refreshVolumes()
        // 热插拔：插拔事件 → 重枚举卷；当前卷被拔出时自动回落主存储。
        // 用路径集合差集判断增/删：一拔一插同时发生（size 相等）也能检测到移除
        unregisterHotPlug = runCatching {
            volumeManager.addListener {
                val before = _uiState.value.volumes.map { it.dir.absolutePath }.toSet()
                refreshVolumes()
                val afterPaths = _uiState.value.volumes.map { it.dir.absolutePath }.toSet()
                val added = afterPaths - before
                val removed = before - afterPaths
                val curPath = _uiState.value.currentVolume?.dir?.absolutePath
                if (curPath != null && curPath in removed) {
                    openVolume(_uiState.value.volumes.firstOrNull() ?: return@addListener)
                    postMessage("存储设备已移除，已切回本机存储")
                } else if (added.isNotEmpty()) {
                    postMessage("检测到新存储设备")
                } else if (removed.isNotEmpty()) {
                    postMessage("存储设备已移除")
                }
            }
        }.getOrNull()
    }

    override fun onCleared() {
        opJob?.cancel()
        unregisterHotPlug?.invoke()
        super.onCleared()
    }

    private fun postMessage(msg: String) = _uiState.update { it.copy(message = msg) }

    /** 清除提示消息（Snackbar 展示后调用） */
    fun clearMessage() = _uiState.update { it.copy(message = "") }

    // ---- 卷 ----

    /** 重新枚举卷；首次调用自动选中主存储；平时刷新容量/只读状态但保留当前选择 */
    fun refreshVolumes() {
        val volumes = runCatching { volumeManager.volumes() }.getOrDefault(emptyList())
        val s = _uiState.value
        val curValid = s.currentVolume != null &&
            volumes.any { it.dir.absolutePath == s.currentVolume?.dir?.absolutePath }
        if (curValid || s.currentDir != null) {
            _uiState.update { st ->
                st.copy(
                    volumes = volumes,
                    currentVolume = volumes.firstOrNull {
                        it.dir.absolutePath == st.currentVolume?.dir?.absolutePath
                    } ?: st.currentVolume,
                )
            }
        } else {
            _uiState.update { it.copy(volumes = volumes) }
            val primary = volumes.firstOrNull { !it.isRemovable } ?: volumes.firstOrNull()
            primary?.let { openVolumeInternal(_uiState.value, it) }
        }
    }

    private fun openVolumeInternal(s: FilesUiState, v: VolumeInfo) {
        _uiState.value = s.copy(
            currentVolume = v,
            currentDir = v.dir,
            breadcrumb = listOf(v.name),
            category = null,
            categoryItems = emptyList(),
            selection = emptySet(),
        )
        listDir(v.dir)
    }

    /** 切换存储卷 */
    fun openVolume(v: VolumeInfo) {
        if (_opState.value.running) {
            postMessage("有操作正在进行，请先等待完成或取消")
            return
        }
        openVolumeInternal(_uiState.value, v)
    }

    // ---- 目录浏览 ----

    private fun listDir(dir: File) {
        val showHidden = _uiState.value.showHidden
        _uiState.update { it.copy(loading = true) }
        viewModelScope.launch {
            val children = VfsOps.listChildren(dir, showHidden)
            val entries = children.map { FileEntry.of(it) }
            _uiState.update { s ->
                s.copy(
                    entries = applySort(entries, s.sortMode, s.sortAsc),
                    loading = false,
                )
            }
        }
    }

    /** 进入子目录 */
    fun openDir(dir: File) {
        if (!dir.isDirectory) return
        val volume = _uiState.value.currentVolume ?: return
        val rel = runCatching {
            dir.canonicalPath.removePrefix(volume.dir.canonicalPath)
        }.getOrDefault("")
        val segments = rel.split('/').filter { it.isNotBlank() }
        _uiState.update {
            it.copy(currentDir = dir, breadcrumb = listOf(volume.name) + segments, category = null, selection = emptySet())
        }
        listDir(dir)
    }

    /** 面包屑跳转：index 0=卷根 */
    fun navigateTo(index: Int) {
        val volume = _uiState.value.currentVolume ?: return
        val dir = if (index == 0) volume.dir else File(volume.dir, _uiState.value.breadcrumb.subList(1, index + 1).joinToString("/"))
        openDir(dir)
    }

    /** 上一级（卷根时不动） */
    fun navigateUp() {
        val cur = _uiState.value.currentDir ?: return
        val volume = _uiState.value.currentVolume ?: return
        val parent = cur.parentFile ?: return
        if (cur.absolutePath == volume.dir.absolutePath) return
        openDir(parent)
    }

    /** 刷新当前目录（或当前分类） */
    fun refresh() {
        val s = _uiState.value
        val cat = s.category
        if (cat != null && cat != FileCategory.APK) {
            loadCategory(cat)
        } else {
            s.currentDir?.let { listDir(it) }
        }
    }

    // ---- 排序 / 显示 / 视图 ----

    fun toggleSort(mode: SortMode) {
        _uiState.update { s ->
            val asc = if (s.sortMode == mode) !s.sortAsc else true
            s.copy(
                sortMode = mode, sortAsc = asc,
                entries = applySort(s.entries, mode, asc),
                categoryItems = applySort(s.categoryItems, mode, asc),
            )
        }
    }

    fun toggleHidden() {
        _uiState.update { it.copy(showHidden = !it.showHidden) }
        refresh()
    }

    fun toggleGrid() = _uiState.update { it.copy(gridView = !it.gridView) }

    private fun applySort(entries: List<FileEntry>, mode: SortMode, asc: Boolean): List<FileEntry> {
        val cmp: Comparator<FileEntry> = when (mode) {
            SortMode.NAME -> compareBy { it.name.lowercase(Locale.ROOT) }
            SortMode.TIME -> compareBy { it.lastModified }
            SortMode.SIZE -> compareBy { it.size }
            SortMode.TYPE -> compareBy { it.name.substringAfterLast('.', "").lowercase(Locale.ROOT) }
        }
        // 目录永远在前；同组内按所选方向
        return entries.sortedWith(
            compareByDescending<FileEntry> { it.isDir }
                .then(Comparator { a, b -> if (asc) cmp.compare(a, b) else cmp.compare(b, a) }),
        )
    }

    // ---- 多选 ----

    fun toggleSelect(path: String) = _uiState.update { s ->
        s.copy(
            selection = if (path in s.selection) s.selection - path else s.selection + path,
        )
    }

    fun selectAll(selected: Boolean) = _uiState.update { s ->
        // 全选作用于当前可见列表：分类视图（图片/视频等）= categoryItems，目录视图 = entries。
        // 此前固定用 entries，分类视图下全选会错选上一次浏览目录的内容，随后删除将删错文件
        val all = (if (s.category != null) s.categoryItems else s.entries)
            .map { it.file.absolutePath }.toSet()
        s.copy(selection = if (selected) s.selection + all else s.selection - all)
    }

    fun clearSelection() = _uiState.update { it.copy(selection = emptySet()) }

    /** 勾选一组显式路径（APK 分类等 UI 层数据源使用；selected=false 时从选中集移除） */
    fun selectPaths(paths: Collection<String>, selected: Boolean) = _uiState.update { s ->
        s.copy(selection = if (selected) s.selection + paths else s.selection - paths)
    }

    // ---- 分类快捷入口 ----

    /** 显示分类（APK 分类由 UI 层接 ApkViewModel，此处处理 MediaStore 五类） */
    fun showCategory(cat: FileCategory) {
        _uiState.update { it.copy(category = cat, categoryItems = emptyList(), selection = emptySet()) }
        if (cat != FileCategory.APK) loadCategory(cat)
    }

    fun closeCategory() {
        _uiState.update { it.copy(category = null, categoryItems = emptyList()) }
        refresh()
    }

    /**
     * MediaStore 聚合查询（图片/视频/音频/文档/下载）。
     * 弱 SoC 防御：按修改时间倒序最多取 500 条；查询失败返回空不崩溃。
     */
    private fun loadCategory(cat: FileCategory) {
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) { queryMediaStore(cat) }
            _uiState.update { s ->
                if (s.category == cat) s.copy(categoryItems = applySort(items, s.sortMode, s.sortAsc))
                else s
            }
        }
    }

    private data class MediaRow(val path: String, val size: Long, val modified: Long)

    private fun queryMediaStore(cat: FileCategory): List<FileEntry> = runCatching {
        val resolver = getApplication<Application>().contentResolver
        val uri = when (cat) {
            FileCategory.IMAGE -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            FileCategory.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            FileCategory.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            FileCategory.DOWNLOAD -> MediaStore.Downloads.EXTERNAL_CONTENT_URI
            // 文档：全量文件表查后按扩展名过滤（MediaStore 文档无专用集合）
            FileCategory.DOC -> MediaStore.Files.getContentUri("external")
            FileCategory.APK -> return emptyList() // APK 走 ApkViewModel 扫描
        }
        val projection = arrayOf(
            MediaStore.MediaColumns.DATA,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
        )
        val sel: String? = null
        val rows = mutableListOf<MediaRow>()
        resolver.query(uri, projection, sel, null, "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")
            ?.use { c ->
                val dataIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATA)
                val sizeIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val modIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                while (c.moveToNext()) {
                    val path = c.getString(dataIdx) ?: continue
                    rows += MediaRow(path, c.getLong(sizeIdx), c.getLong(modIdx) * 1000)
                }
            }
        rows
            .map { FileEntry.of(File(it.path)).copy(size = it.size, lastModified = it.modified) }
            .filter { e ->
                when (cat) {
                    FileCategory.DOC ->
                        e.file.extension.lowercase(Locale.ROOT) in DOC_QUERY_EXTS && !e.file.isDirectory
                    else -> e.name.isNotBlank()
                }
            }
            .take(500)
    }.getOrDefault(emptyList())

    // ---- 文件操作 ----

    /** 新建文件夹 */
    fun createFolder(parent: File, name: String) {
        viewModelScope.launch {
            val err = VfsOps.mkdir(parent, name)
            if (err == null) {
                postMessage("已创建「$name」")
                refresh()
            } else postMessage("新建文件夹失败：$err")
        }
    }

    /** 重命名单个条目 */
    fun renameEntry(entry: FileEntry, newName: String) {
        viewModelScope.launch {
            val err = VfsOps.rename(entry.file, newName)
            if (err == null) {
                postMessage("已重命名为「${newName.trim()}」")
                _uiState.update { it.copy(selection = emptySet()) }
                refresh()
            } else postMessage("重命名失败：$err")
        }
    }

    /** 当前选中集对应的现存文件（目录视图与分类视图通用；已不存在的路径自动剔除防误删） */
    private fun selectionFiles(s: FilesUiState): List<File> =
        s.selection.map { File(it) }.filter { it.exists() }

    /** 删除选中的条目（UI 确认后调用；目录递归走 FileOps 回退链） */
    fun deleteSelected() {
        val s = _uiState.value
        if (s.selection.isEmpty() || _opState.value.running) return
        val targets = selectionFiles(s)
        if (targets.isEmpty()) {
            _uiState.update { it.copy(selection = emptySet(), message = "所选文件已不存在，已清除选择") }
            return
        }
        _uiState.update { it.copy(selection = emptySet()) }
        startOp("正在删除") {
            var done = 0
            var failed = 0
            val failReasons = mutableListOf<String>()
            for (f in targets) {
                _opState.value = _opState.value.copy(
                    detail = f.name, doneFiles = done, totalFiles = targets.size,
                    fraction = done.toFloat() / targets.size,
                )
                val r = VfsOps.delete(f, shizukuDelete)
                if (r.ok) done++ else {
                    failed++
                    failReasons += "${f.name}：${r.reason}"
                }
            }
            postMessage(
                when {
                    failed == 0 -> "已删除 $done 个项目"
                    done == 0 -> "删除失败：${failReasons.first()}${if (failReasons.size > 1) " 等 ${failReasons.size} 项" else "（卓易通等兼容环境可能限制删除）"}"
                    else -> "已删除 $done 个，$failed 个失败：${failReasons.take(2).joinToString("；")}"
                },
            )
            refresh()
        }
    }

    /** 删除单个条目（文件操作对话框入口；目录递归走 FileOps 回退链） */
    fun deleteEntrySingle(entry: FileEntry) {
        if (_opState.value.running) return
        val target = entry.file
        startOp("正在删除") {
            _opState.value = _opState.value.copy(detail = target.name, totalFiles = 1)
            val r = VfsOps.delete(target, shizukuDelete)
            postMessage(
                if (r.ok) "已删除「${entry.name}」"
                else "删除失败：${r.reason}（卓易通等兼容环境可能限制删除）",
            )
            refresh()
        }
    }

    /** 发起传输：预检冲突，有冲突先弹策略选择 */
    fun startTransfer(mode: TransferMode, targetDir: File) {
        val s = _uiState.value
        if (s.selection.isEmpty() || _opState.value.running) return
        val sources = selectionFiles(s)
        if (sources.isEmpty()) {
            _uiState.update { it.copy(selection = emptySet(), message = "所选文件已不存在，已清除选择") }
            return
        }
        if (mode == TransferMode.MOVE && targetDir.absolutePath == s.currentDir?.absolutePath) {
            postMessage("目标目录与当前目录相同")
            return
        }
        val volume = s.currentVolume
        if (volume != null && volume.readOnly && targetDir.absolutePath.startsWith(volume.dir.absolutePath)) {
            postMessage("目标卷「${volume.name}」为只读，无法写入")
            return
        }
        val conflicts = VfsOps.conflicts(sources, targetDir)
        if (conflicts.isNotEmpty()) {
            _conflictRequest.value = ConflictRequest(mode, targetDir, sources, conflicts)
        } else {
            executeTransfer(mode, sources, targetDir, ConflictAction.SKIP)
        }
    }

    /** 用户在冲突弹窗选择策略后继续 */
    fun resolveConflict(action: ConflictAction) {
        val req = _conflictRequest.value ?: return
        _conflictRequest.value = null
        executeTransfer(req.mode, req.sources, req.targetDir, action)
    }

    fun dismissConflict() {
        _conflictRequest.value = null
    }

    private fun executeTransfer(mode: TransferMode, sources: List<File>, targetDir: File, action: ConflictAction) {
        startOp("${mode.title}到 ${targetDir.name.ifBlank { targetDir.absolutePath }}") {
            val report = VfsOps.transfer(mode, sources, targetDir, action, shizukuDelete) { p ->
                // 100ms 节流：128KB 粒度的进度回调会高频触发，防低端车机重组风暴
                val now = System.currentTimeMillis()
                if (now - lastOpEmit >= 100) {
                    lastOpEmit = now
                    _opState.value = _opState.value.copy(
                        detail = p.currentName,
                        doneFiles = p.doneFiles,
                        totalFiles = p.totalFiles,
                        fraction = p.fraction,
                    )
                }
            }
            val msg = buildString {
                append("${mode.title}完成：成功 ${report.okCount} / 共 ${sources.size}")
                if (report.skippedCount > 0) append("，跳过 ${report.skippedCount}")
                if (report.lockedCount > 0) append("，${report.lockedCount} 个源文件删除受限（副本有效）")
                val fails = report.results.filter { !it.ok && it.reason != TransferReport.SKIPPED }
                if (fails.isNotEmpty()) append("，失败 ${fails.size}：${fails.take(2).joinToString("；") { "${it.source.name}（${it.reason}）" }}")
            }
            postMessage(msg)
            _uiState.update { it.copy(selection = emptySet()) }
            refresh()
        }
    }

    /** 取消当前操作 */
    fun cancelOp() {
        opJob?.cancel()
        opJob = null
        _opState.value = OpState()
        postMessage("操作已取消")
        refresh()
    }

    private fun startOp(title: String, block: suspend () -> Unit) {
        opJob?.cancel()
        _opState.value = OpState(running = true, title = title)
        opJob = viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                postMessage("操作失败：${e.message ?: e.javaClass.simpleName}")
                refresh()
            } finally {
                _opState.value = OpState()
            }
        }
    }

    companion object {
        private val DOC_QUERY_EXTS = setOf(
            "pdf", "txt", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
            "md", "log", "csv", "json", "xml", "html", "htm", "epub", "rtf",
        )
    }
}
