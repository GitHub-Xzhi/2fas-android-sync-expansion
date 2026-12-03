package com.twofasapp.syncxhook

import android.app.Activity
import android.app.Application
import com.twofasapp.data.cloud.googledrive.GoogleDrive
import com.twofasapp.data.services.BackupRepository
import com.twofasapp.data.services.local.BackupLocalSource
import com.twofasapp.syncxhook.config.HookConfigStore
import com.twofasapp.syncxhook.hook.DataLayerHooks
import com.twofasapp.syncxhook.hook.HostCommandReceiver
import com.twofasapp.syncxhook.hook.HostReconciler
import com.twofasapp.syncxhook.hook.HostRepositoryBridge

// 宿主进程共享状态：由 App.onCreate / 仓库构造 Hook 初始化，数据层各 Hook 读取。
// 官方 dex 里没有 org.koin.core.context.GlobalContext（R8 移除），
// 因此一律缓存实例，不在运行时反查 Koin。
object HostState {
    @Volatile
    var appContext: Application? = null
        private set

    @Volatile
    var hookConfigStore: HookConfigStore? = null
        private set

    @Volatile
    var reconciler: HostReconciler? = null
        private set

    // 官方备份仓库实例（宿主 ClassLoader）。模块里的桩接口与宿主不是同一个 Class，
    // 所以这里只保存 Any，实际调用统一走 HostRepositoryBridge。
    @Volatile
    var backupRepositoryObject: Any? = null

    @Volatile
    var backupRepository: BackupRepository? = null

    // 与 SyncxBackupPasswordStore 一致：扩展同步的备份密码只保留在当前进程内，
    // 不写入宿主的 Google Drive 密码通道，进程结束后自动丢失。
    @Volatile
    var backupPassword: String? = null

    // Koin Startup 可能在 App.onCreate 之前就构造 BackupRepositoryImpl，
    // 此时配置存储还没初始化；先把实例和原始 googleDrive/local 存下来，
    // 等 HostState.init 后再由 DataLayerHooks 完成路由装配。
    @Volatile
    var pendingRepository: Any? = null

    @Volatile
    var pendingGoogleDrive: GoogleDrive? = null

    @Volatile
    var pendingLocal: BackupLocalSource? = null

    // 路由版 GoogleDrive：同时写入 Google Drive 与已启用的扩展提供方。
    @Volatile
    var routedGoogleDrive: GoogleDrive? = null

    // 当前前台的宿主 Activity：备份页区块要插到它的 View 树里。
    @Volatile
    var currentActivity: java.lang.ref.WeakReference<Activity>? = null

    @Volatile
    private var commandReceiver: HostCommandReceiver? = null

    // 兼容 Koin 在 Hook 装载前就构造仓库的情况：缓存拿不到时，
    // 从当前 Activity 的 ViewModelStore 里反查 BackupRepository（BackupViewModel 持有该实例）。
    fun resolveRepository(): BackupRepository? {
        backupRepository?.let { return it }

        val activity = currentActivity?.get() ?: return null
        val store = runCatching {
            activity.javaClass.getMethod("getViewModelStore").invoke(activity)
        }.getOrNull() ?: return null

        val map = store.javaClass.declaredFields
            .firstOrNull { Class.forName("java.util.Map").isAssignableFrom(it.type) }
            ?.apply { isAccessible = true }
            ?.get(store) as? Map<*, *>
            ?: return null

        for (value in map.values) {
            val found = findRepository(value, depth = 0)
            if (found != null) {
                backupRepository = found
                android.util.Log.i("SyncxHook", "BackupRepository resolved from ViewModelStore")
                return found
            }
        }
        return null
    }

    private fun findRepository(target: Any?, depth: Int): BackupRepository? {
        if (target == null || depth > 2) return null
        if (target is BackupRepository) return target

        var type: Class<*>? = target.javaClass
        while (type != null && type != Any::class.java) {
            for (field in type.declaredFields) {
                if (java.lang.reflect.Modifier.isStatic(field.modifiers)) continue
                runCatching {
                    field.isAccessible = true
                    val value = field.get(target) ?: return@runCatching
                    if (value is BackupRepository) return value
                    if (depth < 2) {
                        findRepository(value, depth + 1)?.let { return it }
                    }
                }
            }
            type = type.superclass
        }
        return null
    }

    fun init(context: Application) {
        if (hookConfigStore == null) {
            appContext = context
            val store = HookConfigStore(context)
            hookConfigStore = store
            reconciler = HostReconciler(store)
            // 仓库早于配置存储构造时，在这里补做 googleDrive 路由替换。
            HostRepositoryBridge.installIfReady()
        }
    }

    fun startReconciler() {
        reconciler?.start()
        registerCommandReceiver()
    }

    private fun registerCommandReceiver() {
        val context = appContext ?: return
        if (commandReceiver == null) {
            commandReceiver = HostCommandReceiver(context).also { it.register() }
        }
    }
}
