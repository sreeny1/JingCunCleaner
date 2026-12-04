package com.jingcun.cleaner.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.adaptive.navigationsuite.ExperimentalMaterial3AdaptiveNavigationSuiteApi
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.jingcun.cleaner.util.formatBytes

/** 顶部级目的地：文件（新首页）/ APK（归纳+APK库）/ 提取 / 设置 */
sealed class TopDest(val route: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    data object Files : TopDest("files", "文件", Icons.Filled.Folder)
    data object Apk : TopDest("apk", "APK", Icons.Filled.Apps)
    data object Extract : TopDest("extract", "提取", Icons.Filled.Smartphone)
    data object Settings : TopDest("settings", "设置", Icons.Filled.Settings)
}

private val topDestinations = listOf(TopDest.Files, TopDest.Apk, TopDest.Extract, TopDest.Settings)

/** 是否宽屏（平板/车机）→ 侧边 Rail 导航；窄屏用底部 Bar */
fun WindowSizeClass.isWide(): Boolean = widthSizeClass != WindowWidthSizeClass.Compact

@OptIn(
    ExperimentalMaterial3AdaptiveNavigationSuiteApi::class,
    ExperimentalMaterial3ExpressiveApi::class,
)
@Composable
fun AppRoot(windowSizeClass: WindowSizeClass) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val vm: ApkViewModel = viewModel()
    val updateState by vm.updateState.collectAsState()
    val settings by vm.settings.collectAsState()
    // 首页设置：文件（v4.0 默认）或 APK 工具（v3.x 行为）
    val startRoute = if (settings.homePage == com.jingcun.cleaner.data.HomePage.FILES) {
        TopDest.Files.route
    } else {
        TopDest.Apk.route
    }
    val currentRoute = backStackEntry?.destination?.route ?: startRoute

    NavigationSuiteScaffold(
        navigationSuiteItems = {
            topDestinations.forEach { dest ->
                val selected = currentRoute == dest.route
                item(
                    selected = selected,
                    onClick = {
                        if (!selected) {
                            navController.navigate(dest.route) {
                                popUpTo(startRoute) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    },
                    icon = { Icon(dest.icon, contentDescription = dest.label) },
                    label = { Text(dest.label) },
                )
            }
        },
        // 宽屏（车机/平板）使用侧边 Rail，窄屏自动 BottomBar
        layoutType = if (windowSizeClass.isWide()) NavigationSuiteType.NavigationRail
                     else NavigationSuiteType.NavigationBar,
    ) {
        // key(startRoute)：首页设置变更时重建 NavHost，使新首页立即生效
        androidx.compose.runtime.key(startRoute) {
            NavHost(
                navController = navController,
                startDestination = startRoute,
                modifier = Modifier.fillMaxSize(),
                // M3 Expressive 风格页面转场：弹性滑动 + 淡入
                enterTransition = {
                    slideInHorizontally(
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        initialOffsetX = { it / 8 },
                    ) + fadeIn(spring(stiffness = Spring.StiffnessMedium))
                },
                exitTransition = { fadeOut(spring(stiffness = Spring.StiffnessMedium)) },
            ) {
                composable(TopDest.Files.route) { com.jingcun.cleaner.ui.files.FilesScreen(isWide = windowSizeClass.isWide()) }
                composable(TopDest.Apk.route) { ApkScreen() }
                composable(TopDest.Extract.route) { ExtractScreen() }
                composable(TopDest.Settings.route) { SettingsScreen() }
            }
        }
    }

    // 全局 OTA 更新弹窗：仅在有新版本/下载中/已下载时弹出
    UpdateDialog(vm = vm, state = updateState)
}

/**
 * APK 工具页：归纳 + APK库 两个子页合一（v4.0 导航由四页承载，零回归保留原功能）。
 * 子页选择记忆在 rememberSaveable，进程内切换标签不丢失。
 */
@Composable
private fun ApkScreen() {
    var subPage by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf("organize") }
    androidx.compose.foundation.layout.Column(modifier = Modifier.fillMaxSize()) {
        androidx.compose.foundation.layout.Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
        ) {
            androidx.compose.material3.FilterChip(
                selected = subPage == "organize",
                onClick = { subPage = "organize" },
                label = { Text("归纳") },
            )
            androidx.compose.material3.FilterChip(
                selected = subPage == "library",
                onClick = { subPage = "library" },
                label = { Text("APK库") },
            )
        }
        androidx.compose.foundation.layout.Box(modifier = Modifier.fillMaxSize()) {
            if (subPage == "library") LibraryScreen() else OrganizeScreen()
        }
    }
}

/**
 * OTA 更新全局弹窗。
 * - AVAILABLE：展示版本号+更新日志，提供「立即下载」/「稍后」
 * - DOWNLOADING：展示进度条，提供「取消」
 * - DOWNLOADED：提示下载完成，提供「立即安装」/「稍后」
 */
@Composable
private fun UpdateDialog(vm: ApkViewModel, state: ApkViewModel.UpdateUiState) {
    val show = !state.dialogDismissed && state.phase in listOf(
        ApkViewModel.UpdatePhase.AVAILABLE,
        ApkViewModel.UpdatePhase.DOWNLOADING,
        ApkViewModel.UpdatePhase.DOWNLOADED,
    )
    if (!show) return

    when (state.phase) {
        ApkViewModel.UpdatePhase.AVAILABLE -> {
            val info = state.info
            AlertDialog(
                onDismissRequest = { vm.dismissUpdate() },
                title = {
                    Text("发现新版本 v${info?.versionName ?: ""}", fontWeight = FontWeight.Bold)
                },
                text = {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        info?.fileSize?.let {
                            Text("安装包大小：${formatBytes(it)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(8.dp))
                        }
                        Text("更新日志：", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            info?.releaseNotes ?: "暂无更新说明",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                },
                confirmButton = {
                    Button(onClick = { vm.downloadUpdate() }) {
                        Text("立即下载")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { vm.dismissUpdate() }) { Text("稍后") }
                },
            )
        }

        ApkViewModel.UpdatePhase.DOWNLOADING -> {
            val animPercent by animateFloatAsState(
                targetValue = state.percent,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "ota-dl",
            )
            AlertDialog(
                onDismissRequest = { vm.dismissUpdate() },
                title = { Text("正在下载新版本", fontWeight = FontWeight.Bold) },
                text = {
                    Column {
                        // M3 Expressive 波浪进度条
                        LinearWavyProgressIndicator(
                            progress = { animPercent.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "${(animPercent * 100).toInt()}%  ·  ${formatBytes(state.downloadedBytes)} / ${formatBytes(state.totalBytes)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { vm.dismissUpdate() }) { Text("取消") }
                },
            )
        }

        ApkViewModel.UpdatePhase.DOWNLOADED -> {
            AlertDialog(
                onDismissRequest = { vm.dismissUpdate() },
                title = { Text("下载完成", fontWeight = FontWeight.Bold) },
                text = {
                    Text("新版本已下载完成，是否立即安装？\n\n安装时系统会弹出安装确认页，请允许「安装未知应用」权限。")
                },
                confirmButton = {
                    Button(onClick = { vm.installUpdate() }) { Text("立即安装") }
                },
                dismissButton = {
                    TextButton(onClick = { vm.dismissUpdate() }) { Text("稍后") }
                },
            )
        }

        else -> {}
    }
}
