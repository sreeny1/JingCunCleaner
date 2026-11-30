package com.jingcun.cleaner.apk

import android.content.Context
import android.content.pm.PackageManager
import android.os.Environment
import androidx.core.content.pm.PackageInfoCompat
import com.jingcun.cleaner.data.ApkOrganizeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * APK 归纳引擎。
 *
 * 扫描主存储与外接存储（U 盘/SD 卡，车机常用）下所有 .apk 文件，
 * 读取每个 APK 的应用显示名 + 版本号，按「应用名+版本号.apk」
 * （如 微信8.12.1.apk）移动/复制到统一目录 /storage/emulated/0/APK归纳/。
 *
 * 关键点（参考 GitHub: pass-with-high-score/universal-installer）：
 * 解析未安装 APK 必须先设置 applicationInfo.sourceDir / publicSourceDir，
 * 否则 loadLabel 会返回包名而非应用名。
 */
class ApkOrganizer(private val context: Context) {

    /**
     * 安装包完整性判定（仅对元信息解析失败的文件做 zip 结构校验）：
     * APK 本质是 zip；下载中断/传输出错的文件缺失尾部 central directory，
     * ZipFile 打开即抛异常，可据此确定性区分「损坏」与「非 APK」。
     */
    enum class ApkIntegrity {
        /** 解析正常 */
        OK,
        /** zip 目录区缺失：典型为下载中断/传输出错，大概率无法安装 */
        INCOMPLETE,
        /** zip 结构正常但缺 AndroidManifest.xml：XAPK/APKS 容器或改名压缩包 */
        NON_APK,
        /** zip 与清单均正常但元信息无法解析（少见） */
        UNKNOWN,
    }

    data class ApkInfo(
        val sourceFile: File,
        val appName: String,
        val packageName: String,
        val versionName: String,
        val versionCode: Long,
        val size: Long,
        /** 归纳后显示的文件名（应用名+版本号.apk），供 UI 预览 */
        val targetName: String,
        /** 能否解析出应用名/版本号；XAPK/APKS 容器与损坏包为 false，归纳时保留原文件名 */
        val recognized: Boolean = true,
        /** 来源存储卷显示名（本机存储 / USB 存储设备 / SD 卡…），供 UI 按卷筛选 */
        val volumeName: String = "",
        /** 完整性判定（仅解析失败的文件会带非 OK 值） */
        val integrity: ApkIntegrity = ApkIntegrity.OK,
        /** 归纳目录已存在同名同大小文件（COPY 模式归纳后保留的原件等） */
        val alreadyOrganized: Boolean = false,
        /** 文件位于归纳目标目录内：归纳页不展示/不参与归纳，APK库页正常浏览 */
        val inTargetDir: Boolean = false,
    )

    data class OrganizeResult(
        val apkInfo: ApkInfo,
        val targetPath: String,
        val success: Boolean,
        val reason: String = "",
    )

    /** 归纳目录内同应用多版本分组：keep=保留的最新版；olds=旧版本与同版本冗余副本 */
    data class VersionGroup(
        val appName: String,
        val packageName: String,
        val keep: ApkInfo,
        val olds: List<ApkInfo>,
    ) {
        val oldCount: Int get() = olds.size
    }

    data class Progress(val scanned: Int, val total: Int, val currentName: String)

