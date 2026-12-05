package com.jingcun.cleaner.ui

import android.app.Application
import android.os.Environment
import android.os.StatFs
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jingcun.cleaner.apk.AppExtractor
import com.jingcun.cleaner.apk.ApkOrganizer
import com.jingcun.cleaner.apk.FileOps
import com.jingcun.cleaner.data.AppSettings
import com.jingcun.cleaner.data.ApkOrganizeMode
import com.jingcun.cleaner.data.ScreenOrientation
import com.jingcun.cleaner.data.SettingsRepository
import com.jingcun.cleaner.data.ThemeMode
import com.jingcun.cleaner.util.PermissionAdapter
import com.jingcun.cleaner.util.drawableToImageBitmap
import com.jingcun.cleaner.update.UpdateChecker
import com.jingcun.cleaner.update.UpdateInstaller
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// ==================== APK 归纳状态 ====================

enum class OrganizePhase { IDLE, SCANNING, READY, ORGANIZING, DONE }

data class OrganizeUiState(
    val phase: OrganizePhase = OrganizePhase.IDLE,
    val apks: List<ApkOrganizer.ApkInfo> = emptyList(),
    val progress: Float = 0f,
    val currentName: String = "",
    val doneCount: Int = 0,
    val totalCount: Int = 0,
    val successCount: Int = 0,
    val message: String = "",
    val hasStoragePermission: Boolean = false,
    /** 归纳前预览勾选的 APK 路径（默认全选；完整性异常/已归纳的文件默认不勾） */
    val selectedPaths: Set<String> = emptySet(),
    /** 存储卷筛选（null=全部；切换后勾选自动重置为当前卷） */
    val selectedVolume: String? = null,
    /** 正在清理重复文件（删除前逐个校验同应用/同版本/同签名） */
    val cleaning: Boolean = false,
    /** 正在清理归纳目录内的旧版本（每组保留最新版） */
    val cleaningOld: Boolean = false,
    /** 最近一次清理结果消息（重扫后保留展示，直到下次清理更新） */
    val cleanMessage: String = "",
    /** 最近一次旧版本清理结果消息 */
    val cleanOldMessage: String = "",
)

// ==================== 应用提取状态 ====================

data class ExtractUiState(
    val apps: List<AppExtractor.InstalledApp> = emptyList(),
    val loading: Boolean = false,
    /** 正在提取的应用包名集合 */
    val extracting: Set<String> = emptySet(),
    /** 批量提取进度 */
    val batchTotal: Int = 0,
    val batchDone: Int = 0,
    val batchCurrent: String = "",
    val batchRunning: Boolean = false,
    /** 批量提取完成消息 */
    val batchMessage: String = "",
    /** 提取结果：包名 → (是否成功, 消息) */
    val results: Map<String, Pair<Boolean, String>> = emptyMap(),
)

/** Shizuku（ADB 权限）状态 */
enum class ShizukuStatus { NOT_RUNNING, NEED_PERMISSION, GRANTED }

class ApkViewModel(app: Application) : AndroidViewModel(app) {
    private val apkOrganizer = ApkOrganizer(app)
    private val appExtractor = AppExtractor(app)
    private val settingsRepo = SettingsRepository(app)
    private val permissionAdapter = PermissionAdapter(app)
    private val updateChecker = UpdateChecker(app)
    private val updateInstaller = UpdateInstaller(app)

    val settings: StateFlow<AppSettings> = settingsRepo.settings.stateIn(
        viewModelScope, SharingStarted.Eagerly, AppSettings()
    )

    // ---- 存储空间 ----
    private val _storageInfo = MutableStateFlow(StorageInfo())
    val storageInfo: StateFlow<StorageInfo> = _storageInfo.asStateFlow()

    data class StorageInfo(val total: Long = 0L, val free: Long = 0L) {
        val used: Long get() = (total - free).coerceAtLeast(0L)
        val usedFraction: Float get() = if (total > 0) used.toFloat() / total else 0f
    }

    // ---- APK 归纳 ----
    private val _organizeState = MutableStateFlow(OrganizeUiState())
    val organizeState: StateFlow<OrganizeUiState> = _organizeState.asStateFlow()
    private var organizeJob: Job? = null

