package com.notonline.android.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.IBinder
import android.service.quicksettings.TileService
import android.util.Log
import com.notonline.android.BuildConfig
import com.notonline.android.IShizukuFirewallService
import com.notonline.android.data.SettingsStore
import com.notonline.android.model.AppSettings
import com.notonline.android.model.BackendReadyState
import com.notonline.android.model.BackendStatus
import com.notonline.android.model.FirewallBackend
import com.notonline.android.model.FirewallRuntimeState
import com.notonline.android.model.UidGroup
import com.notonline.android.service.BlackholeVpnService
import com.notonline.android.service.NotOnlineTileService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

// 统一管理 Root（iptables）、Shizuku（Android 13+ chain3）、免 Root 本地 VPN 三种防火墙实现
object FirewallController {

    const val SHIZUKU_REQUEST_CODE = 20086

    private val _status = MutableStateFlow(BackendStatus(FirewallBackend.ROOT, BackendReadyState.NEED_PERMISSION))
    val status: StateFlow<BackendStatus> = _status.asStateFlow()

    private val _runtimeState = MutableStateFlow<FirewallRuntimeState>(FirewallRuntimeState.Idle)
    val runtimeState: StateFlow<FirewallRuntimeState> = _runtimeState.asStateFlow()

    private val operationMutex = Mutex()

    @Volatile
    private var lastAppliedBackend: FirewallBackend? = null

    @Volatile
    private var boundService: IShizukuFirewallService? = null

    @Volatile
    private var pendingConnection: CompletableDeferred<IShizukuFirewallService?>? = null

    @Volatile
    private var shizukuCapabilityOk: Boolean = false

    private var activeConnection: ServiceConnection? = null