    companion object {
        /** 归纳目标目录名（主存储根目录） */
        const val TARGET_DIR_NAME = "APK归纳"
        /** 支持的安装包扩展名（含分裂包格式） */
        private val APK_EXTS = setOf("apk", "apks", "xapk", "apkm")
        /** 扫描时跳过的系统/私有目录名 */
        private val SKIP_DIRS = setOf("Android", "proc", "sys", "dev", "data", "lost+found")
        /** 文件名 (n) 序号后缀（重复归纳副本标记，如 微信8.12.1(1).apk） */
        private val DUP_SUFFIX = Regex("\\(\\d+\\)")

        /**
         * 归纳目录内「同应用多版本」去重分组（清理旧版本功能的预览数据源）。
         *
         * 规则（宁可不删，不可误删）：
         * - 仅参与：位于归纳目标目录内、元信息可解析、包名非空的文件
         *   （XAPK 容器/损坏包一律不参与、不删除）
         * - 按包名分组，避免同名不同包（如国内版与 Play 版）被误合并
         * - 每组保留 versionCode 最高的一个；同 versionCode 时保留文件名
         *   不带 (n) 序号的原文件；其余旧版本与冗余副本进入 olds
         */
        fun groupOldVersions(apks: List<ApkInfo>): List<VersionGroup> =
            apks.asSequence()
                .filter { it.inTargetDir && it.recognized && it.packageName.isNotBlank() }
                .groupBy { it.packageName }
                .mapNotNull { (pkg, list) ->
                    if (list.size < 2) return@mapNotNull null
                    val sorted = list.sortedWith(
                        compareByDescending<ApkInfo> { it.versionCode }
                            .thenByDescending { it.versionName }
                            .thenBy { DUP_SUFFIX.containsMatchIn(it.targetName) }
                            .thenBy { it.targetName },
                    )
                    val keep = sorted.first()
                    VersionGroup(keep.appName, pkg, keep, sorted.drop(1))
                }
                .sortedBy { it.appName }
                .toList()
    }

    /** 归纳目标目录：/storage/emulated/0/APK归纳 */
    private val targetDir: File by lazy {
        File(Environment.getExternalStorageDirectory(), TARGET_DIR_NAME)
    }

    /** Shizuku 删除兜底钩子（ViewModel 注入；卓易通等代理 FS 拒绝应用进程删除时启用，未激活为 null） */
    var shizukuDeleter: ShizukuDelete? = null

    /**
     * 收集所有可扫描的存储卷根目录：内置存储 + U 盘/SD 卡。
     * 通过 getExternalFilesDirs 反推卷根（/storage/XXXX-XXXX 形式），兼容车机 U 盘。
     */
    fun storageVolumes(): List<File> {
        val volumes = LinkedHashSet<File>()
        runCatching {
            volumes.add(Environment.getExternalStorageDirectory())
            // /storage/emulated/0/Android/data/<pkg>/files → 反推各卷根
            context.getExternalFilesDirs(null).forEach { dir ->
                if (dir == null) return@forEach
                val path = dir.absolutePath
                val idx = path.indexOf("/Android/data/")
                if (idx > 0) {
                    val root = File(path.substring(0, idx))
                    if (root.exists() && root != Environment.getExternalStorageDirectory()) {
                        volumes.add(root)
                    }
                }
            }
        }
        return volumes.toList()
    }