    /**
     * 归纳目录内「同应用多版本」分组（清理旧版本功能的预览数据源）。
     * 纯内存分组、随扫描结果自动更新，无需单独扫描。
     */
    val oldVersionGroups: StateFlow<List<ApkOrganizer.VersionGroup>> =
        organizeState.map { ApkOrganizer.groupOldVersions(it.apks) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    /** 进入页面是否自动扫描过（防切页重复扫描） */
    private var autoScanRequested = false

    /** 是否应在进入整理页时自动扫描（有存储权限且本次会话未扫过） */
    fun shouldAutoScan(): Boolean = !autoScanRequested && permissionAdapter.canScanStorage()

    // ---- 应用提取 ----
    private val _extractState = MutableStateFlow(ExtractUiState())
    val extractState: StateFlow<ExtractUiState> = _extractState.asStateFlow()
    private var extractJob: Job? = null

    // ---- Shizuku（ADB 权限）----
    private val _shizukuStatus = MutableStateFlow(ShizukuStatus.NOT_RUNNING)
    val shizukuStatus: StateFlow<ShizukuStatus> = _shizukuStatus.asStateFlow()

    private val binderReceivedListener = rikka.shizuku.Shizuku.OnBinderReceivedListener { refreshShizukuStatus() }
    private val binderDeadListener = rikka.shizuku.Shizuku.OnBinderDeadListener {
        _shizukuStatus.value = ShizukuStatus.NOT_RUNNING
    }
    private val requestPermissionListener =
        rikka.shizuku.Shizuku.OnRequestPermissionResultListener { _, _ -> refreshShizukuStatus() }

    init {
        // 全部初始化操作加防御性异常捕获，防止任一步骤失败导致 ViewModel 创建崩溃
        runCatching { refreshStorage() }
        runCatching { updateStoragePermission() }
        runCatching { refreshShizukuStatus() }
        // Shizuku 删除兜底：卓易通等兼容环境的代理 FS 静默拒绝应用进程删除时，
        // 以 shell 身份删除（未激活 Shizuku 时该钩子内部直接返回 false）
        runCatching { apkOrganizer.shizukuDeleter = { path -> appExtractor.deleteViaShizuku(path) } }
        // Shizuku 服务监听：服务启动/断开/授权结果变化时刷新状态
        runCatching {
            rikka.shizuku.Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            rikka.shizuku.Shizuku.addBinderDeadListener(binderDeadListener)
            rikka.shizuku.Shizuku.addRequestPermissionResultListener(requestPermissionListener)
        }
        // 启动时自动检查 OTA 更新（静默，有新版本才提示）
        runCatching { checkForUpdate(silent = true) }
    }

    override fun onCleared() {
        runCatching {
            rikka.shizuku.Shizuku.removeBinderReceivedListener(binderReceivedListener)
            rikka.shizuku.Shizuku.removeBinderDeadListener(binderDeadListener)
            rikka.shizuku.Shizuku.removeRequestPermissionResultListener(requestPermissionListener)
        }
        // 释放 Shizuku 用户服务
        runCatching { appExtractor.release() }
        super.onCleared()
    }

    fun refreshShizukuStatus() {
        _shizukuStatus.value = when {
            !appExtractor.isShizukuAlive() -> ShizukuStatus.NOT_RUNNING
            appExtractor.isShizukuGranted() -> ShizukuStatus.GRANTED
            else -> ShizukuStatus.NEED_PERMISSION
        }
    }

    /** 请求 Shizuku 授权（弹系统授权框；设备无 Shizuku 时无操作，UI 提示引导） */
    fun requestShizukuPermission() {
        appExtractor.requestShizukuPermission()
        // 部分设备授权框关闭后 listener 不回调，延迟兜底刷新
        viewModelScope.launch {
            kotlinx.coroutines.delay(1500)
            refreshShizukuStatus()
        }
    }

    private fun refreshStorage() {
        runCatching {
            val stat = StatFs(Environment.getExternalStorageDirectory().absolutePath)
            _storageInfo.value = StorageInfo(stat.totalBytes, stat.availableBytes)
        }
    }

    // ---- 存储权限（归纳功能需要） ----

    fun updateStoragePermission() {
        _organizeState.update { it.copy(hasStoragePermission = permissionAdapter.canScanStorage()) }
        refreshStorage()
    }

    /** 请求存储权限：自动选择标准/降级路径 */
    fun requestStoragePermission(): android.content.Intent? = permissionAdapter.createFullStorageIntent()

    /** 运行时存储权限数组（降级模式，车机无全盘授权页时） */
    fun legacyStoragePermissions(): Array<String> = permissionAdapter.legacyStoragePermissions()

    // ---- APK 归纳 ----

    /** 扫描所有存储卷中的 APK 文件（force=false 优先用缓存秒出列表，force=true 强制全盘重扫） */
    fun scanApks(force: Boolean = false) {
        val current = _organizeState.value
        if (current.phase == OrganizePhase.SCANNING || current.phase == OrganizePhase.ORGANIZING ||
            current.cleaning || current.cleaningOld
        ) return
        autoScanRequested = true
        val old = organizeJob
        organizeJob = viewModelScope.launch {
            // 等待上一个扫描/归纳任务真正退出，避免新旧任务短暂并发
            old?.cancelAndJoin()
            // 缓存优先：上次结果仍有效（文件存在且大小一致）则直接展示，免全盘重扫
            if (!force) {
                val cached = runCatching { apkOrganizer.loadScanCache() }.getOrNull()
                if (cached != null) {
                    _organizeState.value = OrganizeUiState(
                        phase = OrganizePhase.READY,
                        apks = cached,
                        totalCount = cached.size,
                        hasStoragePermission = current.hasStoragePermission,
                        // 默认勾选完整性正常且未归纳过的文件（损坏/非标准包/已归纳默认不勾）
                        selectedPaths = cached
                            .filter { it.integrity == ApkOrganizer.ApkIntegrity.OK && !it.alreadyOrganized }
                            .map { it.sourceFile.absolutePath }
                            .toSet(),
                    )
                    return@launch
                }
            }
            _organizeState.value = OrganizeUiState(
                phase = OrganizePhase.SCANNING,
                hasStoragePermission = current.hasStoragePermission,
                currentName = "正在扫描 APK…",
            )
            try {
                var lastEmit = 0L
                val list = apkOrganizer.scanAll { p ->
                    // 节流：150ms 内合并进度回调，防低端车机 SoC 重组风暴
                    val now = System.currentTimeMillis()
                    if (now - lastEmit >= 150) {
                        lastEmit = now
                        _organizeState.value = _organizeState.value.copy(
                            currentName = "已扫描 ${p.scanned} 个 · ${p.currentName}",
                        )
                    }
                }
                runCatching { apkOrganizer.saveScanCache(list) }
                _organizeState.value = _organizeState.value.copy(
                    phase = if (list.isEmpty()) OrganizePhase.IDLE else OrganizePhase.READY,
                    apks = list,
                    totalCount = list.size,
                    // 默认勾选完整性正常且未归纳过的文件（损坏/非标准包/已归纳默认不勾）
                    selectedPaths = list
                        .filter { it.integrity == ApkOrganizer.ApkIntegrity.OK && !it.alreadyOrganized }
                        .map { it.sourceFile.absolutePath }
                        .toSet(),
                    message = if (list.isEmpty()) "未找到 APK 文件" else "",
                    currentName = "",
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                _organizeState.value = _organizeState.value.copy(
                    phase = OrganizePhase.IDLE,
                    message = "扫描失败：${e.message ?: e.javaClass.simpleName}",
                )
            }
        }
    }

    /** 切换单个 APK 的勾选状态（归纳前预览） */
    fun toggleSelect(path: String) {
        _organizeState.update { s ->
            val sel = if (path in s.selectedPaths) s.selectedPaths - path else s.selectedPaths + path
            s.copy(selectedPaths = sel)
        }
    }

    /**
     * 切换存储卷筛选（null=全部）。
     * 切换后勾选自动重置为当前筛选范围（完整性异常/已归纳的文件默认不勾，用户可手动勾上）。
     */
    fun setVolumeFilter(volume: String?) {
        _organizeState.update { s ->
            val filtered = s.apks.filter { volume == null || it.volumeName == volume }
            s.copy(
                selectedVolume = volume,
                selectedPaths = filtered
                    .filter { it.integrity == ApkOrganizer.ApkIntegrity.OK && !it.alreadyOrganized }
                    .map { it.sourceFile.absolutePath }
                    .toSet(),
            )
        }
    }

    /** 全选 / 全不选（作用于当前卷筛选范围） */
    fun selectAll(selected: Boolean) {
        _organizeState.update { s ->
            val filtered = s.apks
                .filter { s.selectedVolume == null || it.volumeName == s.selectedVolume }
                .map { it.sourceFile.absolutePath }
                .toSet()
            s.copy(
                selectedPaths = if (selected) s.selectedPaths + filtered else s.selectedPaths - filtered,
            )
        }
    }

    /** 一键归纳：将勾选且属于当前卷筛选的 APK 移动/复制到「APK归纳」目录并重命名 */
    fun organizeAllApks() {
        val s = _organizeState.value
        if (s.phase != OrganizePhase.READY || s.apks.isEmpty() || s.cleaning || s.cleaningOld) return
        val targets = s.apks.filter {
            it.sourceFile.absolutePath in s.selectedPaths &&
                !it.inTargetDir &&
                (s.selectedVolume == null || it.volumeName == s.selectedVolume)
        }
        if (targets.isEmpty()) return
        _organizeState.value = s.copy(
            phase = OrganizePhase.ORGANIZING, progress = 0f, doneCount = 0, totalCount = targets.size,
        )
        val old = organizeJob
        organizeJob = viewModelScope.launch {
            old?.cancelAndJoin()
            try {
                val mode = settings.value.apkOrganizeMode
                val results = apkOrganizer.organizeAll(targets, mode) { done, total ->
                    _organizeState.value = _organizeState.value.copy(
                        progress = done.toFloat() / total.coerceAtLeast(1),
                        doneCount = done,
                        totalCount = total,
                    )
                }
                // 归纳后源文件已变更，扫描缓存失效
                runCatching { apkOrganizer.clearScanCache() }
                val ok = results.count { it.success }
                _organizeState.value = _organizeState.value.copy(
                    phase = OrganizePhase.DONE,
                    progress = 1f,
                    successCount = ok,
                    message = "成功 $ok / 共 ${results.size}",
                    // 归纳后源文件已移动/改名，列表数据过期；APK库/归纳页重新扫描后刷新
                    apks = emptyList(),
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                _organizeState.value = _organizeState.value.copy(
                    phase = OrganizePhase.DONE,
                    message = "归纳失败：${e.message ?: e.javaClass.simpleName}",
                )
            }
        }
    }

    /**
     * 清理重复文件：删除当前卷筛选下已归纳的源文件副本。
     * 删除前逐个校验「同应用 + 同版本 + 同签名」，不一致的自动保留；
     * 完成后清缓存并强制重扫刷新列表。
     */
    fun cleanDuplicates() {
        val s = _organizeState.value
        if (s.phase != OrganizePhase.READY || s.cleaning || s.cleaningOld || s.apks.isEmpty()) return
        val targets = s.apks.filter {
            it.alreadyOrganized && !it.inTargetDir &&
                (s.selectedVolume == null || it.volumeName == s.selectedVolume)
        }
        if (targets.isEmpty()) return
        _organizeState.value = s.copy(cleaning = true, cleanMessage = "")
        val old = organizeJob
        organizeJob = viewModelScope.launch {
            old?.cancelAndJoin()
            try {
                var deleted = 0
                for (apk in targets) {
                    if (apkOrganizer.deleteDuplicate(apk)) deleted++
                }
                runCatching { apkOrganizer.clearScanCache() }
                _organizeState.value = _organizeState.value.copy(
                    cleaning = false,
                    cleanMessage = when {
                        deleted == targets.size -> "已清理 $deleted 个重复文件"
                        deleted == 0 -> "未清理：文件与归纳目录版本不一致，已全部保留"
                        else -> "已清理 $deleted / ${targets.size} 个，其余版本不一致已保留"
                    },
                )
                // 删除后强制重扫，列表立即反映最新状态
                scanApks(force = true)
            } catch (e: kotlinx.coroutines.CancellationException) {
                _organizeState.value = _organizeState.value.copy(cleaning = false)
                throw e
            } catch (e: Throwable) {
                _organizeState.value = _organizeState.value.copy(
                    cleaning = false,
                    cleanMessage = "清理失败：${e.message ?: e.javaClass.simpleName}",
                )
            }
        }
    }

    /**
     * 清理归纳目录内的旧版本与冗余副本：每个分组保留 versionCode 最高的一个。
     * 删除前由 [ApkOrganizer.deleteOldVersionFile] 逐个复验包名与版本；
     * 完成后清缓存并强制重扫刷新列表。
     */
    fun cleanOldVersions() {
        val s = _organizeState.value
        val groups = oldVersionGroups.value
        if (s.phase != OrganizePhase.READY || s.cleaning || s.cleaningOld || groups.isEmpty()) return
        _organizeState.update { it.copy(cleaningOld = true, cleanOldMessage = "") }
        val old = organizeJob
        organizeJob = viewModelScope.launch {
            old?.cancelAndJoin()
            try {
                val total = groups.sumOf { it.oldCount }
                var deleted = 0
                for (g in groups) {
                    for (o in g.olds) {
                        if (apkOrganizer.deleteOldVersionFile(o, g.packageName, g.keep.versionCode)) deleted++
                    }
                }
                runCatching { apkOrganizer.clearScanCache() }
                _organizeState.value = _organizeState.value.copy(
                    cleaningOld = false,
                    cleanOldMessage = when {
                        deleted == total -> "已清理 $deleted 个旧版本/冗余副本，每组保留最新版"
                        deleted == 0 -> "未清理：文件复验未通过或删除被系统限制，已全部保留"
                        else -> "已清理 $deleted / $total 个，其余删除失败或文件已被移动" +
                            "（卓易通等兼容环境可能限制删除，可在文件管理器「兼容应用数据」内手动删除）"
                    },
                )
                // 清理后强制重扫，列表与分组立即反映最新状态
                scanApks(force = true)
            } catch (e: kotlinx.coroutines.CancellationException) {
                _organizeState.value = _organizeState.value.copy(cleaningOld = false)
                throw e
            } catch (e: Throwable) {
                _organizeState.value = _organizeState.value.copy(
                    cleaningOld = false,
                    cleanOldMessage = "清理失败：${e.message ?: e.javaClass.simpleName}",
                )
            }
        }
    }

    // ---- APK 库（本地 APK 浏览 / 安装 / 删除，与归纳页共用扫描数据） ----

    /** APK 库页轻量状态：删除进行中与提示消息 */
    data class LibraryUiState(
        val deleting: Boolean = false,
        val installMessage: String = "",
        val deleteMessage: String = "",
    )

    private val _libraryState = MutableStateFlow(LibraryUiState())
    val libraryState: StateFlow<LibraryUiState> = _libraryState.asStateFlow()

    /** APK 图标内存缓存（路径:大小 → 位图；null 表示解析过但无图标，避免重复解析浪费 IO） */
    private val iconCache = mutableMapOf<String, ImageBitmap?>()
    private val iconLock = Mutex()

    private fun iconKey(apk: ApkOrganizer.ApkInfo): String =
        "${apk.sourceFile.absolutePath}:${apk.size}"

    /** 同步取缓存图标（未命中返回 null，列表先显示占位再异步加载） */
    fun cachedIcon(apk: ApkOrganizer.ApkInfo): ImageBitmap? = iconCache[iconKey(apk)]

    /** 异步解析 APK 图标（IO 线程；结果缓存，同文件不重复解析） */
    suspend fun loadIcon(apk: ApkOrganizer.ApkInfo): ImageBitmap? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val key = iconKey(apk)
            iconLock.withLock {
                if (iconCache.containsKey(key)) return@withLock iconCache[key]
                val bmp = runCatching {
                    apkOrganizer.loadApkIcon(apk.sourceFile)?.let { drawableToImageBitmap(it) }
                }.getOrNull()
                iconCache[key] = bmp
                bmp
            }
        }

    /** 同步取缓存图标（路径+大小键；文件页目录浏览中的 .apk 文件使用） */
    fun cachedIconFor(path: String, size: Long): ImageBitmap? = iconCache["$path:$size"]

    /** 异步解析 APK 图标（路径+大小键，与归纳/APK库共用同一缓存，同文件不重复解析） */
    suspend fun loadIconFor(path: String, size: Long): ImageBitmap? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val key = "$path:$size"
            iconLock.withLock {
                if (iconCache.containsKey(key)) return@withLock iconCache[key]
                val bmp = runCatching {
                    apkOrganizer.loadApkIcon(java.io.File(path))?.let { drawableToImageBitmap(it) }
                }.getOrNull()
                iconCache[key] = bmp
                bmp
            }
        }

    /** 从 APK 库安装：调起系统安装器（需「安装未知应用」权限，未授权时提示） */
    fun installApkFromLibrary(apk: ApkOrganizer.ApkInfo) {
        when (updateInstaller.install(apk.sourceFile)) {
            UpdateInstaller.InstallResult.Started -> {
                // 调起成功，系统安装页接管
                _libraryState.value = LibraryUiState()
            }
            UpdateInstaller.InstallResult.NeedInstallPermission -> {
                _libraryState.value = LibraryUiState(
                    installMessage = "需授权「安装未知应用」权限，请在系统设置允许后重试",
                )
            }
            UpdateInstaller.InstallResult.NoInstaller -> {
                _libraryState.value = LibraryUiState(installMessage = "无法调起系统安装器")
            }
        }
    }

    /** 从 APK 库删除单个 APK 文件（确认后调用；成功后列表即时移除并清缓存） */
    fun deleteApk(apk: ApkOrganizer.ApkInfo) {
        if (_libraryState.value.deleting) return
        _libraryState.value = _libraryState.value.copy(deleting = true)
        viewModelScope.launch {
            // FileOps 回退链：File.delete → Files.delete → Shizuku（shell 身份）删除
            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                FileOps.deleteFile(apk.sourceFile) { path -> appExtractor.deleteViaShizuku(path) }
            }
            if (result.ok) {
                // 文件已删，扫描缓存失效；归纳页/APK库列表同步移除该条
                runCatching { apkOrganizer.clearScanCache() }
                _organizeState.update { s ->
                    s.copy(apks = s.apks.filter { a -> a.sourceFile.absolutePath != apk.sourceFile.absolutePath })
                }
                _libraryState.value = LibraryUiState()
            } else {
                _libraryState.value = _libraryState.value.copy(
                    deleting = false,
                    deleteMessage = "删除失败（${result.reason}）。卓易通/鸿蒙兼容环境可能限制删除，" +
                        "可在文件管理器「我的手机 → 兼容应用数据」内手动删除",
                )
            }
        }
    }

