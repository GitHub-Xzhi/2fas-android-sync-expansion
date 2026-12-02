package com.twofasapp.syncxhook.hook

import android.app.Application
import android.content.Context
import android.util.Log
import com.twofasapp.data.cloud.googledrive.GoogleDrive
import com.twofasapp.data.services.BackupRepository
import com.twofasapp.data.services.domain.CloudBackupStatus
import com.twofasapp.data.services.domain.CloudSyncAccounts
import com.twofasapp.data.services.local.BackupLocalSource
import com.twofasapp.feature.syncx.data.CloudStoreFactory
import com.twofasapp.feature.syncx.data.RoutedGoogleDrive
import com.twofasapp.feature.syncx.data.SyncxConfig
import com.twofasapp.feature.syncx.data.createSyncxHttpClient
import com.twofasapp.syncxhook.HostState
import com.twofasapp.syncxhook.ui.SystemTimeProvider
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking

// 数据层 Hook 路由：把 SyncX 扩展同步装配进官方 2FAS 的备份数据层。
// 不使用 Koin：官方 dex 里 org.koin.dsl.ModuleDSLKt 与 org.koin.core.context.GlobalContext
// 都被 R8 移除，运行时反查会 ClassNotFoundException；改为在仓库实例构造后替换 googleDrive 字段。
object DataLayerHooks {

    private const val Tag = "SyncxHook"

    private const val BackupRepositoryImplClass = "com.twofasapp.data.services.BackupRepositoryImpl"
    private const val WipeGoogleDriveWorkClass = "com.twofasapp.data.services.remote.WipeGoogleDriveWork"
    private const val AppClass = "com.twofasapp.App"

    fun install(classLoader: ClassLoader) {
        installBackupRepositoryHooks(classLoader)
        installWipeGoogleDriveWorkHook(classLoader)
        installAppOnCreateHook(classLoader)
    }

    private fun installBackupRepositoryHooks(classLoader: ClassLoader) {
        val repositoryClass = runCatching {
            XposedHelpers.findClass(BackupRepositoryImplClass, classLoader)
        }.onFailure { Log.w(Tag, "BackupRepositoryImpl class lookup failed", it) }
            .getOrNull() ?: return

        // 各挂载点分别捕获失败，避免一个失配连带其它不生效。
        runCatching { installRouteGoogleDriveHook(repositoryClass) }
            .onFailure { Log.w(Tag, "route googleDrive hook failed", it) }

        runCatching { installSetCloudSyncActiveHook(repositoryClass) }
            .onFailure { Log.w(Tag, "setCloudSyncActive hook failed", it) }

        runCatching { installObserveCloudBackupStatusHook(repositoryClass) }
            .onFailure { Log.w(Tag, "observeCloudBackupStatus hook failed", it) }
    }

