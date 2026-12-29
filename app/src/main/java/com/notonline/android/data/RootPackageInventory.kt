package com.notonline.android.data

import android.util.Log
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

// 通过 Root 读取系统完整包名、UID 与联网 GID（绕过 HMA-OSS 等应用层隐藏）
object RootPackageInventory {

    data class RootPkgRecord(
        val packageName: String,
        val uid: Int,
        val isSystem: Boolean,
        val apkPath: String?,
        val hasInetGid: Boolean?,
        val extraUids: Set<Int> = emptySet()
    )

    // 解析形如：package:/data/app/~~abc==/pkg-xyz==/base.apk=com.example.app uid:10475,1010475
    fun parsePmListLine(line: String, isSystem: Boolean): RootPkgRecord? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("package:")) return null
        val body = trimmed.removePrefix("package:")
        val uidIdx = body.lastIndexOf(" uid:")
        if (uidIdx <= 0) return null
        val left = body.substring(0, uidIdx).trim()
        val uidRaw = body.substring(uidIdx + " uid:".length).trim()
        val allUids = uidRaw.split(',').mapNotNull { it.trim().toIntOrNull() }
        if (allUids.isEmpty()) return null
        val uid = allUids.first()
        val extraUids = allUids.drop(1).toSet()
        // 兼容 Android 11+ APK 路径中含 base64 的 "=="
        val eqIdx = left.lastIndexOf('=')
        if (eqIdx <= 0 || eqIdx >= left.length - 1) return null
        val apkPath = left.substring(0, eqIdx).trim().ifEmpty { null }
        val pkgName = left.substring(eqIdx + 1).trim()
        if (pkgName.isEmpty()) return null
        return RootPkgRecord(
            packageName = pkgName,
            uid = uid,
            isSystem = isSystem || uid < 10000,
            apkPath = apkPath,
            hasInetGid = null,
            extraUids = extraUids
        )
    }

    // 解析 /data/system/packages.list：包名 uid debugFlag dataDir seinfo gids
    fun parsePackagesListLine(line: String): RootPkgRecord? {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return null
        val parts = trimmed.split(Regex("\\s+"))
        if (parts.size < 2) return null
        val pkgName = parts[0]
        val uid = parts[1].toIntOrNull() ?: return null
        val seinfo = if (parts.size >= 5) parts[4] else ""
        val gids = if (parts.size >= 6) parts[5] else null
        val hasInet = gids != null &&
            !gids.equals("none", ignoreCase = true) &&
            gids.split(',').any { it.trim() == "3003" }
        val isSysFallback = uid < 10000 ||
            seinfo.contains("platform", ignoreCase = true) ||
            seinfo.contains("privapp", ignoreCase = true)
        return RootPkgRecord(
            packageName = pkgName,
            uid = uid,
            isSystem = isSysFallback,
            apkPath = null,
            hasInetGid = hasInet
        )
    }

    fun parseRootInventoryOutput(output: String): Map<String, RootPkgRecord> {
        val records = LinkedHashMap<String, RootPkgRecord>()
        var section = ""
        for (rawLine in output.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            when (line) {
                "===SYS===" -> {
                    section = "SYS"
                    continue
                }
                "===USER===" -> {
                    section = "USER"
                    continue
                }
                "===PKGLIST===" -> {
                    section = "PKGLIST"
                    continue
                }
            }
            when (section) {
                "SYS" -> parsePmListLine(line, isSystem = true)?.let { rec ->
                    records[rec.packageName] = rec
                }
                "USER" -> parsePmListLine(line, isSystem = false)?.let { rec ->
                    records[rec.packageName] = rec
                }
                "PKGLIST" -> parsePackagesListLine(line)?.let { rec ->
                    val existing = records[rec.packageName]
                    if (existing != null) {
                        records[rec.packageName] = existing.copy(
                            hasInetGid = rec.hasInetGid ?: existing.hasInetGid
                        )
                    } else {
                        records[rec.packageName] = rec
                    }
                }
            }
        }
        return records
    }

    fun queryViaRoot(): Map<String, RootPkgRecord> {
        val script = buildString {
            append("export PATH=/system/bin:/system/xbin:/vendor/bin:\$PATH\n")
            append("echo \"===SYS===\"\n")
            append("cmd package list packages -s -U -f 2>/dev/null || pm list packages -s -U -f 2>/dev/null || true\n")
            append("echo \"===USER===\"\n")
            append("cmd package list packages -3 -U -f 2>/dev/null || pm list packages -3 -U -f 2>/dev/null || true\n")
            append("echo \"===PKGLIST===\"\n")
            append("cat /data/system/packages.list 2>/dev/null || true\n")
        }
        val startMs = System.currentTimeMillis()
        var proc: Process? = null
        return try {
            proc = ProcessBuilder("su", "-c", "sh")
                .redirectErrorStream(true)
                .start()
            val outputBuf = StringBuilder()
            // 并发读取输出，避免包清单超过 64 KB 管道缓冲导致 cat 阻塞死锁
            val readerThread = Thread({
                try {
                    InputStreamReader(proc.inputStream, Charsets.UTF_8).use { reader ->
                        val buf = CharArray(8192)
                        while (true) {
                            val n = reader.read(buf)
                            if (n < 0) break
                            synchronized(outputBuf) {
                                outputBuf.append(buf, 0, n)
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
            }, "notonline-inv-reader").apply {
                isDaemon = true
                start()
            }
            proc.outputStream.use { out ->
                out.write(script.toByteArray(Charsets.UTF_8))
                out.flush()
            }
            val finished = proc.waitFor(12L, TimeUnit.SECONDS)
            val elapsed = System.currentTimeMillis() - startMs
            if (!finished) {
                try {
                    proc.inputStream.close()
                } catch (_: Throwable) {
                }
                proc.destroyForcibly()
                Log.w("NotOnline", "root inventory timeout (${elapsed}ms)")
                return emptyMap()
            }
            readerThread.join(2_000L)
            val output = synchronized(outputBuf) { outputBuf.toString() }
            val records = parseRootInventoryOutput(output)
            Log.i("NotOnline", "root inventory count=${records.size} (${elapsed}ms)")
            records
        } catch (e: Throwable) {
            val elapsed = System.currentTimeMillis() - startMs
            Log.w("NotOnline", "root inventory error (${elapsed}ms): ${e.message}")
            emptyMap()
        } finally {
            try {
                proc?.destroy()
            } catch (_: Throwable) {
            }
        }
    }
}