    /** 清除 APK 库提示消息（Snackbar 展示后调用） */
    fun clearLibraryMessages() {
        _libraryState.value = _libraryState.value.copy(installMessage = "", deleteMessage = "")
    }

    /** 取消当前归纳任务（回到空闲） */
    fun resetOrganize() {
        organizeJob?.cancel()
        _organizeState.value = OrganizeUiState(hasStoragePermission = _organizeState.value.hasStoragePermission)
    }

    // ---- 应用提取 ----

    /** 进入提取页是否自动加载过应用列表（防切页重复加载） */
    private var autoLoadAppsRequested = false

    /** 是否应在进入提取页时自动加载已安装应用列表 */
    fun shouldAutoLoadApps(): Boolean = !autoLoadAppsRequested

    /** 加载已安装应用列表（含系统应用） */
    fun loadInstalledApps() {
        if (_extractState.value.loading) return
        autoLoadAppsRequested = true
        _extractState.value = _extractState.value.copy(loading = true)
        viewModelScope.launch {
            val apps = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                appExtractor.listInstalledApps()
            }
            _extractState.value = _extractState.value.copy(apps = apps, loading = false)
        }
    }

    /** 当前应用是否为自身（提取自己无意义） */
    fun isSelfApp(app: AppExtractor.InstalledApp): Boolean = appExtractor.isSelf(app)

    /** 提取单个应用 */
    fun extractApp(app: AppExtractor.InstalledApp) {
        if (app.packageName in _extractState.value.extracting) return
        _extractState.update { it.copy(extracting = it.extracting + app.packageName) }
        viewModelScope.launch {
            try {
                val result = appExtractor.extract(app)
                _extractState.update {
                    it.copy(
                        extracting = it.extracting - app.packageName,
                        results = it.results + (app.packageName to (result.success to result.message)),
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                _extractState.update {
                    it.copy(
                        extracting = it.extracting - app.packageName,
                        results = it.results + (app.packageName to (false to "提取失败：${e.message ?: "未知错误"}")),
                    )
                }
            }
        }
    }

    /** 批量提取给定列表（通常为当前筛选结果），UI 侧先弹确认框 */
    fun extractBatch(apps: List<AppExtractor.InstalledApp>) {
        if (_extractState.value.batchRunning) return
        val targets = apps.filter { !appExtractor.isSelf(it) }
        if (targets.isEmpty()) return
        val batchPkgs = targets.map { it.packageName }.toSet()
        extractJob?.cancel()
        _extractState.value = _extractState.value.copy(
            batchRunning = true,
            batchTotal = targets.size,
            batchDone = 0,
            batchCurrent = "",
            extracting = _extractState.value.extracting + batchPkgs,
        )
        extractJob = viewModelScope.launch {
            try {
                val results = appExtractor.extractAll(targets) { done, total, app ->
                    _extractState.value = _extractState.value.copy(
                        batchDone = done, batchTotal = total, batchCurrent = app.appName,
                    )
                }
                val resultMap = results.associate { r -> r.app.packageName to (r.success to r.message) }
                val ok = results.count { it.success }
                _extractState.update {
                    it.copy(
                        batchRunning = false,
                        extracting = it.extracting - batchPkgs,
                        results = it.results + resultMap,
                        batchMessage = "批量提取完成：成功 $ok / 共 ${results.size}",
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                _extractState.update { it.copy(batchRunning = false, extracting = it.extracting - batchPkgs) }
                throw e
            } catch (e: Throwable) {
                _extractState.update {
                    it.copy(
                        batchRunning = false,
                        extracting = it.extracting - batchPkgs,
                        batchMessage = "批量提取失败：${e.message ?: e.javaClass.simpleName}",
                    )
                }
            }
        }
    }

    /** 重试上次批量提取中失败的应用 */
    fun retryFailedExtracts() {
        val failedPkgs = _extractState.value.results.filterValues { !it.first }.keys
        if (failedPkgs.isEmpty()) return
        val apps = _extractState.value.apps.filter { it.packageName in failedPkgs }
        if (apps.isNotEmpty()) extractBatch(apps)
    }

    /** 批量提取结果中失败的数量（>0 时显示重试入口） */
    fun failedExtractCount(): Int = _extractState.value.results.count { !it.value.first }

    /** 取消批量提取 */
    fun cancelBatchExtract() {
        extractJob?.cancel()
        _extractState.update { it.copy(batchRunning = false) }
    }

    /** 清除某应用的提取结果提示 */
    fun clearExtractResult(packageName: String) {
        _extractState.update { it.copy(results = it.results - packageName) }
    }

    /** 目标目录路径（UI 展示用） */
    fun organizeTargetPath(): String = apkOrganizer.targetDir().absolutePath
    fun extractTargetPath(): String = appExtractor.extractDir.absolutePath

    /** 存储权限授权选项链（比亚迪等车机上的多入口降级） */
    fun storageGrantOptions(): List<com.jingcun.cleaner.util.PermissionAdapter.GrantOption> =
        permissionAdapter.grantOptions()

    /** 是否为比亚迪/DiLink 车机（关于页展示适配信息） */
    fun isBydDevice(): Boolean = com.jingcun.cleaner.util.PermissionAdapter.isBydDevice()

    /** DiLink 版本号（非比亚迪返回 null） */
    fun diLinkVersion(): String? = com.jingcun.cleaner.util.PermissionAdapter.diLinkVersion()

    /** 关于页设备备注（如「检测到比亚迪 DiLink 5.1 车机」；非比亚迪返回 null） */
    fun deviceNote(): String? {
        if (!isBydDevice()) return null
        val v = diLinkVersion()
        return if (v != null) "已适配比亚迪 DiLink $v 车机" else "已适配比亚迪车机"
    }

    // ---- 文件页桥接（v4.0）----

    /** Shizuku（shell 身份）删除兜底：注入给 FileViewModel 的删除回退链（suspend 通道） */
    suspend fun deleteViaShizuku(path: String): Boolean =
        runCatching { appExtractor.deleteViaShizuku(path) }.getOrDefault(false)

    /** 从文件页/分类列表直接安装 APK 文件（调起系统安装器；提示信息复用 libraryState.installMessage） */
    fun installApkFile(file: java.io.File) {
        when (updateInstaller.install(file)) {
            UpdateInstaller.InstallResult.Started -> {
                _libraryState.value = LibraryUiState()
            }
            UpdateInstaller.InstallResult.NeedInstallPermission -> {
                _libraryState.value = LibraryUiState(
                    installMessage = "需授权「安装未知应用」权限，请在系统设置允许后重试",
                )
            }
            UpdateInstaller.InstallResult.NoInstaller -> {
                _libraryState.value = LibraryUiState(installMessage = "无法调起系统安装器")
            }
        }
    }

    // ---- 设置 ----
    fun setApkOrganizeMode(v: ApkOrganizeMode) = viewModelScope.launch { settingsRepo.setApkOrganizeMode(v) }
    fun setScreenOrientation(v: ScreenOrientation) = viewModelScope.launch { settingsRepo.setScreenOrientation(v) }
    fun setThemeMode(v: ThemeMode) = viewModelScope.launch { settingsRepo.setThemeMode(v) }
    fun setHomePage(v: com.jingcun.cleaner.data.HomePage) = viewModelScope.launch { settingsRepo.setHomePage(v) }

    // ---- OTA 在线更新 ----
    /** OTA 更新状态机：空闲/检查中/有新版本/下载中/已下载/出错 */
    enum class UpdatePhase { IDLE, CHECKING, AVAILABLE, DOWNLOADING, DOWNLOADED, ERROR }

    data class UpdateUiState(
        val phase: UpdatePhase = UpdatePhase.IDLE,
        val info: UpdateChecker.UpdateInfo? = null,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = 0L,
        val message: String = "",
        /** 是否来自启动时静默检查（用于决定是否自动弹窗） */
        val silent: Boolean = false,
        /** 是否来自用户手动触发（用于决定是否提示"已是最新版本"） */
        val manual: Boolean = false,
        /** 更新弹窗是否已被用户关闭（关闭后设置页仍可下载，弹窗不再自动弹出） */
        val dialogDismissed: Boolean = false,
    ) {
        val percent: Float get() = if (totalBytes > 0) downloadedBytes.toFloat() / totalBytes else 0f
    }

    private val _updateState = MutableStateFlow(UpdateUiState())
    val updateState: StateFlow<UpdateUiState> = _updateState.asStateFlow()
    private var updateJob: Job? = null
    private var downloadedApk: java.io.File? = null

    /** 当前版本号（用于设置页展示） */
    fun currentVersionName(): String = updateChecker.currentVersionName()

    /**
     * 检查更新。
     * @param silent true=启动时静默检查（仅当有新版本才提示）；false=用户手动触发（无论结果都给反馈）
     */
    fun checkForUpdate(silent: Boolean = false) {
        if (_updateState.value.phase == UpdatePhase.CHECKING ||
            _updateState.value.phase == UpdatePhase.DOWNLOADING) return
        _updateState.value = UpdateUiState(phase = UpdatePhase.CHECKING, silent = silent, manual = !silent)
        updateJob?.cancel()
        updateJob = viewModelScope.launch {
            try {
                val result = updateChecker.checkForUpdate()
                _updateState.value = when (result) {
                    is UpdateChecker.CheckResult.HasUpdate ->
                        UpdateUiState(phase = UpdatePhase.AVAILABLE, info = result.info, manual = !silent)
                    is UpdateChecker.CheckResult.NoUpdate ->
                        UpdateUiState(phase = UpdatePhase.IDLE, manual = !silent,
                            message = if (!silent) "已是最新版本" else "")
                    is UpdateChecker.CheckResult.Failed ->
                        UpdateUiState(phase = UpdatePhase.ERROR, manual = !silent,
                            message = result.reason)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                _updateState.value = UpdateUiState(phase = UpdatePhase.ERROR, manual = !silent,
                    message = e.message ?: "检查失败")
            }
        }
    }

    /** 开始下载新版本 APK */
    fun downloadUpdate() {
        val info = _updateState.value.info ?: return
        if (_updateState.value.phase == UpdatePhase.DOWNLOADING) return
        _updateState.value = _updateState.value.copy(
            phase = UpdatePhase.DOWNLOADING,
            downloadedBytes = 0L,
            totalBytes = info.fileSize,
            message = "",
        )
        updateJob?.cancel()
        updateJob = viewModelScope.launch {
            try {
                val file = updateInstaller.download(info.downloadUrl, info.digest) { p ->
                    _updateState.value = _updateState.value.copy(
                        downloadedBytes = p.downloaded, totalBytes = p.total
                    )
                }
                if (file != null) {
                    downloadedApk = file
                    _updateState.value = _updateState.value.copy(phase = UpdatePhase.DOWNLOADED)
                } else {
                    _updateState.value = _updateState.value.copy(
                        phase = UpdatePhase.ERROR, message = "下载失败，请检查网络后重试"
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                updateInstaller.cleanDownloaded()
                // 仅在仍处于「下载中」时重置：用户主动取消（dismissUpdate）已把状态转为
                // AVAILABLE + dialogDismissed，此处不得整体覆盖丢失「发现新版本」信息
                if (_updateState.value.phase == UpdatePhase.DOWNLOADING) {
                    _updateState.value = UpdateUiState()
                }
                throw e
            } catch (e: Throwable) {
                _updateState.value = _updateState.value.copy(
                    phase = UpdatePhase.ERROR, message = "下载失败：${e.message ?: "未知错误"}"
                )
            }
        }
    }

    /** 引导式安装：调起系统安装器，由用户确认安装 */
    fun installUpdate() {
        val apk = downloadedApk ?: return
        when (updateInstaller.install(apk)) {
            UpdateInstaller.InstallResult.Started -> {
                // 调起成功后不重置状态，让用户在系统安装页完成操作
            }
            UpdateInstaller.InstallResult.NeedInstallPermission -> {
                _updateState.value = _updateState.value.copy(
                    phase = UpdatePhase.ERROR,
                    message = "需授权「安装未知应用」权限，请在系统设置中允许本应用安装 APK"
                )
                pendingInstallApk = apk
            }
            UpdateInstaller.InstallResult.NoInstaller -> {
                _updateState.value = _updateState.value.copy(
                    phase = UpdatePhase.ERROR, message = "无法调起系统安装器"
                )
            }
        }
    }

    /** 待安装的 APK（授权后重试安装用） */
    private var pendingInstallApk: java.io.File? = null

    /** 授权「安装未知应用」后重试安装 */
    fun retryInstallAfterPermission() {
        pendingInstallApk?.let { apk ->
            pendingInstallApk = null
            _updateState.value = _updateState.value.copy(phase = UpdatePhase.DOWNLOADED)
            installUpdate()
        }
    }

    /** 关闭更新弹窗（用户点击"稍后"或"取消"）：保留状态，设置页仍可操作 */
    fun dismissUpdate() {
        val current = _updateState.value
        when (current.phase) {
            UpdatePhase.DOWNLOADING -> {
                updateJob?.cancel()
                updateInstaller.cleanDownloaded()
                _updateState.value = current.copy(phase = UpdatePhase.AVAILABLE, dialogDismissed = true)
            }
            UpdatePhase.AVAILABLE -> {
                _updateState.value = current.copy(dialogDismissed = true)
            }
            UpdatePhase.DOWNLOADED -> {
                _updateState.value = current.copy(dialogDismissed = true)
            }
            else -> {
                _updateState.value = UpdateUiState()
            }
        }
    }

    /** 完全清除更新状态（用户主动重新检查时调用） */
    fun clearUpdateState() {
        updateJob?.cancel()
        updateInstaller.cleanDownloaded()
        downloadedApk = null
        _updateState.value = UpdateUiState()
    }

    /** 重新检查更新（用户在错误状态下点击重试） */
    fun retryCheckUpdate() {
        clearUpdateState()
        checkForUpdate(silent = false)
    }
}