    /**
     * 扫描所有存储卷中的 APK 文件（排除归纳目标目录与系统目录）。
     * @param onProgress 扫描进度回调（total=-1 表示总数未知）
     */
    suspend fun scanAll(onProgress: (Progress) -> Unit): List<ApkInfo> = withContext(Dispatchers.IO) {
        val result = mutableListOf<ApkInfo>()
        val visited = HashSet<String>()
        val targetPath = runCatching { targetDir.canonicalPath }.getOrDefault(targetDir.absolutePath)
        var scanned = 0
        // 卷根 → 显示名（本机存储 / USB 存储设备 / SD 卡 / 外置存储 N）
        val volumeNames = resolveVolumeNames()
        // 归纳目录「文件名→大小」索引：与归纳判重（findExistingSameSize）同源判定，
        // 命中者标记「已归纳」——COPY 模式下原件重现时灰显提示、默认不勾选
        val targetIndex = runCatching {
            targetDir.listFiles()?.associate { it.name to it.length() }
        }.getOrNull().orEmpty()
        for (volume in storageVolumes()) {
            val volumeLabel = volumeNames[runCatching { volume.canonicalPath }.getOrDefault(volume.absolutePath)]
                ?: "外置存储"
            val stack = ArrayDeque<File>()
            stack.addLast(volume)
            while (stack.isNotEmpty()) {
                // 响应协程取消
                currentCoroutineContext().ensureActive()
                val dir = stack.removeLast()
                val canonical = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
                if (!visited.add(canonical)) continue
                val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
                for (c in children) {
                    if (c.isDirectory) {
                        val path = runCatching { c.canonicalPath }.getOrDefault(c.absolutePath)
                        // 归纳目标目录不再排除（v3.5.1 修复 APK库扫不到归档文件），
                        // 其内文件带 inTargetDir 标记：归纳页过滤，APK库页正常展示；
                        // 系统/私有目录仍跳过（防误入深层系统路径）
                        if (c.name in SKIP_DIRS) continue
                        stack.addLast(c)
                    } else if (c.extension.lowercase(Locale.ROOT) in APK_EXTS) {
                        scanned++
                        onProgress(Progress(scanned, -1, c.name))
                        // 解析失败（XAPK/APKS 容器、损坏包）不再静默丢弃，保留原名进列表
                        val info = parseApk(c, volumeLabel) ?: unrecognizedInfo(c, volumeLabel)
                        // 归纳目录内的文件直接标记来源；不再做 alreadyOrganized 判定
                        // （它就在归纳目录里，按文件名匹配自身毫无意义）
                        val filePath = runCatching { c.canonicalPath }.getOrDefault(c.absolutePath)
                        result.add(
                            if (filePath.startsWith("$targetPath/")) {
                                info.copy(inTargetDir = true)
                            } else if (info.size > 0 && targetIndex[info.targetName] == info.size) {
                                info.copy(alreadyOrganized = true)
                            } else {
                                info
                            },
                        )
                    }
                }
            }
        }
        result
    }

