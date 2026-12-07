package com.concept.music.util

import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStreamWriter
import java.io.SyncFailedException
import java.io.Writer
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicLong

/**
 * 统一原子落盘与损坏文件保全工具：
 * 1. 所有关键用户 JSON / 二进制封面均先写入同目录唯一临时文件并执行 flush + fd.sync()，
 *    再走原子重命名（含 Windows/跨文件系统回退时的备份-替换-回滚链路），杜绝写半截毁档；
 * 2. 解析损坏的本地用户数据文件先重命名为 `<name>.corrupt.<ts>.bak`（滚动保留最近 maxBackups 份），
 *    再由调用方安全回退为空态，绝不静默直接覆写销毁历史数据。
 */
object AtomicFilePersistence {

    private val tempSeq = AtomicLong(0L)

    /**
     * 原子写入 UTF-8 JSON（或任意文本）到目标文件 [target]。
     * @param syncToDisk true（默认）执行 `fd.sync()` 确保断电/强杀级持久化（用于听歌统计、歌单、偏好等关键用户数据）；
     *                   false 保留临时文件写入 + flush + 原子重命名（杜绝半截写坏文件），但跳过闪存 fsync 屏障（适用于可重建 SWR/歌词/标签缓存）。
     */
    @Throws(IOException::class)
    fun writeJsonAtomically(
        target: File,
        syncToDisk: Boolean = true,
        writerBlock: (Writer) -> Unit
    ) {
        writeFileAtomically(target, syncToDisk = syncToDisk) { fos ->
            val writer = BufferedWriter(OutputStreamWriter(fos, StandardCharsets.UTF_8), 16 * 1024)
            writerBlock(writer)
            writer.flush()
        }
    }

    /**
     * 原子写入二进制流到目标文件 [target]，自动创建父目录、按需落盘同步并在失败时清理临时文件。
     */
    @Throws(IOException::class)
    fun writeFileAtomically(
        target: File,
        syncToDisk: Boolean = true,
        writerBlock: (FileOutputStream) -> Unit
    ) {
        val parent = target.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val seq = tempSeq.incrementAndGet()
        val tmp = File(parent, "${target.name}.tmp.${Thread.currentThread().id}.${System.nanoTime()}.$seq")
        try {
            FileOutputStream(tmp).use { fos ->
                writerBlock(fos)
                fos.flush()
                if (syncToDisk) {
                    try {
                        fos.fd.sync()
                    } catch (_: SyncFailedException) {
                        // 部分虚拟文件系统不支持 fd.sync()，flush 后继续执行原子替换
                    }
                }
            }
            replaceFileAtomically(tmp, target)
        } finally {
            if (tmp.exists()) {
                runCatching { tmp.delete() }
            }
        }
    }

    /**
     * 当关键用户 JSON 文件解析失败或内容为空/损坏时，将损坏原文件安全移出为
     * `${target.name}.corrupt.${System.currentTimeMillis()}.bak`（自动淘汰超过 [maxBackups] 份的最旧备份）。
     */
    fun backupCorruptFileIfNeeded(target: File, maxBackups: Int = 3): File? {
        if (!target.exists() || !target.isFile) return null
        val parent = target.parentFile
        val safeMax = maxBackups.coerceAtLeast(1)
        val prefix = "${target.name}.corrupt."
        val ts = System.currentTimeMillis()
        var backup = File(parent, "${prefix}${ts}.bak")
        if (backup.exists()) {
            backup = File(parent, "${prefix}${ts}_${tempSeq.incrementAndGet()}.bak")
        }

        var backedUp = runCatching { target.renameTo(backup) }.getOrDefault(false)
        if (!backedUp) {
            backedUp = runCatching {
                copyFileWithSync(target, backup)
                target.delete()
                backup.exists()
            }.getOrDefault(false)
        }
        if (!backedUp) {
            return null
        }

        pruneOldCorruptBackups(parent, prefix, safeMax)
        return backup
    }

    @Throws(IOException::class)
    private fun replaceFileAtomically(tmp: File, target: File) {
        if (tmp.renameTo(target)) return

        // Windows / 部分 Android 存储卷不支持 renameTo 覆盖已存在目标，走安全 .bak 备份-替换-回滚链路
        val seq = tempSeq.incrementAndGet()
        val bak = File(target.parentFile, "${target.name}.replace.${Thread.currentThread().id}.${System.nanoTime()}.$seq.bak")
        var movedOldToBak = false
        try {
            if (target.exists()) {
                movedOldToBak = target.renameTo(bak)
                if (!movedOldToBak) {
                    throw IOException("无法备份原目标文件，已中止替换以保护数据: ${target.name}")
                }
            }
            if (tmp.renameTo(target)) {
                if (movedOldToBak && bak.exists()) {
                    runCatching { bak.delete() }
                }
                return
            }
            // 同卷重命名仍失败时回退为带 fsync 的流式拷贝替换
            copyFileWithSync(tmp, target)
            if (movedOldToBak && bak.exists()) {
                runCatching { bak.delete() }
            }
        } catch (t: Throwable) {
            if (movedOldToBak && bak.exists()) {
                runCatching {
                    if (target.exists()) target.delete()
                    if (!bak.renameTo(target)) {
                        copyFileWithSync(bak, target)
                        bak.delete()
                    }
                }
            }
            if (t is IOException) throw t
            throw IOException("原子替换目标文件失败: ${target.name}", t)
        }
    }

    @Throws(IOException::class)
    private fun copyFileWithSync(src: File, dst: File) {
        FileInputStream(src).use { input ->
            FileOutputStream(dst).use { output ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    output.write(buf, 0, read)
                }
                output.flush()
                try {
                    output.fd.sync()
                } catch (_: SyncFailedException) {
                    // ignore unsupported fsync
                }
            }
        }
    }

    private fun pruneOldCorruptBackups(dir: File?, prefix: String, maxBackups: Int) {
        if (dir == null || !dir.exists()) return
        runCatching {
            val backups = dir.listFiles { f ->
                f.isFile && f.name.startsWith(prefix) && f.name.endsWith(".bak")
            } ?: return
            if (backups.size <= maxBackups) return
            backups.sortWith(
                compareByDescending<File> { extractBackupTimestamp(it.name, prefix) }
                    .thenByDescending { it.lastModified() }
                    .thenByDescending { it.name }
            )
            for (i in maxBackups until backups.size) {
                runCatching { backups[i].delete() }
            }
        }
    }

    private fun extractBackupTimestamp(name: String, prefix: String): Long {
        val tail = name.removePrefix(prefix).removeSuffix(".bak")
        val tsPart = tail.substringBefore('_')
        return tsPart.toLongOrNull() ?: 0L
    }
}
