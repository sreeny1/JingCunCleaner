# 净存文件（原 APK归纳）

> 面向 Android 车机、平板、手机的文件管理器：本地存储 + U盘/SD 卡即插即用 + 全网最强的 APK 工具链。v4.0 起按[文件管理器规划](docs/FILE_MANAGER_PLAN.md)分期演进，APK 归纳/提取能力全部保留。

- 当前版本：**v4.0.0**（versionCode=24，R8 瘦身版 APK ≤ 4MB）
- 最低系统：Android 12（API 31）
- 目标系统：Android 16（API 36）
- 界面框架：Jetpack Compose + Material 3（蓝白科技风主题）
- OTA 源：GitHub Releases（本仓库）

## 核心功能

| 模块 | 说明 |
| --- | --- |
| 文件管理（v4.0） | 本机/U盘/SD 卡浏览：面包屑、列表/网格、排序、显示隐藏文件；多选批量复制/移动/删除/重命名/新建文件夹；冲突三选（覆盖/跳过/保留两者）；进度可取消 |
| 卷识别 | U盘/SD 卡自动列出 + 热插拔实时刷新；容量条 + 文件系统类型；只读卷探针与徽标；FAT32 ≥4GB 提前准确报错 |
| 分类入口 | 安装包/图片/视频/音频/文档/下载；APK 分类点击即安装（含 U盘 APK，走全卷扫描） |
| APK 归纳 | 扫描内置存储与 U 盘/SD 卡中所有 `.apk`，统一移动到 `/APK归纳/`，按「应用名+版本号」重命名（如 `微信8.12.1.apk`） |
| 应用提取 | 列出所有已安装应用（含系统应用），提取 APK 到 `/APK归纳/提取/`；支持搜索、筛选、单个/批量提取 |
| 提取权限链 | 直接读取 → Shizuku（ADB 权限）→ Root 三级降级；均无权限时明确提示，列表始终可见 |
| OTA 更新 | 启动自动检查 + 设置页手动检查，GitHub Releases 下载并引导式安装 |
| 外观主题 | 日间 / 夜间 / 跟随系统，蓝白科技风配色 |
| 车机适配 | 横屏侧边导航 + 卷侧栏，52dp+ 触控目标，授权页精简的车机自动降级存储权限；比亚迪 DiLink 授权选项链降级与版本识别 |
| 屏幕方向 | 自动 / 强制横屏 / 强制竖屏，适合无重力感应的车机 |
| 启动首页 | 文件管理器（默认）或 APK 工具优先，设置页可切换 |

## 下载安装

### 方式 1：从 GitHub Release 安装（推荐）