    // 仓库构造完成后，把 googleDrive 字段替换成 RoutedGoogleDrive：
    // Google Drive 保持原实现作为 fallback，WebDAV/S3 由扩展配置决定。
    private fun installRouteGoogleDriveHook(repositoryClass: Class<*>) {
        XposedBridge.hookAllConstructors(
            repositoryClass,
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    runCatching {
                        val repository = param.thisObject as? BackupRepository ?: return@runCatching
                        val fallback = XposedHelpers.getObjectField(param.thisObject, "googleDrive")
                            as? GoogleDrive
                            ?: return@runCatching
                        val local = XposedHelpers.getObjectField(param.thisObject, "local")
                            as? BackupLocalSource
                            ?: return@runCatching

                        // 实例先缓存；Koin Startup 早于 App.onCreate 时配置存储还没准备好，
                        // 先把原始对象挂起，等 HostState.init 补做路由。
                        HostState.backupRepository = repository
                        HostState.pendingRepository = param.thisObject
                        HostState.pendingGoogleDrive = fallback
                        HostState.pendingLocal = local

                        if (HostState.hookConfigStore != null) {
                            route(repository, fallback, local)
                        }
                    }.onFailure { Log.w(Tag, "route googleDrive failed", it) }
                }
            },
        )
    }

    // App.onCreate 之后补做路由：只装配一次，避免重复包装。
    fun routePendingRepository() {
        runCatching {
            if (HostState.routedGoogleDrive != null) {
                return@runCatching
            }
            val repository = HostState.pendingRepository as? BackupRepository ?: return@runCatching
            val fallback = HostState.pendingGoogleDrive ?: return@runCatching
            val local = HostState.pendingLocal ?: return@runCatching
            route(repository, fallback, local)
        }.onFailure { Log.w(Tag, "route pending repository failed", it) }
    }

    private fun route(repository: BackupRepository, fallback: GoogleDrive, local: BackupLocalSource) {
        val store = HostState.hookConfigStore ?: return
        val target = repository as Any

        val routed = RoutedGoogleDrive(
            configStore = store,
            backupLocalSource = local,
            storeFactory = CloudStoreFactory(
                httpClient = createSyncxHttpClient(),
                timeProvider = SystemTimeProvider(),
                io = Dispatchers.IO,
            ),
            timeProvider = SystemTimeProvider(),
            fallback = fallback,
        )

        XposedHelpers.setObjectField(target, "googleDrive", routed)

        HostState.backupRepository = repository
        HostState.routedGoogleDrive = routed
        Log.i(Tag, "RoutedGoogleDrive installed")
    }

    // setCloudSyncActive(String, Continuation)：
    // SyncX 启用时把官方 UI 传入的 Google 账号重写为扩展提供方的账号标签，
    // 调用成功后清理远端备份密钥（对齐变体：提供方切换后密码需要重新确认）。
    private fun installSetCloudSyncActiveHook(repositoryClass: Class<*>) {
        XposedBridge.hookAllMethods(
            repositoryClass,
            "setCloudSyncActive",
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (param.args.size != 2) {
                        return
                    }

                    val email = param.args[0] as? String ?: return
                    if (CloudSyncAccounts.isSyncx(email)) {
                        return
                    }

                    val config = currentConfig() ?: return
                    val primary = config.primaryProvider() ?: return

                    param.args[0] = config.accountLabel(primary)
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    if (param.args.size != 2) {
                        return
                    }

                    HostState.backupRepository = param.thisObject as? BackupRepository

                    val local = XposedHelpers.getObjectField(param.thisObject, "local")
                        as? BackupLocalSource
                        ?: return

                    runBlocking { local.deleteRemoteBackupKey() }
                }
            },
        )
    }

    // observeCloudBackupStatus()：SyncX 生效时把状态映射成"Google Drive 未开启"，
    // 避免官方备份页与同步设置页把扩展同步显示成 Google Drive 账号。
    private fun installObserveCloudBackupStatusHook(repositoryClass: Class<*>) {
        XposedBridge.hookAllMethods(
            repositoryClass,
            "observeCloudBackupStatus",
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (param.args.isNotEmpty()) {
                        return
                    }

                    // Koin Startup 可能在模块装载前就构造好仓库，构造函数 Hook 捕不到；
                    // 备份页订阅状态时一定会经过这里，用调用方实例补一份缓存。
                    val captured = param.thisObject as? BackupRepository
                    if (captured != null) {
                        HostState.backupRepository = captured
                        if (HostState.routedGoogleDrive == null) {
                            runCatching {
                                val fallback = XposedHelpers.getObjectField(param.thisObject, "googleDrive")
                                    as? GoogleDrive ?: return@runCatching
                                val local = XposedHelpers.getObjectField(param.thisObject, "local")
                                    as? BackupLocalSource ?: return@runCatching
                                route(captured, fallback, local)
                            }.onFailure { Log.w(Tag, "late route failed", it) }
                        }
                    }

                    @Suppress("UNCHECKED_CAST")
                    val original = param.result as? Flow<CloudBackupStatus> ?: return

                    param.result = original.mapBackupStatus()
                }
            },
        )
    }

    // WipeGoogleDriveWork 构造后：把 googleDrive$delegate 替换成路由实现，
    // 官方"删除云端备份"只删 Google Drive，扩展提供方的删除由 RoutedGoogleDrive.deleteBackupFiles 承担。
    private fun installWipeGoogleDriveWorkHook(classLoader: ClassLoader) {
        runCatching {
            val wipeClass = XposedHelpers.findClass(WipeGoogleDriveWorkClass, classLoader)

            val hook = object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    runCatching {
                        val real = HostState.routedGoogleDrive ?: return@runCatching

                        XposedHelpers.setObjectField(
                            param.thisObject,
                            "googleDrive\$delegate",
                            lazyOf(real),
                        )
                    }.onFailure { Log.w(Tag, "WipeGoogleDriveWork delegate replace failed", it) }
                }
            }

            // 构造函数参数为 (Context, WorkerParameters)，避免引入 work-runtime 依赖，按参数名匹配。
            wipeClass.declaredConstructors
                .filter { constructor ->
                    val types = constructor.parameterTypes
                    types.size == 2 &&
                        types[0] == Context::class.java &&
                        types[1].name.endsWith("WorkerParameters")
                }
                .forEach { constructor -> XposedBridge.hookMethod(constructor, hook) }
        }.onFailure { Log.w(Tag, "WipeGoogleDriveWork hook failed", it) }
    }

    // App.onCreate：捕获宿主 Application；Koin 启动完成后初始化配置存储并启动状态协调。
    private fun installAppOnCreateHook(classLoader: ClassLoader) {
        runCatching {
            val appClass = XposedHelpers.findClass(AppClass, classLoader)

            XposedHelpers.findAndHookMethod(appClass, "onCreate", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    (param.thisObject as? Application)?.let { HostState.init(it) }
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    HostState.startReconciler()
                }
            })
        }.onFailure { Log.w(Tag, "App.onCreate hook failed", it) }
    }

    private fun currentConfig(): SyncxConfig? {
        return HostState.hookConfigStore?.let { runBlocking { it.get() } }
    }

    // 扩展同步占用账号时隐藏 Google Drive 状态；非扩展账号原样透传。
    private fun Flow<CloudBackupStatus>.mapBackupStatus(): Flow<CloudBackupStatus> {
        return map { status ->
            if (CloudSyncAccounts.isSyncx(status.account)) {
                CloudBackupStatus(active = false)
            } else {
                status
            }
        }
    }
}
