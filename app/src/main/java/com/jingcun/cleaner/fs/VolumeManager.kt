package com.jingcun.cleaner.fs

import android.content.Context
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** 单个存储卷的信息（挂载点、显示名、容量、只读状态、文件系统类型） */
data class VolumeInfo(
    val dir: File,
    val name: String,
    val isRemovable: Boolean,
    val uuid: String?,
    val totalBytes: Long,
    val freeBytes: Long,
    /** 只读卷（系统只读挂载或可写探针失败）：写操作入口禁用并挂徽标 */
    val readOnly: Boolean,
    /** 文件系统类型（/proc/mounts 解析；vfat → FAT32 单文件 4GB 上限） */
    val fsType: String,
) {
    val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0L)
    val usedFraction: Float get() = if (totalBytes > 0) usedBytes.toFloat() / totalBytes else 0f
}

/**
 * 存储卷管理：卷枚举 / 热插拔回调 / 可写探针 / 文件系统类型识别。
 *
 * 关键设计（docs/FILE_MANAGER_PLAN.md §三）：
 * - 卷枚举：StorageManager.getStorageVolumes()，Android 11+ getDirectory() 直接拿挂载点
 *   （本应用 minSdk=31 天然可用），主存储固定「本机存储」命名
 * - 热插拔：registerStorageVolumeCallback（API 30+），插拔后由调用方重新枚举刷新 UI
 * - 只读判定：挂载状态 MEDIA_MOUNTED_READ_ONLY → 可写探针（写 .probe 临时文件）
 *   兜底——很多车机 NTFS 卷显示可写但实际只读
 * - FAT32 边界：/proc/mounts 解析 fsType，vfat 卷复制 ≥4GB 文件时提前报准确错误
 */
class VolumeManager(context: Context) {

    private val appContext = context.applicationContext
    private val sm = appContext.getSystemService(Context.STORAGE_SERVICE) as StorageManager
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 可写探针结果缓存：挂载点 → (只读?, 时间戳)；60s TTL 防止反复写探针文件 */
    private val probeCache = ConcurrentHashMap<String, Pair<Boolean, Long>>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    /** 卷显示名兜底序号（非本机且无系统描述名时：外置存储 1/2/…） */
    private fun describeFallback() = "外置存储"

    // ---- 热插拔 ----

    /** 注册热插拔监听；返回反注册函数（ViewModel.onCleared 时调用） */
    fun addListener(listener: () -> Unit): () -> Unit {
        ensureCallbackRegistered()
        listeners.add(listener)
        return { listeners.remove(listener) }
    }

    private val volumeCallbackRegistered = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun ensureCallbackRegistered() {
        // 注册成功才置位：首次注册抛异常（如 ROM 限制）时下次 addListener 可重试，
        // 否则热插拔监听将永久失效
        if (volumeCallbackRegistered.get()) return
        runCatching {
            sm.registerStorageVolumeCallback(mainExecutor, object : StorageManager.StorageVolumeCallback() {
                override fun onStateChanged(volume: StorageVolume) {
                    // 插拔事件（mount/unmount/eject）统一广播；调用方（ViewModel）负责重新枚举并刷新状态
                    listeners.forEach { runCatching { it() } }
                }
            })
            volumeCallbackRegistered.set(true)
        }
    }

    private val mainExecutor by lazy {
        java.util.concurrent.Executor { mainHandler.post(it) }
    }

    // ---- 卷枚举 ----

