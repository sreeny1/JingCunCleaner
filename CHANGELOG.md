# 更新日志

本项目版本号遵循 `主版本.次版本`（如 `3.2`），versionCode 单调递增。
每次发布在 GitHub Releases 创建对应 tag（如 `v3.2`）并上传 APK。

## [v4.1.0] - 2026-12-05

### 修复与增强（车机实测反馈 5 项）

- **安装包显示真实应用图标**：文件页「安装包」分类、目录浏览中的 .apk 文件、
  分类网格磁贴均显示解析出的真实应用图标（异步加载+内存缓存，解析失败回退
  机器人图标）；文件操作对话框为 .apk 增加「安装」入口
- **修复排序无效果**：排序菜单由弹窗改为内联排序条（名称/时间/大小/类型 +
  升降序 + 隐藏文件），点击立即生效并实时重排——部分车机 ROM 对弹窗菜单支持差
  导致此前菜单无法操作；「安装包」分类此前完全不参与排序，现已接入统一排序
- **网格视图全面重做（Windows 大图标风）**：由固定 2 列大卡片改为列宽自适应
  紧凑磁贴（图标在上、名称在下，手机 3-4 列、车机宽屏 6-10 列）；「平铺」开关
  此前对安装包/图片/视频等分类无效，现全部分类与目录浏览均支持列表/网格切换
- **清理旧版本前显示完整待删清单**：确认框按应用分组列出全部将删除的旧版本
  文件（文件名+大小+保留版本），可滚动核对后再删除
- **长按多选全覆盖**：图片/视频/音频/文档/下载分类与安装包分类均支持长按进入
  多选（此前仅目录浏览支持），多选模式下点按=切换选中，底部操作栏支持
  复制/移动/删除/重命名/全选；安装包分类全选现按显式路径正确生效

## [v4.0.1] - 2026-12-04

### 修复（全量功能复查）

全源码逐文件复查（27 个 kt 文件，约 7900 行）发现的 6 处真实问题：

- **修复分类视图下「全选」错位（数据安全）**：文件页在图片/视频等分类里
  「加入所选」后点「全选」，此前实际选中的是上一次浏览目录的内容——随后
  删除会删错文件。现在全选作用于当前可见列表（分类=分类条目，目录=目录条目）
- **修复分类视图下批量删除/复制/移动静默失效**：批量操作此前从目录条目里
  反查选中项，分类视图下查不到直接静默返回；现在直接按选中路径执行，
  文件已不存在的自动剔除并提示
- **修复分类视图下「重命名」无响应**：单选重命名在分类视图下找不到条目，
  现按路径兜底构造
- **修复 OTA 下载取消后「发现新版本」信息丢失**：下载中点「取消」后，被取消
  任务把状态整体重置为空闲，更新信息消失需重新检查；现在仅在下载中时重置，
  用户取消后保留「发现新版本」供稍后下载
- **修复热插拔「一拔一插」同时发生时移除漏检**：卷数量相等时移除检测被跳过，
  失效卷残留为当前卷；改用路径集合差集判断增/删
- **修复热插拔回调注册失败后永不重试**：首次注册抛异常时监听将永久失效；
  现注册成功才置位，失败可重试

## [v4.0.0] - 2026-12-04

### 升级：APK 管理工具 → 车机文件管理器（P0 MVP）

按 [FILE_MANAGER_PLAN](docs/FILE_MANAGER_PLAN.md) 完成第一期改造：应用从「APK 管理工具」
升级为「车机优先的文件管理器」，APK 工具链全部保留并降级为内置王牌模块。

### 新增（文件管理器）

- **文件页成为启动首页**：四页导航（文件 / APK / 提取 / 设置）；APK 页内置
  「归纳 + APK库」切换，原有功能零回归；设置页新增「启动首页」开关，可切回
  APK 工具优先（v3.x 行为）
- **存储卷识别（U盘 / SD 卡即插即用）**：
  - `StorageManager.getStorageVolumes()` 枚举全部卷（minSdk 31 直接拿挂载点），
    主存储固定「本机存储」，外接卷用系统描述名（USB 存储设备 / SD 卡）
  - `registerStorageVolumeCallback` 热插拔回调：插拔后自动重枚举刷新，
    当前卷被拔出自动回落本机存储并提示
  - 卷卡片显示容量条（已用/剩余）+ 文件系统类型；**只读卷自动挂「只读」徽标**
    （可写探针：写 .probe 临时文件验证——很多车机 NTFS 卷显示可写但实际只读）
- **文件浏览**：面包屑导航、列表 / 双列网格切换、排序（名称/时间/大小/类型 + 升降序）、
  显示隐藏文件开关、目录进出流畅
- **多选批量操作**：长按进入多选 → 复制 / 移动（跨卷 = 复制 + 删除源）/ 删除 / 重命名 /
  新建文件夹；顶部操作横幅展示进度（100ms 节流防低端 SoC 重组风暴）+ 随时取消；
  **冲突弹窗三选**（覆盖 / 跳过 / 保留两者 xxx(1)），取消传输自动清理半成品文件