    private fun buildArgs(context: Context): Shizuku.UserServiceArgs {
        return Shizuku.UserServiceArgs(
            ComponentName(context.packageName, ShizukuFirewallService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("firewall")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    fun isShizukuInstalled(context: Context): Boolean {
        return try {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(FirewallPolicy.SHIZUKU_PACKAGE, 0)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun openShizukuApp(context: Context): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(FirewallPolicy.SHIZUKU_PACKAGE) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun checkShizukuState(context: Context): BackendReadyState {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return BackendReadyState.SHIZUKU_UNSUPPORTED
        }
        // 先直接探测 Shizuku 服务通道，避免被隐藏应用列表误判为未安装
        val alive = try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
        if (alive) {
            val granted = try {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            } catch (_: Throwable) {
                false
            }
            return if (granted) BackendReadyState.READY else BackendReadyState.NEED_PERMISSION
        }
        return if (isShizukuInstalled(context)) {
            BackendReadyState.SHIZUKU_NOT_RUNNING
        } else {
            BackendReadyState.SHIZUKU_NOT_INSTALLED
        }
    }

    fun requestShizukuPermission(): Boolean {
        return try {
            if (!Shizuku.pingBinder()) return false
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) return true
            Shizuku.requestPermission(SHIZUKU_REQUEST_CODE)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun checkRootState(): BackendReadyState {
        return try {
            val proc = ProcessBuilder("su", "-c", "id")
                .redirectErrorStream(true)
                .start()
            val finished = proc.waitFor(3, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroy()
                return BackendReadyState.NEED_PERMISSION
            }
            val output = proc.inputStream.bufferedReader().use { it.readText() }
            if (proc.exitValue() == 0 && output.contains("uid=0")) {
                BackendReadyState.READY
            } else {
                BackendReadyState.NEED_PERMISSION
            }
        } catch (_: Throwable) {
            BackendReadyState.ROOT_NOT_FOUND
        }
    }

    fun checkVpnState(context: Context): BackendReadyState {
        return if (VpnService.prepare(context) == null) {
            BackendReadyState.READY
        } else {
            BackendReadyState.NEED_PERMISSION
        }
    }

    suspend fun refreshStatus(context: Context, backend: FirewallBackend): BackendStatus {
        val state = when (backend) {
            FirewallBackend.ROOT -> withContext(Dispatchers.IO) { checkRootState() }
            FirewallBackend.SHIZUKU -> checkShizukuState(context)
            FirewallBackend.VPN -> checkVpnState(context)
        }
        val next = BackendStatus(backend, state)
        _status.value = next
        return next
    }

    suspend fun awaitShizukuBinder(timeoutMs: Long = 2500L): Boolean {
        val aliveNow = try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
        if (aliveNow) return true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false

        val deferred = CompletableDeferred<Boolean>()
        val listener = Shizuku.OnBinderReceivedListener {
            deferred.complete(true)
        }
        return try {
            Shizuku.addBinderReceivedListenerSticky(listener)
            withTimeoutOrNull(timeoutMs) { deferred.await() } == true || try {
                Shizuku.pingBinder()
            } catch (_: Throwable) {
                false
            }
        } catch (_: Throwable) {
            false
        } finally {
            try {
                Shizuku.removeBinderReceivedListener(listener)
            } catch (_: Throwable) {
            }
        }
    }

    suspend fun applyFirewall(
        context: Context,
        store: SettingsStore,
        settings: AppSettings,
        groups: List<UidGroup>,
        nowMillis: Long = System.currentTimeMillis()
    ): Result<Unit> = withContext(Dispatchers.IO) {
        operationMutex.withLock {
            _runtimeState.value = FirewallRuntimeState.Applying

            // 切换模式时先清理上一个模式残留的规则；Shizuku -> Root 直接接管 chain3 增量更新
            val prevBackend = lastAppliedBackend
            if (prevBackend != null && prevBackend != settings.backend) {
                if (!(prevBackend == FirewallBackend.SHIZUKU && settings.backend == FirewallBackend.ROOT)) {
                    clearBackendOnly(context, store, prevBackend, store.settings.value.appliedShizukuPackages)
                }
            }
            // Root 和 Shizuku 共用 appliedShizukuPackages，仅在切到 VPN 时通过 Shizuku 清理
            if (settings.backend == FirewallBackend.VPN && store.settings.value.appliedShizukuPackages.isNotEmpty()) {
                clearBackendOnly(context, store, FirewallBackend.SHIZUKU, store.settings.value.appliedShizukuPackages)
            }
            if (settings.backend != FirewallBackend.VPN && BlackholeVpnService.isRunning.value) {
                BlackholeVpnService.stop(context)
            }

            val blockedUids = FirewallPolicy.collectBlockedUids(groups, settings, nowMillis)
            val blockedPkgs = FirewallPolicy.collectBlockedPackages(groups, settings, nowMillis)
            val repPkgs = FirewallPolicy.collectShizukuRepresentativePackages(groups, settings, nowMillis)
            val curChain3 = store.settings.value.appliedShizukuPackages

            val res = when (settings.backend) {
                FirewallBackend.ROOT -> {
                    val rootPlan = RootScheduleBuilder.buildWeeklySchedulePlan(
                        groups = groups,
                        settings = settings,
                        selfUid = context.applicationInfo.uid,
                        nowMillis = nowMillis
                    )
                    applyViaRoot(
                        store = store,
                        blockedUids = blockedUids,
                        selfUid = context.applicationInfo.uid,
                        selfPackage = context.packageName,
                        prevChain3Packages = curChain3,
                        nextChain3Packages = repPkgs,
                        rootSchedulePlan = rootPlan
                    )
                }
                FirewallBackend.SHIZUKU -> {
                    val shizukuPlan = RootScheduleBuilder.buildShizukuSchedulePlan(groups, settings, nowMillis)
                    applyViaShizuku(context, store, curChain3, repPkgs, shizukuPlan)
                }
                FirewallBackend.VPN -> applyViaVpn(context, blockedPkgs)
            }

            if (res.isSuccess) {
                lastAppliedBackend = settings.backend
                store.update(commit = true) { it.copy(lastScheduleSyncMillis = nowMillis) }
                _runtimeState.value = FirewallRuntimeState.Active(
                    backend = settings.backend,
                    blockedUidCount = blockedUids.size,
                    blockedPkgCount = blockedPkgs.size
                )
                FirewallScheduler.syncAlarm(context, store.settings.value, afterMillis = nowMillis)
                requestTileRefresh(context)
            } else {
                val raw = res.exceptionOrNull()?.message.orEmpty()
                val key = when (raw) {
                    "UNSUPPORTED_API" -> "err_shizuku_api"
                    "SHIZUKU_NOT_INSTALLED" -> "err_shizuku_not_installed"
                    "SHIZUKU_NOT_RUNNING" -> "err_shizuku_stopped"
                    "NEED_PERMISSION" -> "err_need_perm"
                    else -> "err_apply_failed"
                }
                _runtimeState.value = FirewallRuntimeState.Error(key, if (key == "err_apply_failed") raw else "")
                requestTileRefresh(context)
            }
            res
        }
    }

    fun isEffectivelyActive(settings: AppSettings): Boolean {
        return settings.firewallEnabled ||
            _runtimeState.value is FirewallRuntimeState.Active ||
            BlackholeVpnService.isRunning.value
    }

    fun notifyVpnStarted(context: Context, blockedPkgCount: Int) {
        val current = _runtimeState.value
        val uidCount = if (current is FirewallRuntimeState.Active && current.backend == FirewallBackend.VPN) {
            current.blockedUidCount
        } else {
            blockedPkgCount
        }
        lastAppliedBackend = FirewallBackend.VPN
        _runtimeState.value = FirewallRuntimeState.Active(FirewallBackend.VPN, uidCount, blockedPkgCount)
        requestTileRefresh(context)
    }

    fun notifyVpnStopped(context: Context) {
        val current = _runtimeState.value
        if (lastAppliedBackend == FirewallBackend.VPN ||
            (current is FirewallRuntimeState.Active && current.backend == FirewallBackend.VPN)
        ) {
            lastAppliedBackend = null
            _runtimeState.value = FirewallRuntimeState.Idle
        }
        requestTileRefresh(context)
    }

    suspend fun disableFirewall(context: Context, store: SettingsStore, settings: AppSettings) =
        withContext(Dispatchers.IO) {
            operationMutex.withLock {
                FirewallScheduler.cancel(context)
                val targets = LinkedHashSet<FirewallBackend>()
                lastAppliedBackend?.let { targets.add(it) }
                targets.add(settings.backend)
                if (FirewallBackend.ROOT !in targets && settings.appliedShizukuPackages.isNotEmpty()) {
                    targets.add(FirewallBackend.SHIZUKU)
                }

                for (backend in targets) {
                    if (backend != FirewallBackend.VPN) {
                        clearBackendOnly(context, store, backend, store.settings.value.appliedShizukuPackages)
                    }
                }
                // 无条件停掉本地 VPN，避免切换模式后仍有隧道残留
                BlackholeVpnService.stop(context)
                store.update(commit = true) { it.copy(lastScheduleSyncMillis = 0L) }
                lastAppliedBackend = null
                _runtimeState.value = FirewallRuntimeState.Idle
                requestTileRefresh(context)
            }
        }

    private suspend fun clearBackendOnly(
        context: Context,
        store: SettingsStore,
        backend: FirewallBackend,
        prevShizukuPkgs: Set<String>
    ) {
        when (backend) {
            FirewallBackend.ROOT -> {
                val res = runRootScript(FirewallScriptBuilder.buildRootClearScript(prevShizukuPkgs), "root clear")
                if (res.isSuccess) {
                    store.update(commit = true) { it.copy(appliedShizukuPackages = emptySet()) }
                }
            }
            FirewallBackend.SHIZUKU -> {
                val alive = try {
                    Shizuku.pingBinder()
                } catch (_: Throwable) {
                    false
                }
                if (!alive) {
                    awaitShizukuBinder(1500L)
                }
                if (prevShizukuPkgs.isNotEmpty() || checkShizukuState(context) == BackendReadyState.READY) {
                    val service = bindOrGetShizukuService(context)
                    if (service != null) {
                        try {
                            try {
                                service.stopScheduleDaemon(emptyArray())
                            } catch (_: Throwable) {
                            }
                            val cmds = FirewallScriptBuilder.buildShizukuClearCommands(prevShizukuPkgs)
                            service.runCommands(cmds.toTypedArray())
                            store.update(commit = true) { it.copy(appliedShizukuPackages = emptySet()) }
                        } catch (_: Throwable) {
                            boundService = null
                        }
                    }
                }
            }
            FirewallBackend.VPN -> {
                try {
                    BlackholeVpnService.stop(context)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun applyViaRoot(
        store: SettingsStore,
        blockedUids: Set<Int>,
        selfUid: Int,
        selfPackage: String,
        prevChain3Packages: Set<String>,
        nextChain3Packages: Set<String>,
        rootSchedulePlan: RootScheduleBuilder.RootSchedulePlan?
    ): Result<Unit> {
        val script = FirewallScriptBuilder.buildRootApplyScript(
            blockedUids = blockedUids,
            selfUid = selfUid,
            prevChain3Packages = prevChain3Packages,
            nextChain3Packages = nextChain3Packages,
            selfPackage = selfPackage,
            rootSchedulePlan = rootSchedulePlan
        )
        return runRootScript(script, "root apply").onSuccess { output ->
            if (output.contains("CHAIN3:OK")) {
                store.update(commit = true) { it.copy(appliedShizukuPackages = nextChain3Packages) }
            }
        }.map { }
    }

    private fun runRootScript(script: String, tag: String): Result<String> {
        val startMs = System.currentTimeMillis()
        return try {
            val proc = ProcessBuilder("su", "-c", "sh")
                .redirectErrorStream(true)
                .start()
            val outputBuf = StringBuilder()
            // 并发读取输出，避免输出超过 64 KB 管道缓冲导致阻塞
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
            }, "notonline-su-reader").apply {
                isDaemon = true
                start()
            }
            proc.outputStream.use { out ->
                out.write(script.toByteArray(Charsets.UTF_8))
                out.flush()
            }
            val finished = proc.waitFor(25L, TimeUnit.SECONDS)
            val elapsed = System.currentTimeMillis() - startMs
            if (!finished) {
                try {
                    proc.inputStream.close()
                } catch (_: Throwable) {
                }
                proc.destroyForcibly()
                Log.w("NotOnline", "$tag (${elapsed}ms): ROOT_TIMEOUT")
                return Result.failure(IllegalStateException("ROOT_TIMEOUT"))
            }
            readerThread.join(2_000L)
            val output = synchronized(outputBuf) { outputBuf.toString().trim() }
            Log.i("NotOnline", "$tag rc=${proc.exitValue()} (${elapsed}ms): $output")
            if (proc.exitValue() == 0 && output.contains("OK:")) {
                Result.success(output)
            } else {
                Result.failure(IllegalStateException(output.ifEmpty { "ROOT_FAILED" }))
            }
        } catch (e: Throwable) {
            val elapsed = System.currentTimeMillis() - startMs
            Log.w("NotOnline", "$tag (${elapsed}ms) exception: ${e.message}")
            Result.failure(e)
        }
    }

    private suspend fun applyViaShizuku(
        context: Context,
        store: SettingsStore,
        prevPackages: Set<String>,
        nextPackages: Set<String>,
        shizukuPlan: RootScheduleBuilder.ShizukuSchedulePlan?
    ): Result<Unit> {
        val startMs = System.currentTimeMillis()
        awaitShizukuBinder(2500L)
        val state = checkShizukuState(context)
        if (state != BackendReadyState.READY) {
            _status.value = BackendStatus(FirewallBackend.SHIZUKU, state)
            return Result.failure(
                IllegalStateException(if (state == BackendReadyState.SHIZUKU_UNSUPPORTED) "UNSUPPORTED_API" else state.name)
            )
        }
        val service = bindOrGetShizukuService(context)
            ?: return Result.failure(IllegalStateException("SHIZUKU_BIND_FAILED"))
        return try {
            if (!shizukuCapabilityOk) {
                val cap = service.checkCapability()
                if (cap != "OK") {
                    return Result.failure(IllegalStateException(cap))
                }
                shizukuCapabilityOk = true
            }
            val cmds = FirewallScriptBuilder.buildShizukuApplyCommands(prevPackages, nextPackages)
            val res = service.runCommands(cmds.toTypedArray())
            val elapsed = System.currentTimeMillis() - startMs
            Log.i("NotOnline", "shizuku apply count=${nextPackages.size} cmds=${cmds.size} (${elapsed}ms) res=$res")
            if (res == "OK") {
                store.update(commit = true) { it.copy(appliedShizukuPackages = nextPackages) }
                try {
                    val daemonRes = if (shizukuPlan != null) {
                        service.syncScheduleDaemon(
                            shizukuPlan.formatScheduleTab(),
                            shizukuPlan.initialStateId,
                            nextPackages.toTypedArray(),
                            shizukuPlan.formatStatePackagesCsv()
                        )
                    } else {
                        service.stopScheduleDaemon(nextPackages.toTypedArray())
                    }
                    Log.i("NotOnline", "shizuku daemon sync res=$daemonRes hasPlan=${shizukuPlan != null}")
                } catch (e: Throwable) {
                    Log.w("NotOnline", "shizuku daemon sync error: ${e.message}")
                }
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException(res))
            }
        } catch (e: Throwable) {
            boundService = null
            shizukuCapabilityOk = false
            Result.failure(e)
        }
    }

    private fun applyViaVpn(context: Context, blockedPackages: Set<String>): Result<Unit> {
        if (VpnService.prepare(context) != null) {
            _status.value = BackendStatus(FirewallBackend.VPN, BackendReadyState.NEED_PERMISSION)
            return Result.failure(IllegalStateException("NEED_PERMISSION"))
        }
        return try {
            BlackholeVpnService.start(context, blockedPackages)
            Log.i("NotOnline", "vpn apply count=${blockedPackages.size}")
            Result.success(Unit)
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    private suspend fun bindOrGetShizukuService(context: Context): IShizukuFirewallService? {
        boundService?.let { existing ->
            try {
                if (existing.asBinder().pingBinder()) {
                    return existing
                }
            } catch (_: Throwable) {
                boundService = null
            }
        }
        val deferred = CompletableDeferred<IShizukuFirewallService?>()
        pendingConnection = deferred
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                val iface = binder?.let { IShizukuFirewallService.Stub.asInterface(it) }
                boundService = iface
                pendingConnection?.complete(iface)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                boundService = null
                shizukuCapabilityOk = false
                pendingConnection?.complete(null)
            }
        }
        activeConnection = conn
        return try {
            Shizuku.bindUserService(buildArgs(context.applicationContext), conn)
            withTimeoutOrNull(3500L) { deferred.await() }
        } catch (_: Throwable) {
            null
        }
    }

    fun requestTileRefresh(context: Context) {
        try {
            TileService.requestListeningState(context, ComponentName(context, NotOnlineTileService::class.java))
        } catch (_: Throwable) {
        }
    }
}
