package com.twofasapp.syncxhook.hook

import android.app.Activity
import android.util.Log
import com.twofasapp.syncxhook.HostState
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicInteger

// 备份页入口注入：Hook 官方 OptionHeader 组合函数。
// 命中「文件备份」标题时，用宿主自己的 Composer 追加「其他同步方式」区块，
// 区块因此是备份列表里的真实内容：参与布局、随列表滚动、不覆盖任何官方条目。
object UiEntryHook {

    private const val Tag = "SyncxHook"
    private const val OptionHeaderClass = "com.twofasapp.core.design.feature.settings.OptionHeaderKt"
    private const val BackupLocalHeaderRes = "backup__file_backup"

    fun install(classLoader: ClassLoader) {
        HostComposeBridge.install(classLoader)

        runCatching { installOptionHeaderHook(classLoader) }
            .onFailure { Log.w(Tag, "OptionHeader hook failed", it) }

        runCatching { installActivityHook(classLoader) }
            .onFailure { Log.w(Tag, "Activity hook failed", it) }
    }

    private fun installOptionHeaderHook(classLoader: ClassLoader) {
        val optionHeaderClass = XposedHelpers.findClass(OptionHeaderClass, classLoader)

        val hooked = XposedBridge.hookAllMethods(
            optionHeaderClass,
            "OptionHeader",
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val probe = probeCounter.getAndIncrement()
                    if (probe < ProbeLimit) {
                        Log.i(Tag, "OptionHeader hit argc=${param.args.size} text=${param.args.getOrNull(0)}")
                    }

                    val text = param.args.getOrNull(0) as? String ?: return
                    val expected = backupLocalHeaderText() ?: return
                    if (text != expected) {
                        return
                    }

                    // OptionHeader(String, Modifier, PaddingValues, Composer, int, int)
                    // 第 4 个参数是宿主传入的 Composer，必须原样交给宿主的组合函数。
                    val composer = param.args.getOrNull(3) ?: return
                    if (!HostComposeBridge.isReady) {
                        Log.w(Tag, "compose bridge not ready, skip injection")
                        return
                    }

                    Log.i(Tag, "backup header matched, emit section")
                    HostComposeBridge.emitSection(composer)
                }
            },
        )

        Log.i(Tag, "OptionHeader hook installed, methods=${hooked.size}")
    }

    // 记录当前前台 Activity：注入行的点击回调要在它上面打开配置页。
    private fun installActivityHook(classLoader: ClassLoader) {
        XposedHelpers.findAndHookMethod(
            "android.app.Activity",
            classLoader,
            "onResume",
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val activity = param.thisObject as? Activity ?: return
                    HostState.currentActivity = WeakReference(activity)
                }
            },
        )

        Log.i(Tag, "Activity.onResume hook installed")
    }

    // 宿主文案只在 HostState 初始化后可用；取到值后缓存，避免重复查资源。
    private fun backupLocalHeaderText(): String? {
        cachedBackupLocalHeader?.let { return it }

        val context = HostState.appContext ?: currentApplication()
        if (context == null) {
            Log.w(Tag, "header text: context unavailable")
            return null
        }

        val resId = context.resources.getIdentifier(BackupLocalHeaderRes, "string", HostPackage)
        if (resId == 0) {
            Log.w(Tag, "header text: $BackupLocalHeaderRes not found")
            return null
        }

        val expected = context.getString(resId)
        Log.i(Tag, "header text resolved: $expected")
        return expected.also { cachedBackupLocalHeader = it }
    }

    // Xposed API 82 未导出 AndroidAppHelper，直接反射 ActivityThread。
    private fun currentApplication(): android.app.Application? {
        return runCatching {
            Class.forName("android.app.ActivityThread")
                .getMethod("currentApplication")
                .invoke(null) as? android.app.Application
        }.getOrNull()
    }

    private const val HostPackage = "com.twofasapp"
    private const val ProbeLimit = 8

    private val probeCounter = AtomicInteger(0)

    @Volatile
    private var cachedBackupLocalHeader: String? = null
}
