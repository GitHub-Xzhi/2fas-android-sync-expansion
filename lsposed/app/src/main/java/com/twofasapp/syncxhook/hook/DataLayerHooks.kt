package com.twofasapp.syncxhook.hook

import android.app.Application
import android.util.Log
import com.twofasapp.syncxhook.HostState
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy

// 数据层 Hook：模块与宿主是两个 ClassLoader，不能把宿主对象 as 成模块里的
// com.twofasapp.* 桩类型。这里只捕获构造后的仓库 Any 实例，交给 HostRepositoryBridge
// 用宿主 ClassLoader 反射装配 googleDrive Proxy。
object DataLayerHooks {

    private const val Tag = "SyncxHook"
    private const val BackupRepositoryImplClass = "com.twofasapp.data.services.BackupRepositoryImpl"
    private const val AppClass = "com.twofasapp.App"
    private const val CloudBackupStatusClass = "com.twofasapp.data.services.domain.CloudBackupStatus"
    private const val CloudSyncStatusDefaultClass = "com.twofasapp.data.services.domain.CloudSyncStatus\$Default"
    private const val FlowClass = "kotlinx.coroutines.flow.Flow"
    private const val FlowCollectorClass = "kotlinx.coroutines.flow.FlowCollector"
    private const val WebDavPrefix = "WebDAV · "
    private const val S3Prefix = "S3 · "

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

        // 官方 Play 版的 BackupViewModel/BackupSettingsViewModel 没有 syncx 变体里的
        // CloudSyncAccounts.isSyncx 屏蔽逻辑。扩展同步把统一状态写成带前缀的账号后，
        // 这里在状态流出口把扩展状态映射成「未启用」，避免 Google Drive 页面
        // 把扩展的密码、账号和开关显示成自己的。
        installBackupStatusMask(repositoryClass, classLoader)
    }

    private fun installBackupStatusMask(repositoryClass: Class<*>, classLoader: ClassLoader) {
        runCatching {
            XposedBridge.hookAllMethods(
                repositoryClass,
                "observeCloudBackupStatus",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        param.result = maskBackupStatusFlow(param.result, classLoader)
                    }
                },
            )
        }.onFailure { Log.w(Tag, "mask observeCloudBackupStatus failed", it) }
    }

    private fun maskBackupStatusFlow(flow: Any?, loader: ClassLoader): Any? {
        if (flow == null) return null
        return runCatching {
            wrapFlow(flow, loader) { value ->
                val account = runCatching {
                    XposedHelpers.getObjectField(value, "account") as? String
                }.getOrNull()
                if (isSyncxAccount(account)) inactiveBackupStatus(loader) else value
            }
        }.onFailure { Log.w(Tag, "mask backup status flow failed", it) }
            .getOrDefault(flow)
    }

    private fun inactiveBackupStatus(loader: ClassLoader): Any {
        val clazz = Class.forName(CloudBackupStatusClass, false, loader)
        val constructor = clazz.declaredConstructors.firstOrNull {
            !it.isSynthetic && it.parameterCount == 4
        } ?: clazz.declaredConstructors.first { it.parameterCount == 4 }
        constructor.isAccessible = true
        return constructor.newInstance(false, null, 0L, null)
    }

    private fun isSyncxAccount(account: String?): Boolean {
        return account.orEmpty().startsWith(WebDavPrefix) || account.orEmpty().startsWith(S3Prefix)
    }

    // 用宿主 ClassLoader 里的 Flow / FlowCollector 生成代理，避免模块与宿主的
    // kotlinx.coroutines 类型不是同一个 Class 导致 ClassCastException。
    private fun wrapFlow(flow: Any, loader: ClassLoader, transform: (Any?) -> Any?): Any {
        val flowClass = Class.forName(FlowClass, false, loader)
        val collectorClass = Class.forName(FlowCollectorClass, false, loader)

        return Proxy.newProxyInstance(loader, arrayOf(flowClass), InvocationHandler { _, method, args ->
            if (method.name == "collect" && args?.size == 2) {
                val downstream = args[0]
                val continuation = args[1]
                val collector = Proxy.newProxyInstance(
                    loader,
                    arrayOf(collectorClass),
                    InvocationHandler { _, emitMethod, emitArgs ->
                        val value = emitArgs?.firstOrNull()
                        val masked = transform(value)
                        invokeSuspendMethod(downstream, emitMethod, masked, emitArgs?.getOrNull(1))
                    },
                )
                return@InvocationHandler invokeSuspendMethod(flow, method, collector, continuation)
            }
            invokeOriginal(flow, method, args)
        })
    }

    private fun invokeSuspendMethod(target: Any, method: java.lang.reflect.Method, vararg args: Any?): Any? {
        val targetMethod = target.javaClass.methods.firstOrNull {
            it.name == method.name && it.parameterCount == method.parameterCount
        } ?: return method.invoke(target, *args)
        return targetMethod.invoke(target, *args)
    }

    private fun invokeOriginal(target: Any, method: java.lang.reflect.Method, args: Array<out Any?>?): Any? {
        val targetMethod = target.javaClass.methods.firstOrNull {
            it.name == method.name && it.parameterCount == method.parameterCount
        } ?: method
        return targetMethod.invoke(target, *(args ?: emptyArray()))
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
