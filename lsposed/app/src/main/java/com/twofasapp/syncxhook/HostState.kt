package com.twofasapp.syncxhook

import android.app.Activity
import android.app.Application
import com.twofasapp.data.cloud.googledrive.GoogleDrive
import com.twofasapp.data.services.BackupRepository
import com.twofasapp.syncxhook.config.HookConfigStore
import com.twofasapp.syncxhook.hook.HostCommandReceiver
import com.twofasapp.syncxhook.hook.HostReconciler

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

    // 官方备份仓库实例：构造后由 DataLayerHooks 缓存，状态源与命令层直接调用。
    @Volatile
    var backupRepository: BackupRepository? = null

    // 路由版 GoogleDrive：同时写入 Google Drive 与已启用的扩展提供方。
    @Volatile
    var routedGoogleDrive: GoogleDrive? = null

    // 当前前台的宿主 Activity：备份页区块要插到它的 View 树里。
    @Volatile
    var currentActivity: java.lang.ref.WeakReference<Activity>? = null

    @Volatile
    private var commandReceiver: HostCommandReceiver? = null

    fun init(context: Application) {
        if (hookConfigStore == null) {
            appContext = context
            val store = HookConfigStore(context)
            hookConfigStore = store
            reconciler = HostReconciler(store)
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