- **FAT32 边界保护**：复制 ≥4GB 文件到 FAT32 卷（vfat/fuseblk，/proc/mounts 识别）
  提前给出「该 U盘为 FAT32 格式，单文件最大 4GB」的准确报错，不发起注定失败的复制
- **分类快捷入口**：安装包 / 图片 / 视频 / 音频 / 文档 / 下载。
  APK 分类复用 APK 模块全卷扫描（MediaStore 不索引 U盘），**点击即调起安装**
  ——U盘里的 APK 一键进安装；其余分类走 MediaStore 聚合（按时间倒序最多 500 条）
- **目标目录选择对话框**：复制/移动时卷切换 + 目录树导航 + 上一级，纯自研零依赖
- **权限复用现有降级链**：全盘授权 → 多入口授权选项（比亚迪诱饵页兜底）→
  运行时权限；删除/移动沿用 FileOps 三级回退链（File → NIO → Shizuku），
  卓易通等鸿蒙兼容环境「复制成功但源删除受限」时如实提示且不回滚副本

### 变更

- 应用名更新：「APK归纳」→「净存文件」（应用包名 applicationId 不变，升级安装无感）
- 设置页「关于」卡片品牌同步更新
- versionCode=24，versionName=4.0.0

### 说明

- P0 验收项：U盘即插即用、插拔 3 秒内列表刷新、1GB 复制进度可见可取消、
  APK 模块功能零回归（归纳/提取/APK库入口全部保留）
- v4.1 计划：搜索、文本/图片查看器、ZIP、存储分析、回收站（见规划文档 P1）

## [v3.5.6] - 2026-11-30

### 新增（归纳目录「清理旧版本」）

- **同应用多版本一键去重**：归纳目录长期使用后同一应用会积累多个版本
  （如 微信8.0.apk、微信8.1.apk、微信8.12.1.apk）。现在归纳页提供
  「清理旧版本」入口：按包名分组（避免同名不同包误合并），每组仅保留
  versionCode 最高的一个，一键清理其余旧版本与同版本冗余副本（(1)(2) 副本）
- **宁可不删，不可误删**（参考开源 APK 管理器的按包名+versionCode 分组思路）：
  1. 仅参与「归纳目录内、元信息可解析、包名非空」的文件——XAPK 容器、
     损坏包一律不参与、不删除
  2. 删除前逐个复验：文件仍可解析、包名与分组一致、versionCode 不高于
     保留版本，三者任一不满足即拒绝删除（防扫描后文件被移动/替换误删）
  3. 删除走 v3.5.5 的 FileOps 多策略回退链（File → NIO → Shizuku 兜底），
     卓易通等兼容环境可正常使用；失败项如实提示并附手动删除路径
- 分组为纯内存派生数据，随扫描结果自动更新，无额外扫描开销；
  与「清理重复文件」互斥执行，防并发操作互相取消

### 其他
- versionCode=23，versionName=3.5.6

## [v3.5.5] - 2026-11-19

### 修复（卓易通/出境易等鸿蒙兼容环境：APK 移动与删除全部失败）
- **实测确诊**：卓易通把 Android 兼容层全部文件映射在鸿蒙文件管理器的
  「我的手机 / 兼容应用数据」目录下（「APK归纳」文件夹也在其中），由代理
  文件系统承载——写入/复制放行（COPY 归纳 34 项全部成功），但应用进程的
  `File.delete()` 与 `File.renameTo()` 一律**静默失败**（返回 false、不抛
  异常），导致：
  - MOVE 归纳「复制成功 → 删除源失败 → 回滚目标」误报「归纳失败（权限
    不足或目标目录不可写）」，文案误导，且回滚本身同样失败可能残留副本
  - APK库删除、重复文件清理是裸 `File.delete()`，在该环境永远失败
- 修复：新增 [FileOps](app/src/main/java/com/jingcun/cleaner/apk/FileOps.kt)
  多策略回退链（参考开源文件管理器对受限存储的通用处理），三处全部接入：
  1. **删除回退链**：`File.delete` → `java.nio.file.Files.delete` →
     Shizuku（shell 身份）删除；全链失败时提示携带实际原因
  2. **移动回退链**：`renameTo` → `Files.move` → 复制+删除源；复制成功
     但源删除失败时**不再回滚目标**——副本真实有效（「同名同大小」判重
     会拦住重复归纳，不会堆积副本），如实提示「已复制到归纳目录，原文件
     删除被系统限制，可手动删除」
  3. **Shizuku 兜底删除**：IExtractService 新增 `deleteFile`（事务码 3，
     用户服务版本升到 2 以促使 Shizuku 重启旧服务进程），已激活 ADB
     权限的用户自动获得更高权限的删除通道（shell uid 2000）
  4. 失败文案不再误报「权限不足或目标目录不可写」，改为携带实际异常信息
     并附卓易通环境手动删除指引（文件管理器 → 我的手机 → 兼容应用数据）
- 说明：未激活 Shizuku 时，卓易通环境下「移动」会退化为「复制+提示」，
  删除仍可能受系统限制——应用如实报告并给出手动处理路径，不再静默失败

### 其他
- versionCode=22，versionName=3.5.5

## [v3.5.4] - 2026-11-19