    /** 枚举全部已挂载卷（主存储在前）。挂载点、描述名均带 runCatching 兜底防车机 ROM 差异 */
    fun volumes(): List<VolumeInfo> {
        val result = LinkedHashMap<String, VolumeInfo>()
        val primaryPath = runCatching { Environment.getExternalStorageDirectory().canonicalPath }.getOrNull()
        var extIndex = 1
        runCatching {
            for (v in sm.storageVolumes) {
                val dir: File = runCatching { v.directory }.getOrNull() ?: continue
                val mountedState = runCatching { Environment.getExternalStorageState(dir) }.getOrNull()
                if (mountedState != Environment.MEDIA_MOUNTED &&
                    mountedState != Environment.MEDIA_MOUNTED_READ_ONLY
                ) continue // 只列出已挂载卷（unmounted/ejecting 的跳过）
                val pathKey = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
                if (result.containsKey(pathKey)) continue
                val name = when {
                    pathKey == primaryPath -> "本机存储"
                    else -> runCatching { v.getDescription(appContext) }.getOrNull()
                        ?.takeIf { it.isNotBlank() }
                        ?: "${describeFallback()} ${extIndex++}"
                }
                val stat = runCatching { android.os.StatFs(dir.absolutePath) }.getOrNull()
                result[pathKey] = VolumeInfo(
                    dir = dir,
                    name = name,
                    isRemovable = runCatching { v.isRemovable }.getOrDefault(pathKey != primaryPath),
                    uuid = runCatching { v.uuid }.getOrNull(),
                    totalBytes = stat?.let { runCatching { it.totalBytes }.getOrDefault(0L) } ?: 0L,
                    freeBytes = stat?.let { runCatching { it.availableBytes }.getOrDefault(0L) } ?: 0L,
                    readOnly = mountedState == Environment.MEDIA_MOUNTED_READ_ONLY || isProbeReadOnly(dir),
                    fsType = fsTypeOf(pathKey),
                )
            }
        }
        return result.values.toList()
    }

    // ---- 可写探针 ----

    /** 探针结果 60 秒内复用，避免每次重组都写临时文件 */
    private fun isProbeReadOnly(dir: File): Boolean {
        val key = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
        val cached = probeCache[key]
        val now = System.currentTimeMillis()
        if (cached != null && now - cached.second < PROBE_TTL_MS) return cached.first
        val readOnly = !probeWritable(dir)
        probeCache[key] = readOnly to now
        return readOnly
    }

    /** 可写探针：写一个临时文件再删除，全链成功才算可写（只读卷/NFS/代理 FS 均能识别） */
    private fun probeWritable(dir: File): Boolean = runCatching {
        val probe = File(dir, ".jingcun_probe_${System.currentTimeMillis()}")
        probe.outputStream().use { it.write(0x1) }
        val ok = probe.delete()
        ok
    }.getOrDefault(false)

    // ---- 文件系统类型 ----

    companion object {
        private const val PROBE_TTL_MS = 60_000L

        /** FAT32 单文件上限 4GiB（0xFFFFFFFF），复制前用于提前给出准确报错 */
        const val FAT32_LIMIT_BYTES = 4L * 1024 * 1024 * 1024

        /** FAT32 家族类型（含 fuseblk 桥接形态，常见于 U盘/SD 卡） */
        fun isFat32Family(fsType: String): Boolean =
            fsType == "vfat" || fsType == "fuseblk" || fsType == "msdos"

        fun primaryPath(): String =
            runCatching { Environment.getExternalStorageDirectory().canonicalPath }.getOrDefault("")

        /**
         * /proc/mounts 解析任意路径所属挂载点的文件系统类型。
         * 匹配最长前缀挂载点（U盘挂载在 /mnt/media_rw/xxx 或 /storage/xxxx 下）。
         * vfat/fuseblk(vfat 内核态桥) → FAT32 家族；exfat/ntfs/ext4/f2fs 等如实透传。
         */
        fun fsTypeOf(pathKey: String): String {
            if (pathKey.trimEnd('/') == primaryPath().trimEnd('/')) return "emulated"
            return runCatching {
                val lines = java.io.File("/proc/mounts").readLines()
                var best: Pair<Int, String>? = null
                for (line in lines) {
                    val fields = line.split(" ").filter { it.isNotBlank() }
                    if (fields.size < 3) continue
                    val mountPoint = fields[1]
                        .replace("\\040", " ") // /proc/mounts 转义空格
                        .replace("\\011", "\t")
                    val p = mountPoint.trimEnd('/')
                    val target = pathKey.trimEnd('/')
                    if (target == p || target.startsWith("$p/")) {
                        val len = p.length
                        if (best == null || len > best.first) best = len to fields[2]
                    }
                }
                best?.second ?: ""
            }.getOrDefault("")
        }
    }
}
