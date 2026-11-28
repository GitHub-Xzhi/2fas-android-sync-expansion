package com.twofasapp.syncxhook

import android.app.Application
import com.twofasapp.syncxhook.config.HookConfigStore
import com.twofasapp.syncxhook.hook.HostCommandReceiver
import com.twofasapp.syncxhook.hook.HostReconciler

// 宿主进程共享状态：由 App.onCreate Hook 初始化，数据层各 Hook 读取。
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

    @Volatile
    private var commandReceiver: HostCommandReceiver? = null

    fun init(context: Application) {
        if (hookConfigStore == null) {
            appContext = context
            val store = HookConfigStore(context)
            hookConfigStore = store
            reconciler = HostReconciler(context, store)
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