### 修复（OTA 更新反复「sha256 不匹配」的真正根因）
- **实测确诊**：镜像池里的 ghproxy.link / gh-proxy.net 已静默失效——返回的是
  **自带 Content-Length 的 HTML 错误页**（1739B / 195B），长度完整性检查拦不住，
  sha256 校验必败；且 HttpURLConnection 不跟随跨主机 302，直连 GitHub 通道
  自 v3.1 起从未真正生效——四条下载路全堵死
- 修复：
  1. **镜像池更换为实测可用源**（ghfast.top、gh-proxy.com 等，均经 curl 实测
     sha256 与官方资产一致）；坏镜像移出
  2. **ZIP 魔数快检**：APK 是 ZIP，下载后先验文件头（PK\x03\x04）再验 sha256，
     HTML 错误页在校验前被拦截并自动换源，报错不再误导排查方向
  3. **直连通道修复**：手动逐跳跟随跨主机重定向（最多 5 跳），直连 GitHub
     首次真正可用
  4. **失败诊断**：全部源失败时汇总各源失败原因展示；sha256 失败携带实际
     哈希前缀；非安装包内容报错携带字节数与文件头 hex
- 新增 [docs/OTA_DOWNLOAD_RELIABILITY.md](docs/OTA_DOWNLOAD_RELIABILITY.md)
  **永久强制规范**：镜像必须实测入库、下载必须魔数校验、失败必须带诊断证据，
  杜绝同类事故再次发生

### 其他
- versionCode=21，versionName=3.5.4

## [v3.5.3] - 2026-11-19

### 修复（卓易通等 ROM 调不起系统安装器）
- **APK库点击「安装」提示「无法调起系统安装器」**：
  - 根因：FileProvider 路径配置只覆盖应用缓存目录（OTA 下载路径），APK库
    扫描到的 APK 位于本机存储（如「APK归纳」目录）/U盘/SD卡，
    `getUriForFile` 抛出路径异常且被静默吞掉，误报为「无安装器」
  - 修复：`file_provider_paths.xml` 补充 `external-path`（本机存储全目录）与
    `root-path`（U盘/SD卡等任意挂载路径兜底）
  - 加固：去掉受 ROM 实现差异影响的 `resolveActivity` 预判，改为直接调起、
    捕获 `ActivityNotFoundException` 才判「无安装器」；异常不再静默吞掉

### 其他
- versionCode=20，versionName=3.5.3

## [v3.5.2] - 2026-11-19

### 优化（OTA 下载可靠性 · 针对老版本更新失败）
- **APK 体积从 49MB 瘦身至约 20MB**：release 构建开启 R8 代码收缩与资源收缩
  （`minifyEnabled` + `shrinkResources`）。此前从 v2.2 起一直未开启收缩，
  48MB 几乎全是未裁剪的 dex（大头为 material-icons-extended 数千个未用图标类）
- 本项目代码已由 keep 规则全量保留，行为与 v3.5.1 完全一致，纯瘦身无功能变化
- 背景：v3.2 老客户端在线更新 v3.5.1 时反复报「sha256 不匹配」——实测发现
  加速镜像会忽略 Range 返回全量响应，46MB 大包在国内网络下断流概率高、
  直连易被链路篡改；体积减半后一次下载成功率大幅提升。
  （v3.4.1 已修复的下载器缺陷仅存在于 v3.4.1+ 客户端，v3.2 设备无法自愈，
  减小安装包是唯一能在服务端侧缓解的手段）

### 其他
- versionCode=19，versionName=3.5.2

## [v3.5.1] - 2026-11-19

### 修复（重要）
- **APK库扫不到「APK归纳」目录里的文件**：v3.5 的扫描逻辑沿用了归纳页的
  「排除归纳目录」设计，导致已归档的 APK 在 APK库页完全不可见
- 修复方式：扫描改为**标记而非排除**——归纳目录内的文件带 `inTargetDir` 标记：
  - APK库页：正常展示（带「已归纳」徽标），可安装/删除/查看详情
  - 归纳页：继续过滤不展示、不参与勾选归纳与「清理重复」（防止把归纳结果再次归纳或误删归档文件）
- 扫描缓存格式升级（新增标记字段），旧缓存自动失效重扫

### 其他
- versionCode=18，versionName=3.5.1

## [v3.5] - 2026-11-15

### 新增：APK 库页（第 4 个 Tab）
- **浏览本地所有 APK**：图标（异步解析、渐进浮现）+ 名称 + 版本 + 大小
- **存储卷标签分页**：「全部 / 本机存储 / U盘 / SD卡」一键切换，每个标签显示文件数
- **点击操作菜单**：
  - **安装**：调起系统安装器（损坏文件也可尝试，菜单内提示「可能不完整」）
  - **删除**：确认后删除文件，列表即时移除；已归纳文件的删除不影响归纳目录副本（文案说明）
  - **详情**：包名 / 版本码 / 版本名 / 大小 / 所在卷 / 完整性 / 完整路径
- 与归纳页**共用同一份扫描结果与缓存**，进入页面不重复扫描；归纳页/APK库页数据实时同步

### 优化
- 归纳完成后本地列表数据立即失效（源文件已移动），两页重新扫描后自动刷新

### 其他
- versionCode=17，versionName=3.5

## [v3.4.2] - 2026-11-10

