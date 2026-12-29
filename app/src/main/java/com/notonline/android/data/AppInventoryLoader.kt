package com.notonline.android.data

import android.Manifest
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.notonline.android.core.FirewallPolicy
import com.notonline.android.i18n.AppStrings
import com.notonline.android.model.AppLanguage
import com.notonline.android.model.AppPackageInfo
import com.notonline.android.model.UidGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

// 读取已安装应用并按 UID 聚合；Root 模式下同时合并底层包清单以绕过应用层隐藏
object AppInventoryLoader {

    // 缓存从 APK 文件解析的名称，避免每次刷新重复解压解析
    private val archiveLabelCache = ConcurrentHashMap<String, String>()

    suspend fun loadUidGroups(
        context: Context,
        language: AppLanguage,
        includeRootHidden: Boolean = false
    ): List<UidGroup> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val selfPkg = context.packageName
        val selfUid = context.applicationInfo.uid
        val installed = try {
            pm.getInstalledApplications(PackageManager.GET_META_DATA)
        } catch (_: Throwable) {
            emptyList()
        }

        val byPkg = LinkedHashMap<String, Pair<Int, AppPackageInfo>>()
        for (app in installed) {
            val pkg = app.packageName ?: continue
            val isSystem = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                (app.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0 ||
                app.uid < 10000
            val label = try {
                pm.getApplicationLabel(app).toString().ifBlank { pkg }
            } catch (_: Throwable) {
                pkg
            }
            val hasInternet = try {
                pm.checkPermission(Manifest.permission.INTERNET, pkg) == PackageManager.PERMISSION_GRANTED
            } catch (_: Throwable) {
                false
            }
            byPkg[pkg] = app.uid to AppPackageInfo(
                packageName = pkg,
                label = label,
                isSystem = isSystem,
                requestsInternet = hasInternet,
                apkPath = app.sourceDir
            )
        }

        if (includeRootHidden) {
            val rootRecords = RootPackageInventory.queryViaRoot()
            for ((pkg, rec) in rootRecords) {
                val existing = byPkg[pkg]
                if (existing != null) {
                    val info = existing.second
                    val mergedExtra = info.extraUids + rec.extraUids
                    byPkg[pkg] = existing.first to info.copy(
                        requestsInternet = info.requestsInternet || (rec.hasInetGid == true),
                        apkPath = info.apkPath ?: rec.apkPath,
                        extraUids = mergedExtra
                    )
                } else {
                    val label = resolveArchiveLabel(pm, rec.apkPath) ?: pkg
                    byPkg[pkg] = rec.uid to AppPackageInfo(
                        packageName = pkg,
                        label = label,
                        isSystem = rec.isSystem || rec.uid < 10000,
                        requestsInternet = rec.hasInetGid ?: true,
                        apkPath = rec.apkPath,
                        extraUids = rec.extraUids
                    )
                }
            }
        }

        val byUid = LinkedHashMap<Int, MutableList<AppPackageInfo>>()
        for ((uid, info) in byPkg.values) {
            byUid.getOrPut(uid) { mutableListOf() }.add(info)
        }

        val groups = ArrayList<UidGroup>(byUid.size)
        for ((uid, rawPkgs) in byUid) {
            val sorted = rawPkgs.sortedBy { it.packageName }
            val pkgNames = sorted.map { it.packageName }
            val isSystem = uid < 10000 || sorted.any { it.isSystem }
            val primary = pickPrimaryPackage(sorted)
            val primaryLabel = sharedUidLabel(uid, language) ?: primary.label
            val isSelfOrShizuku = uid == selfUid ||
                pkgNames.contains(selfPkg) ||
                pkgNames.contains(FirewallPolicy.SHIZUKU_PACKAGE)
            val isCritical = FirewallPolicy.isCriticalGroup(uid, pkgNames)

            val extraUids = sorted.flatMapTo(LinkedHashSet()) { it.extraUids }
            groups.add(
                UidGroup(
                    uid = uid,
                    ruleKey = FirewallPolicy.computeRuleKey(uid, pkgNames),
                    primaryLabel = primaryLabel,
                    primaryPackage = primary.packageName,
                    packages = sorted,
                    isSystem = isSystem,
                    isCriticalProtected = isCritical,
                    isSelfOrShizuku = isSelfOrShizuku,
                    requestsInternet = sorted.any { it.requestsInternet },
                    primaryApkPath = primary.apkPath,
                    extraUids = extraUids
                )
            )
        }

        groups.sortedWith(
            compareBy<UidGroup>({ !it.isSystem }, { it.primaryLabel.lowercase() }, { it.uid })
        )
    }