访问 [Releases 页面](https://github.com/sreeny1/JingCunCleaner/releases/latest)，下载最新版 APK 后手动安装。

### 方式 1b：国内/车机网络镜像直链（GitHub 直连慢或失败时）

把最新版资产地址加镜像前缀即可（链接始终指向最新版，不会过期）：

```
https://ghfast.top/https://github.com/sreeny1/JingCunCleaner/releases/latest/download/app-release.apk
https://gh-proxy.com/https://github.com/sreeny1/JingCunCleaner/releases/latest/download/app-release.apk
```

> **重要**：应用版本低于 **v3.5.4** 时，应用内 OTA 因旧镜像池失效无法使用
> （修复版本无法通过坏掉的下载器自举到达，属结构性限制）——请用上面任一
> 链接**手动下载安装一次**，之后应用内 OTA 即恢复正常。安装前可用 sha256
> 校验下载文件（与 GitHub API 资产 digest 比对）。

### 方式 2：从源码构建

```bash
git clone https://github.com/sreeny1/JingCunCleaner.git
cd JingCunCleaner
gradle assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

> 构建需要本地 `local.properties` 配置 `sdk.dir`，且需要 JDK 17。

## 权限说明

| 权限 | 用途 | 必需 |
| --- | --- | --- |
| `MANAGE_EXTERNAL_STORAGE` | 文件管理器与 APK 归纳：遍历本机存储与 U盘/SD 卡（官方授予外接卷根目录访问） | 是（标准模式） |
| `READ/WRITE_EXTERNAL_STORAGE` | Android 12 及以下 / 精简车机兼容 | 否（降级模式） |
| `QUERY_ALL_PACKAGES` | 读取已安装应用列表（提取功能） | 是 |
| `INTERNET` / `ACCESS_NETWORK_STATE` | OTA 检查更新与下载 APK | 是 |
| `REQUEST_INSTALL_PACKAGES` | OTA 下载后调起系统安装器 | 是 |
| `moe.shizuku.manager.permission.API_V23` | Shizuku（ADB 权限）提取通道 | 否（可选） |

> **提取权限说明**：系统应用 APK 位于 `/system` 等全局可读分区，可直接提取；用户应用 APK（`/data/app`）受 Android 11+ 系统限制，普通应用无法直接读取。提取时按「直接读取 → Shizuku → Root」顺序降级尝试；若设备未开启 ADB 权限（Shizuku）也无 Root，会提示暂时无法提取，应用列表仍可正常查看，且逐项标注「需ADB」徽标并提供「可提取」筛选，批量提取前有确认框。

> **比亚迪 DiLink 适配说明**：比亚迪车机的自定义设置页会以"诱饵 Activity"响应标准系统设置跳转（显示「不支持此操作」），本应用授权失败后会提供「授权选项链」逐项降级（标准授权页 → 应用详情页等），直至用户完成授权。

## 项目结构

```
JingCunCleaner/
├── app/
│   ├── build.gradle.kts                 # 应用模块配置（versionCode/versionName）
│   └── src/main/
│       ├── AndroidManifest.xml          # 权限 + FileProvider + Shizuku Provider
│       ├── java/com/jingcun/cleaner/
│       │   ├── JingCunApp.kt            # Application 入口
│       │   ├── MainActivity.kt          # Activity + 高刷/方向适配
│       │   ├── fs/                      # v4.0 文件系统层
│       │   │   ├── VolumeManager.kt     # 卷枚举/热插拔/可写探针/FAT32 识别
│       │   │   ├── VfsOps.kt            # 五原语 + 冲突策略 + 进度（复用 FileOps 回退链）
│       │   │   └── FileClassifier.kt    # 扩展名分类/MIME
│       │   ├── apk/
│       │   │   ├── ApkOrganizer.kt      # APK 归纳引擎（多存储卷扫描 + 重命名）
│       │   │   ├── AppExtractor.kt      # 应用提取引擎（直接读/Shizuku/root 降级链）
│       │   │   └── FileOps.kt           # 删除/移动多策略回退链（File→NIO→Shizuku）
│       │   ├── data/                    # DataStore 设置持久化（含启动首页）
│       │   ├── ui/
│       │   │   ├── AppRoot.kt           # 四页导航骨架（文件/APK/提取/设置）+ OTA 弹窗
│       │   │   ├── files/               # v4.0 文件页（FilesScreen/FileViewModel/对话框）
│       │   │   ├── OrganizeScreen.kt    # APK 归纳页（APK 工具子页）
│       │   │   ├── LibraryScreen.kt     # APK 库页（APK 工具子页）
│       │   │   ├── ExtractScreen.kt     # 应用提取页
│       │   │   ├── SettingsScreen.kt    # 设置 + 检查更新 + 关于
│       │   │   ├── ApkViewModel.kt      # 全局 ViewModel（含 OTA 状态机）
│       │   │   └── theme/               # 蓝白科技风配色
│       │   ├── update/                  # OTA 更新模块
│       │   │   ├── UpdateChecker.kt     # GitHub Releases API 检查
│       │   │   └── UpdateInstaller.kt   # 下载 + FileProvider 安装
│       │   └── util/                    # 权限适配、格式化、图标转换工具
│       └── res/
├── gradle/libs.versions.toml            # 依赖版本目录（含 Shizuku）
├── docs/                                # 架构 / OTA / 发版文档
├── keystore/release.jks                 # 签名密钥
└── settings.gradle.kts
```

## Shizuku 提取通道（可选）

用户应用提取支持 [Shizuku](https://github.com/RikkaApps/Shizuku)（开源 MIT）：

1. 在设备上安装 [Shizuku](https://github.com/RikkaApps/Shizuku/releases) 并按其文档激活：
   - 支持无线调试的设备：设备上直接配对激活
   - 车机/老设备：通过 PC `adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh` 激活
2. 保持 Shizuku 运行，回到本应用「提取」页，点击状态卡上的「授权」
3. 授权后即可提取全部用户应用

未激活 Shizuku 时：系统应用可正常提取，用户应用会提示暂时无法提取。

## 文档

- [更新日志](./CHANGELOG.md)
- [架构与开发文档](./docs/ARCHITECTURE.md)
- [OTA 在线更新集成指南](./docs/OTA_INTEGRATION.md)
- [高刷适配说明](./docs/HIGH_REFRESH_RATE.md)
- [发版流程](./docs/RELEASE_PROCESS.md)

## 技术参考

本项目在实现过程中借鉴了以下开源项目的设计思路：

- [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku) — ADB 权限提取通道（MIT）
- [pass-with-high-score/universal-installer](https://github.com/pass-with-high-score/universal-installer) — APK 元信息解析（loadLabel 前设置 sourceDir）
- v4.0 文件管理器部分**仅参考架构与交互设计，不复制代码**（均为 GPL-3.0 项目）：
  [zhanghai/MaterialFiles](https://github.com/zhanghai/MaterialFiles)（卷侧栏/面包屑）、
  [TeamAmaze/AmazeFileManager](https://github.com/TeamAmaze/AmazeFileManager)（跨卷复制流程思路）
- Android 官方 [PackageInstaller](https://developer.android.com/reference/android/content/pm/PackageInstaller)、
  [StorageManager](https://developer.android.com/reference/android/os/storage/StorageManager) 与 [Display.Mode](https://developer.android.com/reference/android/view/Display.Mode) 文档

## License

自用工具，暂未开源授权。如需使用源码请保留原作者署名。