### 更换
- **全新应用图标**：黑金风格「APK 整理」图标（盾牌 + 归纳卡片），适配 Android 自适应图标
  （5 个密度前景层 + 深灰背景层），桌面圆形/方形遮罩下均完整显示

### 其他
- versionCode=16，versionName=3.4.2

## [v3.4.1] - 2026-11-10

### 修复
- **在线更新下载后 sha256 校验失败**（v3.4 车机更新失败根因）：
  1. 断点续传半截文件改为**与下载 URL 绑定**（哈希命名）——直连残留的
     半截文件不再被镜像续传拼接，杜绝不同源内容错位导致校验必败
  2. 206 续传响应校验 **Content-Range 起点**与本地续传点一致，错位即丢弃按全量重下
  3. 新增**下载完整性显式检查**（实际字节数 ≠ 服务端总长 → 判「下载不完整」并清理重试）
  4. 每次下载前清理其它地址残留的临时文件，防缓存膨胀
- 已核实 GitHub 资产 digest 与发布 APK 的 sha256 完全一致，问题纯在客户端下载链路

### 其他
- versionCode=15，versionName=3.4.1

## [v3.4] - 2026-11-10

### 新增
- **重新扫描按钮**：扫描结果页（摘要卡）新增「重新扫描」入口，强制全盘重扫（绕过缓存）——
  插入新 U 盘 / 新下载 APK 后无需归纳完成即可刷新列表
- **清理重复文件**：列表中「已归纳」的重复源文件支持一键清理，删除前逐个执行
  **五重校验**——包名 + versionCode + versionName + 文件大小 + 签名 全部一致才删除
  （基于 `getPackageArchiveInfo(GET_SIGNATURES)` 读取未安装 APK 签名）；
  任何一项无法确认即保留，宁可不删、不可误删；解析失败的 XAPK/损坏包天然被保护

### 交互
- 清理前弹确认框（明确告知不可恢复与保护规则）；清理中按钮转圈禁用；
  完成后自动强制重扫刷新列表并显示结果消息（成功数/保留数）

### 其他
- versionCode=14，versionName=3.4

## [v3.3] - 2026-11-08

### 新增
- **「已归纳」标记**：扫描时一次性读取归纳目录构建「文件名→大小」索引（与归纳判重
  `findExistingSameSize` 同源判定，零额外 IO），目录中已存在同名同大小文件的 APK
  在列表中显示灰显「已归纳」徽标并整卡降透明度——COPY 模式下保留的原件、
  重复存放的安装包一眼可辨，列表更清爽
- 完整性异常与「已归纳」的文件默认不勾选（用户可手动勾选，归纳时自动跳过重复不产生副本）

### 优化
- 扫描结果缓存携带「已归纳」标记；加载缓存时对标记逐项复核（目标文件仍在且大小一致才保留），防止标记过期

### 其他
- versionCode=13，versionName=3.3

## [v3.2] - 2026-11-08

### 新增
- **按磁盘（存储卷）整理**：扫描时记录每个 APK 的来源卷（本机存储 / USB 存储设备 / SD 卡），
  归纳页新增卷筛选行（含各卷文件数），可单独整理某个磁盘中的全部 APK；
  卷名优先取系统描述（`StorageManager.getStorageVolumes()`），车机 ROM 信息不全时兜底「外置存储 N」
- **损坏 APK 检测提醒**（零额外权限）：对元信息解析失败的文件做 zip 结构校验——
  - 🔴「不完整·可能无法安装」：zip 目录区缺失，典型为下载中断/传输出错
  - 🟡「非标准安装包」：zip 正常但缺 AndroidManifest.xml（XAPK/APKS 容器、改名压缩包）
  - 🟡「元信息无法识别」：结构与清单正常但无法解析
  - 完整性异常的文件默认不勾选，用户可手动勾选归纳
- **M3 Expressive 全面升级**（material3 1.5.0-alpha18，为保持 compileSdk 36 兼容所选的最高可用版本）：
  - 主题切换 `MaterialExpressiveTheme` + `MotionScheme.expressive()`（全局弹性动画曲线），蓝白配色不变
  - 扫描/提取/检查更新加载动画换 `LoadingIndicator`
  - OTA 与批量提取进度条换 Expressive 波浪进度条（`LinearWavyProgressIndicator`）
  - 页面切换弹性滑动转场、摘要数字 `AnimatedContent` 切换、归纳进度弹性跟随、完成卡弹入动画

### 优化
- 扫描结果缓存携带卷与完整性信息，旧版缓存自动失效重扫

### 其他
- versionCode=12，versionName=3.2

## [v3.1] - 2026-11-08

