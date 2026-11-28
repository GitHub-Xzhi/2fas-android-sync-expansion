package com.twofasapp.syncxhook.hook

import android.app.Application
import android.content.Context
import android.util.Log
import com.twofasapp.data.cloud.googledrive.GoogleDrive
import com.twofasapp.data.services.domain.CloudBackupStatus
import com.twofasapp.data.services.domain.CloudSyncAccounts
import com.twofasapp.data.services.local.BackupLocalSource
import com.twofasapp.feature.syncx.data.SyncxConfig
import com.twofasapp.syncxhook.HostState
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.koin.core.context.GlobalContext
import org.koin.core.qualifier.named
import kotlin.coroutines.Continuation

// 数据层 Hook 路由：把 SyncX 扩展同步装配进官方 2FAS 的 DI 与备份数据层。
// 官方 Play 版 6.1.0 实测未混淆，所有挂载点按原类名/方法名匹配。
object DataLayerHooks {

    private const val Tag = "SyncxHook"

    private const val ModulesClass = "com.twofasapp.di.Modules"
    private const val CloudModuleClass = "com.twofasapp.data.cloud.di.CloudModule"
    private const val BackupRepositoryImplClass = "com.twofasapp.data.services.BackupRepositoryImpl"
    private const val WipeGoogleDriveWorkClass = "com.twofasapp.data.services.remote.WipeGoogleDriveWork"
    private const val AppClass = "com.twofasapp.App"

    fun install(classLoader: ClassLoader) {
        installModulesHook(classLoader)
        installCloudModuleHook(classLoader)
        installBackupRepositoryHooks(classLoader)
        installWipeGoogleDriveWorkHook(classLoader)
        installAppOnCreateHook(classLoader)
    }

    // Modules.provide()：在官方模块列表后追加 SyncX 模块。
    private fun installModulesHook(classLoader: ClassLoader) {
        runCatching {
            val modulesClass = XposedHelpers.findClass(ModulesClass, classLoader)

            XposedHelpers.findAndHookMethod(modulesClass, "provide", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    @Suppress("UNCHECKED_CAST")
                    val original = param.result as List<org.koin.core.module.Module>
                    param.result = original + HookKoinModules.syncxModules()
                }
            })
        }.onFailure { Log.w(Tag, "Modules.provide hook failed", it) }
    }

    // CloudModule.provide()：整体替换，把未限定的 GoogleDrive 绑定让给 RoutedGoogleDrive。
    private fun installCloudModuleHook(classLoader: ClassLoader) {
        runCatching {
            val cloudModuleClass = XposedHelpers.findClass(CloudModuleClass, classLoader)

            XposedHelpers.findAndHookMethod(cloudModuleClass, "provide", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    param.result = HookKoinModules.replacementCloudModules()
                }
            })
        }.onFailure { Log.w(Tag, "CloudModule.provide hook failed", it) }
    }

    private fun installBackupRepositoryHooks(classLoader: ClassLoader) {
        runCatching {
            val repositoryClass = XposedHelpers.findClass(BackupRepositoryImplClass, classLoader)

            installSetCloudSyncActiveHook(repositoryClass)
            installObserveCloudBackupStatusHook(repositoryClass)
        }.onFailure { Log.w(Tag, "BackupRepositoryImpl hooks failed", it) }
    }

    // setCloudSyncActive(String, Continuation)：
    // 1) SyncX 启用时，把官方 UI 传入的 Google 账号重写为扩展提供方的账号标签；
    // 2) 调用成功后清理远端备份密钥（对齐变体：提供方切换后密码需要重新确认）。
    private fun installSetCloudSyncActiveHook(repositoryClass: Class<*>) {
        XposedHelpers.findAndHookMethod(
            repositoryClass,
            "setCloudSyncActive",
            String::class.java,
            Continuation::class.java,
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val email = param.args[0] as String
                    if (CloudSyncAccounts.isSyncx(email)) {
                        return
                    }

                    val config = currentConfig() ?: return
                    val primary = config.primaryProvider() ?: return

                    param.args[0] = config.accountLabel(primary)
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    val local = XposedHelpers.getObjectField(param.thisObject, "local")
                        as? BackupLocalSource
                        ?: return

                    runBlocking { local.deleteRemoteBackupKey() }
                }
            },
        )
    }

    // observeCloudBackupStatus()：SyncX 生效时把状态映射成"Google Drive 未开启"，
    // 避免官方备份页与同步设置页把扩展同步显示成 Google Drive 账号（对齐变体 ViewModel 行为）。
    private fun installObserveCloudBackupStatusHook(repositoryClass: Class<*>) {
        XposedHelpers.findAndHookMethod(repositoryClass, "observeCloudBackupStatus", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                @Suppress("UNCHECKED_CAST")
                val original = param.result as Flow<CloudBackupStatus>

                param.result = original.mapBackupStatus()
            }
        })
    }

    // WipeGoogleDriveWork 构造后：把 googleDrive$delegate 替换成限定符绑定的真实实现，
    // 官方"删除云端备份"只删 Google Drive，扩展提供方的删除由 RoutedGoogleDrive.deleteBackupFiles 承担。
    private fun installWipeGoogleDriveWorkHook(classLoader: ClassLoader) {
        runCatching {
            val wipeClass = XposedHelpers.findClass(WipeGoogleDriveWorkClass, classLoader)

            val hook = object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    runCatching {
                        val koin = GlobalContext.getOrNull() ?: return
                        val real = koin.get<GoogleDrive>(named(HookKoinModules.SyncxGoogleDriveQualifier))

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

    // App.onCreate：捕获宿主 Application；Koin 启动完成后初始化配置桥接并启动状态协调。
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
