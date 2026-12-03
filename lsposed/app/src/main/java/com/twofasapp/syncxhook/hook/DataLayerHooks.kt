package com.twofasapp.syncxhook.hook

import android.app.Application
import android.util.Log
import com.twofasapp.syncxhook.HostState
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers

// 数据层 Hook：模块与宿主是两个 ClassLoader，不能把宿主对象 as 成模块里的
// com.twofasapp.* 桩类型。这里只捕获构造后的仓库 Any 实例，交给 HostRepositoryBridge
// 用宿主 ClassLoader 反射装配 googleDrive Proxy。
object DataLayerHooks {

    private const val Tag = "SyncxHook"
    private const val BackupRepositoryImplClass = "com.twofasapp.data.services.BackupRepositoryImpl"
    private const val AppClass = "com.twofasapp.App"

    fun install(classLoader: ClassLoader) {
        installBackupRepositoryHooks(classLoader)
        installAppOnCreateHook(classLoader)
    }

    private fun installBackupRepositoryHooks(classLoader: ClassLoader) {
        val repositoryClass = runCatching {
            XposedHelpers.findClass(BackupRepositoryImplClass, classLoader)
        }.onFailure { Log.w(Tag, "BackupRepositoryImpl class lookup failed", it) }
            .getOrNull() ?: return

        XposedBridge.hookAllConstructors(
            repositoryClass,
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    runCatching {
                        val drive = XposedHelpers.getObjectField(param.thisObject, "googleDrive")
                        val local = XposedHelpers.getObjectField(param.thisObject, "local")
                        HostRepositoryBridge.attach(param.thisObject, drive, local)
                        if (HostState.hookConfigStore != null) {
                            HostRepositoryBridge.installIfReady()
                        }
                    }.onFailure { Log.w(Tag, "capture repository failed", it) }
                }
            },
        )

        // Koin 可能在模块装载前就构造好仓库，备份页订阅状态时再兜底捕获一次。
        runCatching {
            XposedBridge.hookAllMethods(
                repositoryClass,
                "observeCloudBackupStatus",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (HostState.backupRepositoryObject != null) return
                        runCatching {
                            val drive = XposedHelpers.getObjectField(param.thisObject, "googleDrive")
                            val local = XposedHelpers.getObjectField(param.thisObject, "local")
                            HostRepositoryBridge.attach(param.thisObject, drive, local)
                            HostRepositoryBridge.installIfReady()
                        }.onFailure { Log.w(Tag, "late repository capture failed", it) }
                    }
                },
            )
        }.onFailure { Log.w(Tag, "observeCloudBackupStatus hook failed", it) }
    }

    private fun installAppOnCreateHook(classLoader: ClassLoader) {
        runCatching {
            val appClass = XposedHelpers.findClass(AppClass, classLoader)

            XposedHelpers.findAndHookMethod(appClass, "onCreate", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    (param.thisObject as? Application)?.let { HostState.init(it) }
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    HostState.startReconciler()
                    HostRepositoryBridge.installIfReady()
                }
            })
        }.onFailure { Log.w(Tag, "App.onCreate hook failed", it) }
    }
}