### 新增
- **归纳前勾选预览**：扫描结果支持逐项勾选/全选，只归纳选中的文件，按钮实时显示「已选 N/M」
- **「可提取」筛选**：应用列表新增「可提取」标签页，一键筛出当前权限下无需 ADB 即可提取的应用
- **「需ADB」徽标**：无 ADB/Root 权限时，列表逐项标注哪些能直接提取、哪些需要 ADB 权限，预期诚实透明
- **批量提取跟随筛选**：批量按钮改为「提取当前列表（N）」，并在执行前弹确认框防误触；批量完成后可一键「重试失败项」
- **Shizuku 开启教程**：内置分步指引（手机无线调试配对 / 车机电脑 adb 两种方式）
- **归纳完成页「查看归纳目录」**：直接跳转文件管理器；设备无文件管理器（部分车机）时自动隐藏
- **扫描结果缓存**：二次进入毫秒级出列表，免全盘重扫；手动刷新或归纳后自动失效
- **比亚迪 DiLink 适配**：
  - 授权页提供「授权选项链」——标准全盘授权页无效时（比亚迪车机会用诱饵页拦截系统设置页），
    可换用应用详情页（权限 → 文件和媒体）等方式，逐项降级
  - 关于页自动识别 DiLink 版本（如「已适配比亚迪 DiLink 5.1 车机」）

### 修复
- **COPY 模式重复归纳产生无限 (1)(2) 副本**：目标目录已有同名同大小文件时自动跳过并标记「已归纳过」
- **提取重复产生副本**：已提取过的应用再次提取直接跳过，不再堆积副本
- **批量提取与单项提取并发冲突**：批量进行中禁用单项提取按钮，防止并发写同一文件
- **车机上 OTA 永久误报「无网络连接」**：不再要求 NET_CAPABILITY_VALIDATED（该标志依赖被墙的连通性探测服务）
- **XAPK/APKS 文件静默丢失**：无法解析元信息的安装包保留原名进列表并标注「未识别」，照样归纳
- **root 探测可能永久挂起**：su 等待加 5 秒超时，防授权框卡死提取流程
- **归纳/扫描任务切换竞态**：cancel 后等待旧任务真正退出（cancelAndJoin），避免短暂并发
- **归纳失败文案不准确**：区分「源文件已被移动/删除」与「权限不足/目录不可写」

### 优化
- **OTA 下载国内可用性**：直连 GitHub 失败自动切换加速镜像逐个重试；下载中断自动断点续传（最多 3 次）；
  下载完成 sha256 校验防半包安装
- **扫描进度节流**：150ms 合并进度回调，低端车机 SoC 不再因高频重组卡顿
- **应用图标按屏幕密度渲染**：高分屏（1080p+ 车机）图标不再发糊
- **提取成功提示 6 秒自动消失**；窗口分类计算加 remember 缓存

### 其他
- versionCode=11，versionName=3.1

## [v3.0] - 2026-10-13

### 重大变更（产品转型）
- **应用更名「APK归纳」**：从存储清理工具转型为 APK 管理工具，图标与品牌视觉全面换新
- **移除文件清理功能**：删除垃圾扫描、一键清理、回收站、应用占用排行等模块，聚焦 APK 管理
- **全新蓝白科技风配色**：冷白底 + 科技蓝主色，UI 全面简约化（三页导航：归纳 / 提取 / 设置）
- versionCode=10，versionName=3.0

### 新增（应用提取）
- **提取已安装应用 APK**：列出设备所有已安装应用（含系统应用），提取 APK 保存到
  `/storage/emulated/0/APK归纳/提取/`，命名「应用名+版本号.apk」
- **三级提取权限降级链**（参考 GitHub: RikkaApps/Shizuku）：
  1. 直接读取 —— 系统应用（/system /vendor /product 等）全局可读，宽松 ROM 的用户应用也可直读
  2. Shizuku（ADB 权限）—— 用户通过无线调试/PC adb 激活 Shizuku 后以 shell 身份提取
  3. Root（su）—— 已刷机设备直接提取
  4. 全部不可用时明确提示「暂时无法提取」，但应用列表始终可见
- 应用列表支持搜索（应用名/包名）、用户/系统应用筛选、单个提取与一键批量提取全部用户应用
- 列表展示真实应用图标、版本号、安装包大小

### 优化（APK 归纳）
- **扫描范围扩展到所有存储卷**：内置存储 + U 盘/SD 卡（车机 U 盘场景），自动发现新挂载卷
- **统一目录**：所有 APK 移动到 `/storage/emulated/0/APK归纳/`
- **命名规则**：应用名+版本号（如 `微信8.12.1.apk`），versionName 缺失回退 versionCode
- 同卷移动使用 `renameTo` 零拷贝快速路径；重名自动追加 `(n)` 序号
- 进入页面自动扫描（有存储权限时），归纳支持「移动/复制」两种模式
- 归纳目录与系统私有目录（Android/ 等）自动排除，防重复归纳

### 车机适配（延续）
- 宽屏/横屏自动切换侧边导航栏（NavigationRail），窄屏底部导航
- 授权页被精简的车机系统自动降级到运行时存储权限
- 主按钮 52dp 高度，触控友好；屏幕方向设置（自动/横屏/竖屏）保留

### 移除
- 垃圾扫描引擎（scanner/）、回收站（trash/）、应用占用排行（AppStorageScanner）
- 回收站相关设置、使用情况访问权限（PACKAGE_USAGE_STATS）、媒体权限
- 旧的绿色主题配色与五页导航

### 技术细节
- 新增依赖：`dev.rikka.shizuku:api:13.1.5`、`dev.rikka.shizuku:provider:13.1.5`（MIT）
- minSdk 31, targetSdk 36, compileSdk 36