    /**
     * 存储卷根路径 → 显示名。
     * 优先级：主存储固定「本机存储」；StorageManager.getStorageVolumes() 的系统描述名
     * （如「USB 存储设备」「SD 卡」）覆盖；getExternalFilesDirs 反推的其余卷兜底「外置存储 N」。
     */
    private fun resolveVolumeNames(): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        val primary = runCatching { Environment.getExternalStorageDirectory().canonicalPath }.getOrNull()
        if (primary != null) map[primary] = "本机存储"
        var extIndex = 1
        for (root in storageVolumes()) {
            val key = runCatching { root.canonicalPath }.getOrDefault(root.absolutePath)
            if (key == primary || map.containsKey(key)) continue
            map[key] = "外置存储 ${extIndex++}"
        }
        runCatching {
            val sm = context.getSystemService(Context.STORAGE_SERVICE) as android.os.storage.StorageManager
            for (v in sm.storageVolumes) {
                val dir = runCatching { v.directory?.canonicalPath }.getOrNull() ?: continue
                if (map.containsKey(dir)) {
                    val desc = runCatching { v.getDescription(context) }.getOrNull()
                    if (!desc.isNullOrBlank()) map[dir] = desc
                }
            }
        }
        return map
    }

    /** 解析单个 APK 元信息（应用名、版本号、图标备用信息） */
    private fun parseApk(file: File, volumeName: String): ApkInfo? = runCatching {
        val pm = context.packageManager
        val pi = pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_META_DATA) ?: return null
        val appInfo = pi.applicationInfo ?: return null
        // 关键：未安装 APK 必须设置 sourceDir/publicSourceDir，否则 loadLabel 返回包名
        appInfo.sourceDir = file.absolutePath
        appInfo.publicSourceDir = file.absolutePath
        val appName = runCatching { appInfo.loadLabel(pm).toString() }
            .getOrDefault(file.nameWithoutExtension)
        val versionName = pi.versionName ?: ""
        val versionCode = PackageInfoCompat.getLongVersionCode(pi)
        // versionName 为空时回退 versionCode，保证文件名可区分版本
        val verPart = versionName.ifBlank { "v$versionCode" }
        ApkInfo(
            sourceFile = file,
            appName = appName.ifBlank { file.nameWithoutExtension },
            packageName = pi.packageName ?: "",
            versionName = versionName,
            versionCode = versionCode,
            size = runCatching { file.length() }.getOrDefault(0L),
            targetName = "${sanitizeFileName("$appName$verPart")}.apk",
            volumeName = volumeName,
        )
    }.getOrNull()

    /** 无法解析元信息的安装包（XAPK/APKS 容器、损坏包）：保留原文件名归纳，并标注完整性判定 */
    private fun unrecognizedInfo(file: File, volumeName: String): ApkInfo = ApkInfo(
        sourceFile = file,
        appName = file.nameWithoutExtension,
        packageName = "",
        versionName = "",
        versionCode = 0L,
        size = runCatching { file.length() }.getOrDefault(0L),
        targetName = sanitizeFileName(file.name),
        recognized = false,
        volumeName = volumeName,
        integrity = classifyIntegrity(file),
    )

    /** zip 结构校验：损坏包（目录区缺失）→ INCOMPLETE；无清单 → NON_APK；其余 → UNKNOWN */
    private fun classifyIntegrity(file: File): ApkIntegrity = runCatching {
        java.util.zip.ZipFile(file).use { zip ->
            if (zip.getEntry("AndroidManifest.xml") != null) ApkIntegrity.UNKNOWN
            else ApkIntegrity.NON_APK
        }
    }.getOrElse { ApkIntegrity.INCOMPLETE }

    /**
     * 归纳一个 APK 到目标目录，命名为「应用名+版本号.apk」。
     *
     * 策略：
     * - 目标目录已有同名同大小文件 → 判定为重复归纳，跳过（防反复整理堆积 (1)(2) 副本）
     * - COPY：复制成功即成功
     * - MOVE：走 [FileOps.moveFile] 多策略回退链（renameTo → Files.move →
     *   复制+删除源），卓易通等兼容环境代理 FS 会静默拒绝 renameTo/delete，
     *   复制成功但删除源失败时不回滚、如实提示（副本真实有效，判重防堆积）
     */
    suspend fun organize(apk: ApkInfo, mode: ApkOrganizeMode): OrganizeResult = withContext(Dispatchers.IO) {
        // 扫描与归纳之间存在时间差，源文件可能已被移动/删除
        if (!apk.sourceFile.exists()) {
            return@withContext OrganizeResult(
                apk, apk.sourceFile.absolutePath, false,
                "源文件已不存在（可能已被移动或删除）",
            )
        }
        runCatching { targetDir.mkdirs() }
        findExistingSameSize(apk.targetName, apk.size)?.let {
            return@withContext OrganizeResult(apk, it.absolutePath, true, "已归纳过（跳过重复）")
        }
        val target = uniqueTarget(apk.targetName)
        if (mode == ApkOrganizeMode.COPY) {
            val copied = runCatching {
                apk.sourceFile.inputStream().use { input ->
                    target.outputStream().use { output -> input.copyTo(output, bufferSize = 128 * 1024) }
                }
                true
            }.getOrElse {
                // 复制失败清理半成品 target，防磁盘泄漏
                runCatching { target.delete() }
                false
            }
            return@withContext OrganizeResult(
                apkInfo = apk,
                targetPath = target.absolutePath,
                success = copied,
                reason = if (copied) "已复制" else "归纳失败：目标目录不可写或源文件读取失败",
            )
        }
        // MOVE：多策略回退链（shizukuDeleter 由 ViewModel 注入，未激活为 null）
        val mv = FileOps.moveFile(apk.sourceFile, target, shizukuDeleter)
        OrganizeResult(
            apkInfo = apk,
            targetPath = target.absolutePath,
            success = mv.outcome != FileOps.MoveOutcome.FAILED,
            reason = when (mv.outcome) {
                FileOps.MoveOutcome.MOVED -> "已移动"
                FileOps.MoveOutcome.COPIED_SOURCE_LOCKED ->
                    "已复制到归纳目录，但原文件删除被系统限制（卓易通等兼容环境常见），可在文件管理器中手动删除原文件"
                FileOps.MoveOutcome.FAILED -> "归纳失败：${mv.reason}"
            },
        )
    }

    /** 批量归纳 */
    suspend fun organizeAll(
        apks: List<ApkInfo>,
        mode: ApkOrganizeMode,
        onProgress: (done: Int, total: Int) -> Unit,
    ): List<OrganizeResult> = withContext(Dispatchers.IO) {
        val results = mutableListOf<OrganizeResult>()
        apks.forEachIndexed { index, apk ->
            results.add(organize(apk, mode))
            onProgress(index + 1, apks.size)
        }
        results
    }

    // ---------- 重复文件清理（同应用 + 同版本 + 同签名 才允许删除） ----------

    /** 解析未安装 APK 的应用图标（调用方需在 IO 线程；失败或无图标返回 null） */
    fun loadApkIcon(file: File): android.graphics.drawable.Drawable? = runCatching {
        val pm = context.packageManager
        val pi = pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_META_DATA)
            ?: return null
        val ai = pi.applicationInfo ?: return null
        // 必须指向 APK 文件本身，否则 loadIcon 会返回系统默认图标而非应用真实图标
        ai.sourceDir = file.absolutePath
        ai.publicSourceDir = file.absolutePath
        pm.getApplicationIcon(ai)
    }.getOrNull()

    /** 读取未安装 APK 的主签名（GET_SIGNATURES 自 API 1 起可用，兼容全部车机），失败返回 null */
    private fun signatureOf(file: File): String? = runCatching {
        context.packageManager
            .getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNATURES)
            ?.signatures
            ?.firstOrNull()
            ?.toCharsString()
    }.getOrNull()

    /**
     * 校验源 APK 与归纳目录副本是否为同一个应用、同一个版本：
     * 包名 + versionCode + versionName + 文件大小 + 签名 五重一致才认定。
     * 任何一项无法确认都返回 false——宁可不删，不可误删。
     */
    fun isSameAppVersion(source: ApkInfo, target: File): Boolean {
        if (!source.recognized || source.packageName.isBlank()) return false
        if (!target.exists() || target.length() != source.size) return false
        val pi = runCatching {
            context.packageManager.getPackageArchiveInfo(target.absolutePath, PackageManager.GET_SIGNATURES)
        }.getOrNull() ?: return false
        if (pi.packageName != source.packageName) return false
        if (PackageInfoCompat.getLongVersionCode(pi) != source.versionCode) return false
        if ((pi.versionName ?: "") != source.versionName) return false
        val sourceSig = signatureOf(source.sourceFile) ?: return false
        val targetSig = pi.signatures?.firstOrNull()?.toCharsString() ?: return false
        return sourceSig == targetSig
    }

    /**
     * 删除一个重复源文件：仅当归纳目录存在同应用/同版本/同签名的副本时执行。
     * 走 [FileOps.deleteFile] 回退链（卓易通等兼容环境的裸删除会被静默拒绝）。
     * @return true = 已删除
     */
    suspend fun deleteDuplicate(apk: ApkInfo): Boolean = withContext(Dispatchers.IO) {
        val target = File(targetDir, apk.targetName)
        if (!isSameAppVersion(apk, target)) return@withContext false
        FileOps.deleteFile(apk.sourceFile, shizukuDeleter).ok
    }

    /**
     * 删除归纳目录内的旧版本文件（「清理旧版本」功能，删除前逐个复验）。
     * 复验三条件任一不满足即拒绝删除，防止扫描后文件被移动/替换导致误删：
     * ① 文件仍可解析出元信息 ② 包名与分组一致 ③ versionCode 不高于保留版本。
     * 走 [FileOps.deleteFile] 回退链（卓易通等兼容环境需 Shizuku 兜底）。
     */
    suspend fun deleteOldVersionFile(apk: ApkInfo, expectedPackage: String, keepVersionCode: Long): Boolean =
        withContext(Dispatchers.IO) {
            if (!apk.sourceFile.exists()) return@withContext false
            val pi = runCatching {
                context.packageManager.getPackageArchiveInfo(apk.sourceFile.absolutePath, PackageManager.GET_META_DATA)
            }.getOrNull() ?: return@withContext false
            if (pi?.packageName != expectedPackage) return@withContext false
            if (PackageInfoCompat.getLongVersionCode(pi) > keepVersionCode) return@withContext false
            FileOps.deleteFile(apk.sourceFile, shizukuDeleter).ok
        }

    /** 归纳目标目录路径 */
    fun targetDir(): File = targetDir

    /** 目标目录下取唯一文件名：重名追加 (n) 序号，如 微信8.12.1(1).apk */
    private fun uniqueTarget(name: String): File {
        val base = name.removeSuffix(".apk")
        var target = File(targetDir, "$base.apk")
        var n = 1
        while (target.exists()) {
            target = File(targetDir, "$base($n).apk")
            n++
        }
        return target
    }

    /** 目标目录已存在同名且同大小的文件（重复归纳判定） */
    private fun findExistingSameSize(name: String, size: Long): File? {
        val f = File(targetDir, name)
        return if (f.exists() && size > 0 && f.length() == size) f else null
    }

    // ---------- 扫描结果缓存（二次进入秒出列表，免全盘重扫） ----------

    private val cacheFile: File
        get() = File(context.cacheDir, "apk_scan_cache.json")

    /** 保存扫描结果到缓存（json 数组，含路径/大小/元信息） */
    fun saveScanCache(list: List<ApkInfo>) {
        if (list.isEmpty()) return
        runCatching {
            val arr = org.json.JSONArray()
            list.forEach { a ->
                arr.put(
                    org.json.JSONObject()
                        .put("p", a.sourceFile.absolutePath)
                        .put("s", a.size)
                        .put("n", a.appName)
                        .put("pkg", a.packageName)
                        .put("vn", a.versionName)
                        .put("vc", a.versionCode)
                        .put("t", a.targetName)
                        .put("r", a.recognized)
                        .put("vol", a.volumeName)
                        .put("ig", a.integrity.name)
                        .put("ao", a.alreadyOrganized)
                        .put("itd", a.inTargetDir),
                )
            }
            cacheFile.writeText(arr.toString())
        }
    }

    /** 读取扫描缓存；旧版本缓存（无卷名字段）直接失效；逐条校验文件仍存在且大小一致，全部失效时返回 null */
    suspend fun loadScanCache(): List<ApkInfo>? = withContext(Dispatchers.IO) {
        runCatching {
            val arr = org.json.JSONArray(cacheFile.readText())
            // v3.5.1 之前缓存的条目没有卷名/归纳目录标记字段，直接失效重扫
            val first = arr.optJSONObject(0)
            if (first != null && (!first.has("vol") || !first.has("itd"))) return@runCatching null
            val out = mutableListOf<ApkInfo>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val f = File(o.optString("p"))
                val size = o.optLong("s", 0L)
                if (!f.exists() || f.length() != size) continue
                out.add(
                    ApkInfo(
                        sourceFile = f,
                        appName = o.optString("n"),
                        packageName = o.optString("pkg"),
                        versionName = o.optString("vn"),
                        versionCode = o.optLong("vc", 0L),
                        size = size,
                        targetName = o.optString("t"),
                        recognized = o.optBoolean("r", true),
                        volumeName = o.optString("vol"),
                        integrity = runCatching {
                            ApkIntegrity.valueOf(o.optString("ig", "OK"))
                        }.getOrDefault(ApkIntegrity.OK),
                        // 缓存标记复核：目标目录仍存在同名同大小文件才保留「已归纳」
                        alreadyOrganized =
                            o.optBoolean("ao", false) &&
                                findExistingSameSize(o.optString("t"), size) != null,
                        inTargetDir = o.optBoolean("itd", false),
                    ),
                )
            }
            out.ifEmpty { null }
        }.getOrNull()
    }

    /** 清除扫描缓存（归纳完成后源文件已变更，缓存失效） */
    fun clearScanCache() {
        runCatching { cacheFile.delete() }
    }

    /** 文件名非法字符清理 */
    private fun sanitizeFileName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "未命名" }
}
