@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.jingcun.cleaner.ui.files

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jingcun.cleaner.apk.ApkOrganizer
import com.jingcun.cleaner.fs.FileCategory
import com.jingcun.cleaner.fs.FileClassifier
import com.jingcun.cleaner.fs.TransferMode
import com.jingcun.cleaner.fs.VfsOps
import com.jingcun.cleaner.fs.VolumeInfo
import com.jingcun.cleaner.ui.ApkViewModel
import com.jingcun.cleaner.util.formatBytes
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 分类快捷入口全集（APK 由 ApkViewModel 扫描数据支撑，其余走 MediaStore 聚合） */
private val categoryOrder = listOf(
    FileCategory.APK, FileCategory.IMAGE, FileCategory.VIDEO,
    FileCategory.AUDIO, FileCategory.DOC, FileCategory.DOWNLOAD,
)

private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

private fun formatDate(ts: Long): String =
    if (ts <= 0) "" else dateFormat.format(Date(ts))

/**
 * 文件页（v4.0 新首页）：卷侧栏 + 面包屑浏览 + 多选批量操作 + 分类快捷入口。
 *
 * 车机适配：宽屏左侧卷侧栏；触控目标 ≥52dp；横竖屏沿用全局方向设置。
 */
@Composable
fun FilesScreen(isWide: Boolean = false) {
    val vm: FileViewModel = viewModel()
    val apkVm: ApkViewModel = viewModel()
    val state by vm.uiState.collectAsState()
    val op by vm.opState.collectAsState()
    val conflict by vm.conflictRequest.collectAsState()
    val organizeState by apkVm.organizeState.collectAsState()
    val libraryState by apkVm.libraryState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    // 注入 Shizuku 删除兜底（卓易通等兼容环境的删除/移动回退链需要）
    LaunchedEffect(Unit) { vm.shizukuDelete = { path -> apkVm.deleteViaShizuku(path) } }
    LaunchedEffect(Unit) { apkVm.updateStoragePermission() }

    val hasPermission = organizeState.hasStoragePermission

    // 权限授权链（与归纳页一致的降级路径）
    var showGrantOptions by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        apkVm.updateStoragePermission()
        vm.refreshVolumes()
        if (!apkVm.organizeState.value.hasStoragePermission) showGrantOptions = true
    }
    val runtimePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { apkVm.updateStoragePermission() }
    val requestPermission: () -> Unit = {
        val fullIntent = apkVm.requestStoragePermission()
        if (fullIntent != null) {
            runCatching { permissionLauncher.launch(fullIntent) }
                .onFailure { runtimePermissionLauncher.launch(apkVm.legacyStoragePermissions()) }
        } else {
            runtimePermissionLauncher.launch(apkVm.legacyStoragePermissions())
        }
    }

    // 提示消息 → Snackbar
    LaunchedEffect(state.message) {
        if (state.message.isNotBlank()) snackbarHostState.showSnackbar(state.message)
    }
    LaunchedEffect(libraryState.installMessage) {
        if (libraryState.installMessage.isNotBlank()) {
            snackbarHostState.showSnackbar(libraryState.installMessage)
            apkVm.clearLibraryMessages()
        }
    }

    // APK 分类：自动触发全卷扫描（含 U盘），数据来自 ApkViewModel（与归纳/APK库同源）
    LaunchedEffect(state.category, organizeState.phase) {
        if (state.category == FileCategory.APK && organizeState.apks.isEmpty() &&
            apkVm.shouldAutoScan()
        ) apkVm.scanApks()
    }

    // 对话框状态
    var showNewFolder by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<FileEntry?>(null) }
    var fileActionTarget by remember { mutableStateOf<FileEntry?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var dirPickerMode by remember { mutableStateOf<TransferMode?>(null) }
    var showSortPanel by remember { mutableStateOf(false) }

    // 条目点击：多选模式下为切换选中；普通模式下目录进入/文件弹操作菜单
    val entryTap: (FileEntry) -> Unit = { entry ->
        if (state.selection.isNotEmpty()) {
            vm.toggleSelect(entry.file.absolutePath)
        } else if (entry.isDir) {
            vm.openDir(entry.file)
        } else {
            fileActionTarget = entry
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (state.selection.isNotEmpty()) {
                SelectionBottomBar(
                    count = state.selection.size,
                    onCopy = { dirPickerMode = TransferMode.COPY },
                    onMove = { dirPickerMode = TransferMode.MOVE },
                    onDelete = { showDeleteConfirm = true },
                    onRename = {
                        // 单选时可直接重命名；分类视图下选中项不在 entries，按路径兜底构造
                        val path = state.selection.firstOrNull()
                        val entry = state.entries.firstOrNull { it.file.absolutePath == path }
                            ?: path?.let { FileEntry.of(File(it)) }
                        if (state.selection.size == 1 && entry != null) renameTarget = entry
                    },
                    onSelectAll = {
                        // APK 分类数据在 ApkViewModel（organizeState.apks），需显式路径全选；
                        // 其余分类/目录走 uiState 内的 entries/categoryItems
                        if (state.category == FileCategory.APK) {
                            vm.selectPaths(organizeState.apks.map { it.sourceFile.absolutePath }, true)
                        } else {
                            vm.selectAll(true)
                        }
                    },
                    onClear = { vm.clearSelection() },
                )
            }
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            OpBanner(state = op, onCancel = { vm.cancelOp() })

            if (!hasPermission) {
                StoragePermissionGate(onRequest = requestPermission)
                return@Column
            }

            if (state.volumes.isEmpty()) {
                EmptyState(
                    icon = Icons.Filled.Storage,
                    title = "未检测到存储设备",
                    desc = "请插入 U盘/SD 卡或检查存储授权后重试",
                    action = { TextButton(onClick = { vm.refreshVolumes() }) { Text("重新检测") } },
                )
                return@Column
            }

            Row(modifier = Modifier.fillMaxSize()) {
                if (isWide) {
                    // 宽屏（车机/平板）：左侧卷侧栏
                    VolumeSidebar(
                        volumes = state.volumes,
                        currentPath = state.currentVolume?.dir?.absolutePath,
                        onSelect = { vm.openVolume(it) },
                        modifier = Modifier.width(230.dp),
                    )
                }
                Column(modifier = Modifier.fillMaxSize().weight(1f)) {
                    if (!isWide) {
                        // 窄屏：卷切换横向卡片
                        VolumeChipsRow(
                            volumes = state.volumes,
                            currentPath = state.currentVolume?.dir?.absolutePath,
                            onSelect = { vm.openVolume(it) },
                        )
                    }
                    // 顶部操作条：标题 + 排序/视图/新建/刷新
                    FilesHeader(
                        title = state.currentVolume?.name ?: "文件",
                        gridView = state.gridView,
                        selectionCount = state.selection.size,
                        sortPanelShown = showSortPanel,
                        onToggleSortPanel = { showSortPanel = !showSortPanel },
                        onToggleGrid = { vm.toggleGrid() },
                        onNewFolder = { showNewFolder = true },
                        onRefresh = { vm.refresh() },
                    )
                    // 内联排序条（无弹窗）：部分车机 ROM 对 PopupWindow 支持差（菜单不显示/秒关），
                    // 内联组件点击即生效、列表实时重排，任何 ROM 上都可靠
                    if (showSortPanel) {
                        SortPanel(
                            sortMode = state.sortMode,
                            sortAsc = state.sortAsc,
                            showHidden = state.showHidden,
                            onSort = { vm.toggleSort(it) },
                            onToggleHidden = { vm.toggleHidden() },
                            onDismiss = { showSortPanel = false },
                        )
                    }
                    // 分类快捷入口
                    CategoryChipsRow(
                        current = state.category,
                        onSelect = { if (it == null) vm.closeCategory() else vm.showCategory(it) },
                    )
                    // 面包屑（分类浏览时隐藏）
                    if (state.category == null) {
                        BreadcrumbBar(
                            crumbs = state.breadcrumb,
                            onNavigate = { vm.navigateTo(it) },
                        )
                    }

                    when {
                        state.category == FileCategory.APK -> {
                            // 安装包分类数据来自 ApkViewModel（organizeState.apks），
                            // 此前不参与排序/网格——现按当前排序模式排序并支持网格视图
                            val sortedApks = remember(organizeState.apks, state.sortMode, state.sortAsc) {
                                sortApks(organizeState.apks, state.sortMode, state.sortAsc)
                            }
                            if (state.gridView) {
                                ApkCategoryGrid(
                                    apks = sortedApks,
                                    scanning = organizeState.phase == com.jingcun.cleaner.ui.OrganizePhase.SCANNING,
                                    emptyHint = organizeState.message.ifBlank { "未找到 APK 文件" },
                                    selection = state.selection,
                                    apkVm = apkVm,
                                    onTap = { apk ->
                                        if (state.selection.isNotEmpty()) vm.toggleSelect(apk.sourceFile.absolutePath)
                                        else apkVm.installApkFile(apk.sourceFile)
                                    },
                                    onToggleSelect = { vm.toggleSelect(it) },
                                )
                            } else {
                                ApkCategoryList(
                                    apks = sortedApks,
                                    scanning = organizeState.phase == com.jingcun.cleaner.ui.OrganizePhase.SCANNING,
                                    emptyHint = organizeState.message.ifBlank { "未找到 APK 文件" },
                                    selection = state.selection,
                                    apkVm = apkVm,
                                    onTap = { apk ->
                                        if (state.selection.isNotEmpty()) vm.toggleSelect(apk.sourceFile.absolutePath)
                                        else apkVm.installApkFile(apk.sourceFile)
                                    },
                                    onToggleSelect = { vm.toggleSelect(it) },
                                )
                            }
                        }
                        state.category != null -> if (state.gridView) {
                            CategoryGrid(
                                entries = state.categoryItems,
                                loading = state.loading,
                                selection = state.selection,
                                onFileTap = { e ->
                                    if (state.selection.isNotEmpty()) vm.toggleSelect(e.file.absolutePath)
                                    else fileActionTarget = e
                                },
                                onToggleSelect = { vm.toggleSelect(it) },
                            )
                        } else {
                            CategoryList(
                                entries = state.categoryItems,
                                loading = state.loading,
                                selection = state.selection,
                                onFileTap = { e ->
                                    if (state.selection.isNotEmpty()) vm.toggleSelect(e.file.absolutePath)
                                    else fileActionTarget = e
                                },
                                onToggleSelect = { vm.toggleSelect(it) },
                            )
                        }
                        else -> if (state.gridView) {
                            EntryGrid(
                                entries = state.entries,
                                loading = state.loading,
                                selection = state.selection,
                                apkVm = apkVm,
                                onDirTap = { entryTap(it) },
                                onFileTap = { entryTap(it) },
                                onToggleSelect = { vm.toggleSelect(it.file.absolutePath) },
                            )
                        } else {
                            EntryList(
                                entries = state.entries,
                                loading = state.loading,
                                selection = state.selection,
                                apkVm = apkVm,
                                onDirTap = { entryTap(it) },
                                onFileTap = { entryTap(it) },
                                onToggleSelect = { vm.toggleSelect(it.file.absolutePath) },
                            )
                        }
                    }
                }
            }
        }
    }

    // ---- 对话框 ----

    if (showNewFolder && state.currentDir != null) {
        TextPromptDialog(
            title = "新建文件夹",
            initialValue = "",
            placeholder = "文件夹名称",
            onDismiss = { showNewFolder = false },
            onConfirm = { name ->
                showNewFolder = false
                vm.createFolder(state.currentDir!!, name)
            },
        )
    }

    renameTarget?.let { entry ->
        TextPromptDialog(
            title = "重命名",
            initialValue = entry.name,
            placeholder = "新名称",
            onDismiss = { renameTarget = null },
            onConfirm = { name ->
                renameTarget = null
                vm.renameEntry(entry, name)
            },
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("删除所选项目？", fontWeight = FontWeight.Bold) },
            text = {
                Text("将删除 ${state.selection.size} 个项目，删除后无法恢复（回收站功能将在后续版本提供）。")
            },
            confirmButton = {
                Button(onClick = {
                    showDeleteConfirm = false
                    vm.deleteSelected()
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("取消") }
            },
        )
    }

    fileActionTarget?.let { entry ->
        AlertDialog(
            onDismissRequest = { fileActionTarget = null },
            title = {
                Text(
                    entry.name,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            text = {
                Text(
                    if (entry.isDir) "文件夹 · ${formatDate(entry.lastModified)}"
                    else "${formatBytes(entry.size)} · ${formatDate(entry.lastModified)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (entry.name.endsWith(".apk", ignoreCase = true)) {
                        TextButton(onClick = {
                            fileActionTarget = null
                            apkVm.installApkFile(entry.file)
                        }) { Text("安装") }
                    }
                    TextButton(onClick = {
                        fileActionTarget = null
                        renameTarget = entry
                    }) { Text("重命名") }
                    TextButton(onClick = {
                        fileActionTarget = null
                        vm.toggleSelect(entry.file.absolutePath)
                    }) { Text("加入所选") }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    fileActionTarget = null
                    vm.deleteEntrySingle(entry)
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
        )
    }

    dirPickerMode?.let { mode ->
        DirPickerDialog(
            title = "${if (mode == TransferMode.COPY) "复制" else "移动"} ${state.selection.size} 个项目到",
            volumes = state.volumes,
            startDir = state.currentDir ?: state.currentVolume?.dir,
            onDismiss = { dirPickerMode = null },
            onConfirm = { target ->
                dirPickerMode = null
                vm.startTransfer(mode, target)
            },
        )
    }

    conflict?.let { req ->
        AlertDialog(
            onDismissRequest = { vm.dismissConflict() },
            title = { Text("发现 ${req.names.size} 个同名文件", fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        req.names.take(3).joinToString("\n") + if (req.names.size > 3) "\n… 等共 ${req.names.size} 个" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("目标目录：${req.targetDir.absolutePath}", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { vm.resolveConflict(com.jingcun.cleaner.fs.ConflictAction.REPLACE) }) { Text("覆盖") }
                    TextButton(onClick = { vm.resolveConflict(com.jingcun.cleaner.fs.ConflictAction.SKIP) }) { Text("跳过") }
                    Button(onClick = { vm.resolveConflict(com.jingcun.cleaner.fs.ConflictAction.RENAME) }) { Text("保留两者") }
                }
            },
            dismissButton = {
                TextButton(onClick = { vm.dismissConflict() }) { Text("取消") }
            },
        )
    }

    // 授权降级选项（比亚迪等车机诱饵页兜底，与归纳页一致）
    if (showGrantOptions) {
        val options = apkVm.storageGrantOptions()
        AlertDialog(
            onDismissRequest = { showGrantOptions = false },
            title = { Text("换一种方式授权", fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text("刚才的授权页没有生效（部分车机会拦截系统设置页）。试试下面其他方式：")
                    Spacer(Modifier.height(10.dp))
                    options.forEach { option ->
                        TextButton(
                            onClick = {
                                showGrantOptions = false
                                runCatching { permissionLauncher.launch(option.intent) }
                                    .onFailure { runtimePermissionLauncher.launch(apkVm.legacyStoragePermissions()) }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column {
                                Text(option.title, fontWeight = FontWeight.SemiBold)
                                Text(
                                    option.desc,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showGrantOptions = false }) { Text("关闭") } },
        )
    }
}

// ==================== 顶部组件 ====================

@Composable
private fun FilesHeader(
    title: String,
    gridView: Boolean,
    selectionCount: Int,
    sortPanelShown: Boolean,
    onToggleSortPanel: () -> Unit,
    onToggleGrid: () -> Unit,
    onNewFolder: () -> Unit,
    onRefresh: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (selectionCount > 0) {
            Text(
                "已选 $selectionCount",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(8.dp))
        }
        // 排序：点击展开/收起内联排序条（不使用弹窗菜单，车机兼容性最好）
        IconButton52(onClick = onToggleSortPanel) {
            Icon(
                Icons.Filled.Sort,
                contentDescription = if (sortPanelShown) "收起排序" else "排序",
                tint = if (sortPanelShown) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton52(onClick = onToggleGrid) {
            Icon(
                if (gridView) Icons.Filled.ViewList else Icons.Filled.GridView,
                contentDescription = if (gridView) "列表视图" else "网格视图",
            )
        }
        IconButton52(onClick = onNewFolder) {
            Icon(Icons.Filled.CreateNewFolder, contentDescription = "新建文件夹")
        }
        IconButton52(onClick = onRefresh) {
            Icon(Icons.Filled.Refresh, contentDescription = "刷新")
        }
    }
}

/**
 * 内联排序条：名称/时间/大小/类型 + 隐藏文件开关。
 * 点击立即生效（列表实时重排），「完成」或再次点击排序图标收起。
 */
@Composable
private fun SortPanel(
    sortMode: SortMode,
    sortAsc: Boolean,
    showHidden: Boolean,
    onSort: (SortMode) -> Unit,
    onToggleHidden: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SortMode.entries.forEach { mode ->
                    FilterChip(
                        selected = sortMode == mode,
                        onClick = {
                            // 同模式再点一次 = 切换升降序（toggleSort 语义），其他模式直接切换
                            onSort(mode)
                        },
                        label = { Text(mode.title + if (sortMode == mode) (if (sortAsc) " ↑" else " ↓") else "") },
                    )
                }
                FilterChip(
                    selected = showHidden,
                    onClick = onToggleHidden,
                    label = { Text("隐藏文件") },
                )
            }
            TextButton(onClick = onDismiss) { Text("完成") }
        }
    }
}

@Composable
private fun IconButton52(onClick: () -> Unit, content: @Composable () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = Color.Transparent,
        modifier = Modifier.size(52.dp),
    ) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

@Composable
private fun CategoryChipsRow(current: FileCategory?, onSelect: (FileCategory?) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            FilterChip(
                selected = current == null,
                onClick = { onSelect(null) },
                label = { Text("目录") },
            )
        }
        items(categoryOrder) { cat ->
            FilterChip(
                selected = current == cat,
                onClick = { if (current == cat) onSelect(null) else onSelect(cat) },
                label = { Text(cat.title) },
            )
        }
    }
}

@Composable
private fun BreadcrumbBar(crumbs: List<String>, onNavigate: (Int) -> Unit) {
    if (crumbs.isEmpty()) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        crumbs.forEachIndexed { index, crumb ->
            if (index > 0) {
                Text(
                    "›",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
            Text(
                crumb,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (index == crumbs.lastIndex) FontWeight.Bold else FontWeight.Normal,
                color = if (index == crumbs.lastIndex) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .combinedClickable(onClick = { onNavigate(index) })
                    .padding(vertical = 8.dp, horizontal = 2.dp),
            )
        }
    }
}

// ==================== 卷组件 ====================

@Composable
private fun VolumeSidebar(
    volumes: List<VolumeInfo>,
    currentPath: String?,
    onSelect: (VolumeInfo) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(8.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        volumes.forEach { v ->
            VolumeCard(v = v, selected = v.dir.absolutePath == currentPath, onClick = { onSelect(v) })
        }
    }
}

@Composable
private fun VolumeChipsRow(
    volumes: List<VolumeInfo>,
    currentPath: String?,
    onSelect: (VolumeInfo) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(volumes) { v ->
            Surface(
                onClick = { onSelect(v) },
                shape = RoundedCornerShape(14.dp),
                color = if (v.dir.absolutePath == currentPath)
                    MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surface,
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    if (v.dir.absolutePath == currentPath) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outlineVariant,
                ),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        volumeIcon(v),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(v.name, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
            }
        }
    }
}

private fun volumeIcon(v: VolumeInfo): ImageVector = when {
    !v.isRemovable -> Icons.Filled.Smartphone
    v.name.contains("SD", ignoreCase = true) -> Icons.Filled.SdCard
    else -> Icons.Filled.Usb
}

@Composable
private fun VolumeCard(v: VolumeInfo, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    volumeIcon(v),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    v.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (v.readOnly) {
                    Icon(
                        Icons.Filled.Lock,
                        contentDescription = "只读",
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("只读", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (v.totalBytes > 0) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { v.usedFraction.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "已用 ${formatBytes(v.usedBytes)} / ${formatBytes(v.totalBytes)}" +
                        (if (v.fsType.isNotBlank()) " · ${v.fsType.uppercase()}" else ""),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// ==================== 列表/网格 ====================

private fun entryIcon(e: FileEntry): ImageVector = when {
    e.isDir -> Icons.Filled.Folder
    e.name.endsWith(".apk", ignoreCase = true) -> Icons.Filled.Android
    FileClassifier.isArchive(e.file) -> Icons.Filled.FolderZip
    else -> when (FileClassifier.categoryOf(e.file)) {
        FileCategory.IMAGE -> Icons.Filled.Image
        FileCategory.VIDEO -> Icons.Filled.Movie
        FileCategory.AUDIO -> Icons.Filled.MusicNote
        FileCategory.DOC -> Icons.Filled.Description
        else -> Icons.Filled.InsertDriveFile
    }
}

private val entryIconColor: @Composable (FileEntry) -> Color = { e ->
    if (e.isDir) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun EntryList(
    entries: List<FileEntry>,
    loading: Boolean,
    selection: Set<String>,
    apkVm: ApkViewModel,
    onDirTap: (FileEntry) -> Unit,
    onFileTap: (FileEntry) -> Unit,
    onToggleSelect: (FileEntry) -> Unit,
) {
    if (loading && entries.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
        return
    }
    if (entries.isEmpty()) {
        EmptyState(icon = Icons.Filled.Folder, title = "空文件夹", desc = "在此目录下没有文件")
        return
    }
    LazyColumn(contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
        items(entries, key = { it.file.absolutePath }) { e ->
            EntryRow(
                entry = e,
                selected = e.file.absolutePath in selection,
                apkVm = apkVm,
                onClick = { if (e.isDir) onDirTap(e) else onFileTap(e) },
                onLongPress = { onToggleSelect(e) },
            )
        }
    }
}

@Composable
private fun EntryGrid(
    entries: List<FileEntry>,
    loading: Boolean,
    selection: Set<String>,
    apkVm: ApkViewModel,
    onDirTap: (FileEntry) -> Unit,
    onFileTap: (FileEntry) -> Unit,
    onToggleSelect: (FileEntry) -> Unit,
) {
    if (loading && entries.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
        return
    }
    if (entries.isEmpty()) {
        EmptyState(icon = Icons.Filled.Folder, title = "空文件夹", desc = "在此目录下没有文件")
        return
    }
    // Windows「大图标」风格：图标在上、名称在下，列宽自适应（宽屏自动多列，
    // 手机 3-4 列，车机宽屏 6-10 列），替代此前 2 列大卡片
    LazyVerticalGrid(
        columns = GridCells.Adaptive(110.dp),
        contentPadding = PaddingValues(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        gridItems(entries, key = { it.file.absolutePath }) { e ->
            EntryCell(
                entry = e,
                selected = e.file.absolutePath in selection,
                apkVm = apkVm,
                onClick = { if (e.isDir) onDirTap(e) else onFileTap(e) },
                onLongPress = { onToggleSelect(e) },
            )
        }
    }
}

@Composable
private fun EntryRow(
    entry: FileEntry,
    selected: Boolean,
    apkVm: ApkViewModel,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .combinedClickable(onClick = onClick, onLongClick = onLongPress)
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .defaultMinSize(minHeight = 52.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (entry.name.endsWith(".apk", ignoreCase = true)) {
                // .apk 文件显示真实应用图标（解析失败回退系统机器人图标）
                ApkAsyncIcon(
                    path = entry.file.absolutePath,
                    sizeBytes = entry.size,
                    iconSize = 26.dp,
                    cached = apkVm.cachedIconFor(entry.file.absolutePath, entry.size),
                    load = { apkVm.loadIconFor(entry.file.absolutePath, entry.size) },
                )
            } else {
                Icon(entryIcon(entry), contentDescription = null, tint = entryIconColor(entry), modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    entry.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (entry.isDir) formatDate(entry.lastModified)
                    else "${formatBytes(entry.size)} · ${formatDate(entry.lastModified)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            if (selected) {
                Icon(
                    Icons.Filled.CheckCircle,
                    contentDescription = "已选中",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun EntryCell(
    entry: FileEntry,
    selected: Boolean,
    apkVm: ApkViewModel,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongPress),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(46.dp)) {
                if (entry.name.endsWith(".apk", ignoreCase = true)) {
                    ApkAsyncIcon(
                        path = entry.file.absolutePath,
                        sizeBytes = entry.size,
                        iconSize = 42.dp,
                        cached = apkVm.cachedIconFor(entry.file.absolutePath, entry.size),
                        load = { apkVm.loadIconFor(entry.file.absolutePath, entry.size) },
                    )
                } else {
                    Icon(entryIcon(entry), contentDescription = null, tint = entryIconColor(entry), modifier = Modifier.size(40.dp))
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                entry.name,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                if (entry.isDir) "文件夹" else formatBytes(entry.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

/** APK 真实图标（异步解析渐进浮现；未解析完成时回退机器人图标） */
@Composable
private fun ApkAsyncIcon(
    path: String,
    sizeBytes: Long,
    iconSize: Dp,
    cached: ImageBitmap?,
    load: suspend () -> ImageBitmap?,
) {
    val key = "$path:$sizeBytes"
    var icon by remember(key) { mutableStateOf(cached) }
    LaunchedEffect(key) { if (icon == null) icon = load() }
    icon?.let { bmp ->
        Image(
            bitmap = bmp,
            contentDescription = null,
            modifier = Modifier.size(iconSize),
        )
    } ?: Icon(
        Icons.Filled.Android,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(iconSize),
    )
}

// ==================== 分类列表 ====================

/** 安装包列表排序（APK 数据来自 ApkViewModel，与目录条目分开排序；纯文件列表，无目录优先） */
private fun sortApks(
    apks: List<ApkOrganizer.ApkInfo>,
    mode: SortMode,
    asc: Boolean,
): List<ApkOrganizer.ApkInfo> {
    val cmp: Comparator<ApkOrganizer.ApkInfo> = when (mode) {
        SortMode.NAME -> compareBy { it.appName.ifBlank { it.targetName }.lowercase(Locale.ROOT) }
        SortMode.TIME -> compareBy { runCatching { it.sourceFile.lastModified() }.getOrDefault(0L) }
        SortMode.SIZE -> compareBy { it.size }
        SortMode.TYPE -> compareBy { it.sourceFile.extension.lowercase(Locale.ROOT) }
    }
    return if (asc) apks.sortedWith(cmp) else apks.sortedWith(cmp.reversed())
}

@Composable
private fun ApkCategoryList(
    apks: List<ApkOrganizer.ApkInfo>,
    scanning: Boolean,
    emptyHint: String,
    selection: Set<String>,
    apkVm: ApkViewModel,
    onTap: (ApkOrganizer.ApkInfo) -> Unit,
    onToggleSelect: (String) -> Unit,
) {
    when {
        scanning && apks.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                LoadingIndicator()
                Spacer(Modifier.height(12.dp))
                Text("正在扫描所有存储卷中的 APK…", style = MaterialTheme.typography.bodyMedium)
            }
        }
        apks.isEmpty() -> EmptyState(
            icon = Icons.Filled.Android,
            title = "未找到安装包",
            desc = emptyHint,
        )
        else -> LazyColumn(contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            items(apks, key = { it.sourceFile.absolutePath }) { apk ->
                ApkItemRow(
                    apk = apk,
                    selected = apk.sourceFile.absolutePath in selection,
                    apkVm = apkVm,
                    onClick = { onTap(apk) },
                    onLongPress = { onToggleSelect(apk.sourceFile.absolutePath) },
                )
            }
        }
    }
}

@Composable
private fun ApkCategoryGrid(
    apks: List<ApkOrganizer.ApkInfo>,
    scanning: Boolean,
    emptyHint: String,
    selection: Set<String>,
    apkVm: ApkViewModel,
    onTap: (ApkOrganizer.ApkInfo) -> Unit,
    onToggleSelect: (String) -> Unit,
) {
    when {
        scanning && apks.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                LoadingIndicator()
                Spacer(Modifier.height(12.dp))
                Text("正在扫描所有存储卷中的 APK…", style = MaterialTheme.typography.bodyMedium)
            }
        }
        apks.isEmpty() -> EmptyState(
            icon = Icons.Filled.Android,
            title = "未找到安装包",
            desc = emptyHint,
        )
        else -> LazyVerticalGrid(
            columns = GridCells.Adaptive(110.dp),
            contentPadding = PaddingValues(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            gridItems(apks, key = { it.sourceFile.absolutePath }) { apk ->
                ApkItemTile(
                    apk = apk,
                    selected = apk.sourceFile.absolutePath in selection,
                    apkVm = apkVm,
                    onClick = { onTap(apk) },
                    onLongPress = { onToggleSelect(apk.sourceFile.absolutePath) },
                )
            }
        }
    }
}

/** 安装包列表项：真实应用图标（异步渐进浮现）+ 应用名/版本/大小 + 多选支持 */
@Composable
private fun ApkItemRow(
    apk: ApkOrganizer.ApkInfo,
    selected: Boolean,
    apkVm: ApkViewModel,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .combinedClickable(onClick = onClick, onLongClick = onLongPress)
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .defaultMinSize(minHeight = 52.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ApkAsyncIcon(
                path = apk.sourceFile.absolutePath,
                sizeBytes = apk.size,
                iconSize = 30.dp,
                cached = apkVm.cachedIconFor(apk.sourceFile.absolutePath, apk.size),
                load = { apkVm.loadIconFor(apk.sourceFile.absolutePath, apk.size) },
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    apk.appName.ifBlank { apk.targetName },
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "v${apk.versionName} · ${formatBytes(apk.size)} · ${apk.volumeName.ifBlank { apk.sourceFile.parentFile?.name ?: "" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            if (selected) {
                Icon(
                    Icons.Filled.CheckCircle,
                    contentDescription = "已选中",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
            } else {
                Text(
                    "点击安装",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

/** 安装包网格磁贴（Windows 大图标风）：应用图标在上、名称/版本在下 */
@Composable
private fun ApkItemTile(
    apk: ApkOrganizer.ApkInfo,
    selected: Boolean,
    apkVm: ApkViewModel,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongPress),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(48.dp)) {
                ApkAsyncIcon(
                    path = apk.sourceFile.absolutePath,
                    sizeBytes = apk.size,
                    iconSize = 44.dp,
                    cached = apkVm.cachedIconFor(apk.sourceFile.absolutePath, apk.size),
                    load = { apkVm.loadIconFor(apk.sourceFile.absolutePath, apk.size) },
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                apk.appName.ifBlank { apk.targetName },
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "v${apk.versionName} · ${formatBytes(apk.size)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CategoryList(
    entries: List<FileEntry>,
    loading: Boolean,
    selection: Set<String>,
    onFileTap: (FileEntry) -> Unit,
    onToggleSelect: (String) -> Unit,
) {
    if (loading && entries.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
        return
    }
    if (entries.isEmpty()) {
        EmptyState(icon = Icons.Filled.InsertDriveFile, title = "暂无文件", desc = "此分类下没有文件")
        return
    }
    LazyColumn(contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
        items(entries, key = { it.file.absolutePath + it.lastModified }) { e ->
            CategoryItemRow(
                entry = e,
                selected = e.file.absolutePath in selection,
                onClick = { onFileTap(e) },
                onLongPress = { onToggleSelect(e.file.absolutePath) },
            )
        }
    }
}

@Composable
private fun CategoryGrid(
    entries: List<FileEntry>,
    loading: Boolean,
    selection: Set<String>,
    onFileTap: (FileEntry) -> Unit,
    onToggleSelect: (String) -> Unit,
) {
    if (loading && entries.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
        return
    }
    if (entries.isEmpty()) {
        EmptyState(icon = Icons.Filled.InsertDriveFile, title = "暂无文件", desc = "此分类下没有文件")
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(110.dp),
        contentPadding = PaddingValues(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        gridItems(entries, key = { it.file.absolutePath + it.lastModified }) { e ->
            CategoryItemTile(
                entry = e,
                selected = e.file.absolutePath in selection,
                onClick = { onFileTap(e) },
                onLongPress = { onToggleSelect(e.file.absolutePath) },
            )
        }
    }
}

/** 分类条目（图片/视频/音频/文档/下载）：长按多选 + 选中高亮 */
@Composable
private fun CategoryItemRow(
    entry: FileEntry,
    selected: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .combinedClickable(onClick = onClick, onLongClick = onLongPress)
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .defaultMinSize(minHeight = 52.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(entryIcon(entry), contentDescription = null, tint = entryIconColor(entry), modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(entry.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${formatBytes(entry.size)} · ${entry.file.parent ?: ""}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (selected) {
                Icon(
                    Icons.Filled.CheckCircle,
                    contentDescription = "已选中",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

/** 分类条目网格磁贴（Windows 大图标风） */
@Composable
private fun CategoryItemTile(
    entry: FileEntry,
    selected: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongPress),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(46.dp)) {
                Icon(entryIcon(entry), contentDescription = null, tint = entryIconColor(entry), modifier = Modifier.size(40.dp))
            }
            Spacer(Modifier.height(6.dp))
            Text(
                entry.name,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                formatBytes(entry.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

// ==================== 状态与横幅 ====================

@Composable
private fun OpBanner(state: OpState, onCancel: () -> Unit) {
    androidx.compose.animation.AnimatedVisibility(visible = state.running) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        state.title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (state.totalFiles > 0) {
                        Text(
                            "${state.doneFiles}/${state.totalFiles}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = onCancel) { Text("取消") }
                }
                Text(
                    state.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { state.fraction.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(3.dp)),
                )
            }
        }
    }
}

@Composable
private fun SelectionBottomBar(
    count: Int,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onRename: () -> Unit,
    onSelectAll: () -> Unit,
    onClear: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "已选 $count 项",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onSelectAll) { Text("全选") }
                TextButton(onClick = onClear) {
                    Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("取消")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = onCopy, modifier = Modifier.weight(1f).height(52.dp)) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("复制")
                }
                Button(onClick = onMove, modifier = Modifier.weight(1f).height(52.dp)) {
                    Icon(Icons.Filled.DriveFileMove, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("移动")
                }
                OutlinedButton(onClick = onDelete, modifier = Modifier.weight(1f).height(52.dp)) {
                    Icon(Icons.Filled.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("删除")
                }
                OutlinedButton(onClick = onRename, modifier = Modifier.weight(1f).height(52.dp)) {
                    Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("重命名")
                }
            }
        }
    }
}

@Composable
private fun StoragePermissionGate(onRequest: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Filled.Storage,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(56.dp),
            )
            Spacer(Modifier.height(16.dp))
            Text("需要「所有文件访问」权限", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                "文件管理器需要访问本机存储、U盘和 SD 卡。\n车机若无授权页面，稍后会提供其他授权方式。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            Button(onClick = onRequest, modifier = Modifier.height(52.dp)) {
                Text("去授权", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun EmptyState(
    icon: ImageVector,
    title: String,
    desc: String,
    action: (@Composable () -> Unit)? = null,
) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(52.dp))
            Spacer(Modifier.height(12.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                desc,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            action?.invoke()
        }
    }
}

// ==================== 对话框 ====================

@Composable
private fun TextPromptDialog(
    title: String,
    initialValue: String,
    placeholder: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                placeholder = { Text(placeholder) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(value) },
                enabled = value.isNotBlank(),
            ) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 目标目录选择对话框：卷切换 + 目录树导航，确认当前目录 */
@Composable
private fun DirPickerDialog(
    title: String,
    volumes: List<VolumeInfo>,
    startDir: File?,
    onDismiss: () -> Unit,
    onConfirm: (File) -> Unit,
) {
    var current by remember { mutableStateOf(startDir ?: volumes.firstOrNull()?.dir ?: File("/")) }
    val dirs by produceState(emptyList<File>(), current) {
        value = VfsOps.listChildren(current, showHidden = false).filter { it.isDirectory }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                // 卷切换
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(volumes) { v ->
                        FilterChip(
                            selected = current.absolutePath.startsWith(v.dir.absolutePath),
                            onClick = { current = v.dir },
                            label = { Text(v.name) },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    current.absolutePath,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
                Column(modifier = Modifier.height(240.dp).verticalScroll(rememberScrollState())) {
                    current.parentFile?.let { parent ->
                        TextButton(
                            onClick = { current = parent },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("← 上一级（${parent.name.ifBlank { "根目录" }}）") }
                    }
                    if (dirs.isEmpty()) {
                        Text(
                            "此目录下没有子文件夹",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                    dirs.forEach { d ->
                        TextButton(
                            onClick = { current = d },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(current) }) { Text("选择此目录") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