---

## [v2.7.1] - 2026-08-04

### 优化（扫描进度体验）
- **扫描进度条改为渐变更新**：修复扫描时进度卡在固定值（0.05/0.30/0.55/0.80）不渐变的问题，每个阶段内按已扫描项数线性递增，进度条更流畅
- **扫描卡片新增线性进度条**：`ScanningCard` 在 `CircularProgressIndicator` 下方增加 `LinearProgressIndicator`，用户可直观看到当前阶段进度百分比
- **进度回调频率提升**：`ScanEngine.report` 从每 40 项回调一次改为每 25 项，进度更新更及时

### 优化（性能与内存）
- **SummaryCard 缓存 flatten 结果**：用 `remember(state.results)` 缓存 `flatten()` 结果，避免每次重组都创建新列表
- **CategoryCard 缓存选中项大小**：用 `remember(list, selected)` 缓存 `filter + sumOf` 结果，避免展开列表时每次重组都重新计算
- **CategoryCard 列表渲染数量优化**：展开时显示项数从 60 降为 50，减少一次性渲染的 Composable 数量
- **应用图标 Bitmap 内存优化**：`drawableToImageBitmap` 的 Bitmap 尺寸从 108px 降为 72px，单图标内存节省约 55%，在 200+ 应用列表中显著降低内存峰值

### 技术细节
- versionCode=10，versionName=2.7.1
- minSdk 31, targetSdk 36, compileSdk 36

---

## [v2.7] - 2026-08-03

### 修复（扫描误删自身目录）
- **扫描时排除本应用自身生成的目录**：`walkPublic` 和 `scanEmptyFolders` 两个扫描路径均跳过以下目录，避免误删回收站文件和 APK 整理成果
  - `.JingCunTrash/`（回收站目录）
  - `apk整理/`（APK 整理输出目录）
- 新增 `appGeneratedDirs` 排除集合，在目录遍历时 `continue` 跳过