    // 后台快捷开关与定时触发专用：跳过应用名 IPC 和 APK 解析，显著加快冷启动速度
    suspend fun loadUidGroupsForFirewall(
        context: Context,
        includeRootHidden: Boolean = false
    ): List<UidGroup> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val selfPkg = context.packageName
        val selfUid = context.applicationInfo.uid
        val installed = try {
            pm.getInstalledApplications(0)
        } catch (_: Throwable) {
            emptyList()
        }

        val byPkg = LinkedHashMap<String, Pair<Int, AppPackageInfo>>()
        for (app in installed) {
            val pkg = app.packageName ?: continue
            val isSystem = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                (app.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0 ||
                app.uid < 10000
            val hasInternet = try {
                pm.checkPermission(Manifest.permission.INTERNET, pkg) == PackageManager.PERMISSION_GRANTED
            } catch (_: Throwable) {
                false
            }
            byPkg[pkg] = app.uid to AppPackageInfo(
                packageName = pkg,
                label = pkg,
                isSystem = isSystem,
                requestsInternet = hasInternet,
                apkPath = app.sourceDir
            )
        }

        if (includeRootHidden) {
            val rootRecords = RootPackageInventory.queryViaRoot()
            for ((pkg, rec) in rootRecords) {
                val existing = byPkg[pkg]
                if (existing != null) {
                    val info = existing.second
                    byPkg[pkg] = existing.first to info.copy(
                        requestsInternet = info.requestsInternet || (rec.hasInetGid == true),
                        apkPath = info.apkPath ?: rec.apkPath,
                        extraUids = info.extraUids + rec.extraUids
                    )
                } else {
                    byPkg[pkg] = rec.uid to AppPackageInfo(
                        packageName = pkg,
                        label = pkg,
                        isSystem = rec.isSystem || rec.uid < 10000,
                        requestsInternet = rec.hasInetGid ?: true,
                        apkPath = rec.apkPath,
                        extraUids = rec.extraUids
                    )
                }
            }
        }

        val byUid = LinkedHashMap<Int, MutableList<AppPackageInfo>>()
        for ((uid, info) in byPkg.values) {
            byUid.getOrPut(uid) { mutableListOf() }.add(info)
        }

        val groups = ArrayList<UidGroup>(byUid.size)
        for ((uid, rawPkgs) in byUid) {
            val sorted = rawPkgs.sortedBy { it.packageName }
            val pkgNames = sorted.map { it.packageName }
            val isSystem = uid < 10000 || sorted.any { it.isSystem }
            val primary = pickPrimaryPackage(sorted)
            val isSelfOrShizuku = uid == selfUid ||
                pkgNames.contains(selfPkg) ||
                pkgNames.contains(FirewallPolicy.SHIZUKU_PACKAGE)
            val isCritical = FirewallPolicy.isCriticalGroup(uid, pkgNames)
            val extraUids = sorted.flatMapTo(LinkedHashSet()) { it.extraUids }
            groups.add(
                UidGroup(
                    uid = uid,
                    ruleKey = FirewallPolicy.computeRuleKey(uid, pkgNames),
                    primaryLabel = primary.packageName,
                    primaryPackage = primary.packageName,
                    packages = sorted,
                    isSystem = isSystem,
                    isCriticalProtected = isCritical,
                    isSelfOrShizuku = isSelfOrShizuku,
                    requestsInternet = sorted.any { it.requestsInternet },
                    primaryApkPath = primary.apkPath,
                    extraUids = extraUids
                )
            )
        }
        groups
    }

    // 对被隐藏的应用，尝试直接从 APK 路径解析名称（带内存缓存）
    private fun resolveArchiveLabel(pm: PackageManager, apkPath: String?): String? {
        if (apkPath.isNullOrBlank()) return null
        archiveLabelCache[apkPath]?.let { cached ->
            return cached.ifEmpty { null }
        }
        val label = try {
            val pkgInfo = pm.getPackageArchiveInfo(apkPath, 0)
            val appInfo = pkgInfo?.applicationInfo
            if (appInfo != null) {
                appInfo.sourceDir = apkPath
                appInfo.publicSourceDir = apkPath
                pm.getApplicationLabel(appInfo).toString().ifBlank { null }
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
        archiveLabelCache[apkPath] = label ?: ""
        return label
    }

    private fun pickPrimaryPackage(sorted: List<AppPackageInfo>): AppPackageInfo {
        if (sorted.size == 1) return sorted.first()
        return sorted.firstOrNull { it.requestsInternet } ?: sorted.first()
    }

    private fun sharedUidLabel(uid: Int, language: AppLanguage): String? {
        return when (uid) {
            0 -> "Root"
            1000 -> AppStrings.get(language, "uid_system")
            1001 -> AppStrings.get(language, "uid_phone")
            1010 -> "Wi-Fi"
            1014 -> "DHCP"
            1051 -> "netd"
            1052 -> "DNS"
            1073 -> "NetworkStack"
            else -> null
        }
    }
}