### 新增（垃圾文件识别规则增强）
- 参考开源项目 [SD Maid SE](https://github.com/d4rken-org/sdmaid-se) 的过滤器规则，新增 `SYSTEM_JUNK`（系统残留文件）分类
- **新增垃圾文件名精确匹配**（11 项）：`.DS_Store`、`desktop.ini`、`thumbs.db`、`.INSTALLATION`、`.imei.txt`、`bt_activity_pkt.txt.last`、`.mmsyscache`、`.tlocalcookieid`、`.wps_preloaded_2.txt`、`.oukdtft`、`ppy_cross`
- **新增垃圾文件名前缀匹配**（2 项）：`._`（macOS AppleDouble 文件）、`sdm_write_test-`（SD 卡写入测试文件）
- **新增垃圾目录名匹配**（8 项）：`LOST.DIR`、`.Trashes`、`.Trash`、`.spotlight`、`.Spotlight-V100`、`.fseventsd`、`.TemporaryItems`、`.Trash-1000`
- **新增广告 SDK 缓存目录前缀匹配**（15 项）：`ApplifierVideoCache`、`burstlyVideoCache`、`UnityAdsVideoCache`、`ApplifierImageCache`、`burstlyImageCache`、`UnityAdsImageCache`、`__chartboost`、`.chartboost`、`adhub`、`.mobvista`、`.goadsdk`、`.goproduct`、`.mologiq`、`.Adcenix`
- 垃圾目录和广告缓存目录的内容文件全部标记为 `SYSTEM_JUNK` 分类
- HomeScreen 新增 `SYSTEM_JUNK` 分类的图标（`Icons.Filled.BugReport`）

### 技术细节
- versionCode=9，versionName=2.7
- minSdk 31, targetSdk 36, compileSdk 36

---

## [v2.6] - 2026-08-02

### 新增（主题模式）
- 设置页新增「主题模式」选项，支持 3 种模式切换：
  - **日间模式**：始终使用浅色主题
  - **夜间模式**：始终使用深色主题
  - **跟随系统**：随系统深色模式自动切换（默认）
- 主题选择即时生效并持久化到 DataStore
- `ThemeMode` 枚举 + `AppSettings.themeMode` 字段 + `JingCunTheme` 参数化

### 修复（在线更新功能）
- **设置页更新卡片新增下载/安装按钮**：检测到新版本后直接在卡片内显示「下载更新」按钮和完整更新日志，不再仅依赖弹窗
- **修复启动时弹窗不弹出问题**：新增 `dialogDismissed` 标记，区分"关闭弹窗"和"清除状态"
  - 用户点击"稍后"只关闭弹窗，设置页仍保留下载按钮
  - 不再因 `dismissUpdate()` 清空所有状态导致无法再次下载
- **更新日志展示**：设置页更新卡片内显示可滚动的更新日志区域，弹窗内也展示完整更新说明
- 下载中状态在卡片内显示进度条，下载完成显示「立即安装」按钮
- 错误状态显示「重试」按钮

### 技术细节
- versionCode=8，versionName=2.6
- minSdk 31, targetSdk 36, compileSdk 36

---

## [v2.5] - 2026-08-02

### 修复（应用图标显示）

#### 应用占用空间排行图标修复
- **`AppStorageInfo` 新增 `icon: Drawable?` 字段**，扫描时通过 `PackageManager.getApplicationIcon()` 获取应用原始图标
- 标准通道（StorageStatsManager）与降级通道（sourceDir）均在创建 `AppStorageInfo` 时获取图标
- 获取图标使用 `runCatching` 容错，失败时为 null
- **UI 层 `AppStorageItemCard` 修复**：原硬编码 `Icons.Filled.Android` 通用图标，现渲染应用真实图标
- 新增 `drawableToImageBitmap()` 辅助函数：将任意 `Drawable`（含 `AdaptiveIconDrawable` 自适应图标）绘制到 Bitmap 再转 `ImageBitmap`，兼容所有图标类型
- 图标获取失败时回退到默认 Android 图标，保证健壮性

### 技术细节
- versionCode=7，versionName=2.5
- minSdk 31, targetSdk 36, compileSdk 36

---

## [v2.4] - 2026-08-02

### 修复（应用闪退问题）

#### 主题兼容性（关键修复）
- **`Theme.JingCunCleaner.Main` 的 parent 从 `android:Theme.DeviceDefault.Light.NoActionBar` 改为 `android:Theme.Material.Light.NoActionBar`**
- 原因：`Theme.DeviceDefault` 在部分定制 ROM（车机 DiLink 等）上可能被精简或缺失，导致 `Resources$NotFoundException` 启动即闪退
- `Theme.Material.Light.NoActionBar` 是所有 Android 5.0+ 设备 guaranteed 存在的系统主题

#### MainActivity 启动防御
- `enableEdgeToEdge()` 加 `runCatching` 包裹，防止部分定制 ROM 抛异常导致启动崩溃
- DataStore Flow 加 `.catch{}` 操作符，DataStore 文件损坏时返回默认设置而非崩溃
- `applyOrientation()` 加 `runCatching`，防止设置屏幕方向时异常

#### SettingsRepository DataStore 异常处理
- `settings` Flow 加 `.catch{}` 操作符，在 DataStore IO 异常时 emit `emptyPreferences()`（返回默认 AppSettings），避免 ViewModel `stateIn` 传播异常导致崩溃

#### CleanerViewModel init 块防御
- init 块所有操作（`refreshStorage`、`updatePermission`、`cleanExpired`、`checkForUpdate`）均加 `runCatching`
- 任一初始化步骤失败不再导致 ViewModel 创建失败 → Activity 闪退

### 技术细节
- versionCode=6，versionName=2.4
- minSdk 31, targetSdk 36, compileSdk 36

---

## [v2.3] - 2026-08-02

### 修复（鲁棒性 / 健壮性）

#### TrashManager 回收站
- 修复文件大小计算 bug：原实现先移动文件再计算大小，导致 size 恒为 0，现改为移动前计算
- 引入 `Mutex` 保证并发安全，避免多协程同时操作索引文件导致数据错乱
- 索引文件原子写入：先写 `index.json.tmp` 再 rename，防止崩溃导致索引损坏
- 错误处理：移动失败时正确返回 null，避免产生孤立索引项

#### UpdateChecker / UpdateInstaller OTA 更新
- 修复 `versionToLong` 版本比较：补齐到固定 4 段，解决 `2.2` 与 `2.2.0` 误判为不同版本
- 网络预检查：无网络时立即返回，不再等待 10s 超时
- HTTP 状态码区分：403 限速 / 404 仓库不存在给精确提示
- 响应体大小限制 1MB，防恶意超大 JSON 导致 OOM
- 下载协程取消处理：`ensureActive()` 响应用户取消，避免后台继续下载
- `HttpURLConnection` try/finally disconnect，防连接泄漏
- 下载缓冲区从 8KB 提升到 64KB，减少 I/O 开销
- 安装前检查 `canRequestPackageInstalls()`，未授权时返回特殊状态引导授权
- 修复 `InstallResult` sealed class 子类未调用构造函数的编译错误

#### ScanEngine 扫描引擎
- 修复空文件夹误判：`listFiles()` 返回 null 时跳过，避免无权限目录被当作空文件夹
- 修复 `isApkResidual` 空指针：`getPackageArchiveInfo` 返回 null 或 applicationInfo 为 null 时安全返回
- 符号链接处理：扫描时跳过 symlink，避免重复计算或死循环

#### CleanerViewModel 状态管理
- 扫描 / 清理协程包裹 try-catch，异常时回退 IDLE 状态而非卡死
- `CancellationException` 正确重新抛出，不吞掉协程取消信号
- `reset()` 时取消进行中的扫描 / 清理 Job，防止后台完成覆盖重置状态
- 修复 `java.io.File` 重复导入导致的编译错误

### 改进（UI 美化与体验）

#### HomeScreen 主页
- `StorageCard` 存储环改用 sweepGradient 渐变，圆环更有层次质感
- `IdleScanCard` 扫描入口图标容器使用 primary→tertiary 线性渐变背景
- `CleanedCard` 清理完成卡片：渐变圆形成功图标 + 大字号释放空间展示
- 圆角统一升级（24dp / 28dp），视觉更柔和现代
- 字体层级优化：标题加粗、副标题颜色层次分明

#### TrashScreen 回收站
- 顶部摘要卡升级：渐变圆形图标 + 大标题 + 紧凑操作按钮布局
- 空状态：渐变圆形图标容器 + 居中大字提示，视觉更友好
- 文件项卡片：文件类型图标容器统一为 secondaryContainer 圆形

#### AboutScreen 关于
- Hero 卡片：渐变圆形应用图标 + 版本徽章（半透明背景圆角胶囊）
- 信息卡片圆角与阴影统一

#### ApkOrganizerScreen APK 整理
- `ApkIntroCard` 图标改用渐变背景，与全局视觉风格一致
- `ApkDoneCard` 完成卡片：渐变圆形成功图标 + 圆角按钮

### 技术细节
- `minSdk` 31、`targetSdk` 36、`compileSdk` 36
- versionCode=5，versionName=2.3
- 构建工具：Gradle 8.14.4 + Kotlin 2.1.21 + Compose BOM

---

## [v2.2] - 2026-08-02

### 新增

#### OTA 在线更新（GitHub Releases）
- App 启动时静默检查新版本，有更新自动弹窗提示
- 设置页「检查更新」按钮，手动触发检查并反馈状态
- 全局更新弹窗：展示版本号 / 更新说明 / 安装包大小
- 下载进度条（带百分比与字节数实时显示）
- **引导式安装**：通过 `FileProvider` 生成 `content://` URI，调起系统 `PackageInstaller` 由用户确认安装，无需 root 或系统签名
- 版本号点分比较算法（支持 `2.10.1` 等多段版本号，避免 `2.10 < 2.2` 的字符串比较坑）
- 网络超时与异常容错（连接 10s / 读取 15s，失败给用户友好提示）

#### 高刷新率适配
- 默认 60Hz；系统支持更高（90/120/144Hz）时自动跟随最高帧率
- 仅在「与当前分辨率相同的 mode」中挑选最高刷新率，避免误改分辨率
- 60Hz 设备保持系统默认不额外耗电
- 通过 `Window.attributes.preferredDisplayModeId` 设置，无需 manifest 权限

### 改进
- `AndroidManifest.xml` 新增 `INTERNET` / `ACCESS_NETWORK_STATE` 权限
- 新增 `FileProvider` 声明与 `res/xml/file_provider_paths.xml`，用于安全分享 OTA APK
- `CleanerViewModel` 新增 OTA 状态机（IDLE / CHECKING / AVAILABLE / DOWNLOADING / DOWNLOADED / ERROR）

### 修复
- `UpdateChecker` 版本比较 bug：原实现将 `v2.2` 转 `Long` 变成 `2`，比当前 versionCode=3 小会误判为无更新；改为基于 `versionName` 的点分比较

### 技术细节
- `minSdk` 31、`targetSdk` 36、`compileSdk` 36
- versionCode=4，versionName=2.2
- 构建工具：Gradle 8.14.4 + Kotlin 2.0.21 + Compose BOM

---

## [v2.1] - 2026-08-01

### 新增
- 已安装应用存储占用排行（按总大小降序展示）
- 支持降级模式：用户拒绝「所有文件访问权限」时切换到运行时权限，避免功能完全不可用
- 应用排行支持「使用情况访问」权限引导授权

### 改进
- `PermissionAdapter` 抽象统一处理标准/降级两种权限模式
- `AppStorageScanner` 在降级模式下使用 `StorageStatsManager` 替代直接文件访问

---

## [v2.0] - 2026-07-31

### 新增
- APK 整理功能：扫描设备内所有 `.apk`，按「应用名+版本号」重命名归档到 `/storage/emulated/0/apk整理/`
- 整理模式可选：复制（保留原文件）或移动（删除原文件）
- 解析未安装 APK 元信息时正确设置 `sourceDir`，避免 `loadLabel` 返回包名

### 改进
- 重构为 Jetpack Compose + Material 3 + NavigationSuiteScaffold
- 支持宽屏自适应（手机用 BottomBar，平板/车机用 NavigationRail）
- 引入 `WindowSizeClass` 区分设备形态

---

## [v1.1] - 2026-07-30

### 新增
- 回收站机制：删除文件先移入 `.JingCunTrash/`，元数据写入 `index.json`
- 一键恢复 / 单条恢复 / 彻底删除 / 清空回收站
- 过期自动清理（按保留天数，支持 3/7/14/30 天）
- 屏幕方向设置（自动 / 横屏 / 竖屏）

### 改进
- `DataStore Preferences` 替代 SharedPreferences 持久化设置
- 设置页新增「扫描后直接清理」「空文件夹扫描范围」「回收站保留天数」等选项

---

## [v1.0] - 2026-07-29

### 首次发布
- 垃圾文件扫描引擎（5 类：应用缓存 / 临时日志 / APK 残留 / 缩略图缓存 / 空文件夹）
- 自底向上空文件夹判定（仅标记空子树顶端，避免误删父目录链）
- 公共目录保护名单（DCIM、Pictures、Music 等系统目录即使为空也不删）
- 扫描进度分 4 阶段递增显示，避免卡在固定百分比
- 一键清理（按分类勾选，先删文件再按深度倒序删目录）
- Material 3 主题 + 圆角卡片 UI
