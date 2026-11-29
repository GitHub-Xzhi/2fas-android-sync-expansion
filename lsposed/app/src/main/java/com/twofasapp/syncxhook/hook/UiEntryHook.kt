package com.twofasapp.syncxhook.hook

import android.util.Log
import androidx.compose.runtime.Composer
import com.twofasapp.syncxhook.HostState
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicInteger

// 备份页入口注入：Hook 官方 OptionHeader 组合函数，
// 在"文件备份"标题渲染前插入「其他同步方式」区块（对齐变体 BackupScreen 的注入位置）。
object UiEntryHook {

    private const val Tag = "SyncxHook"
    private const val OptionHeaderClass = "com.twofasapp.core.design.feature.settings.OptionHeaderKt"
    private const val BackupLocalHeaderRes = "backup__file_backup"

    fun install(classLoader: ClassLoader) {
        runCatching {
            val optionHeaderClass = XposedHelpers.findClass(OptionHeaderClass, classLoader)

            // OptionHeader 的编译产物签名随默认参数变化：
            // 官方 6.1.0 为 (String, Modifier, PaddingValues, Composer, int, int)。
            // 这里按方法名挂载全部重载，参数在回调里按类型判断，避免签名漂移导致静默失配。
            val hooked = XposedBridge.hookAllMethods(
                optionHeaderClass,
                "OptionHeader",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val probe = probeCounter.getAndIncrement()
                        if (probe < ProbeLimit) {
                            Log.i(
                                Tag,
                                "OptionHeader hit argc=${param.args.size} text=${param.args.getOrNull(0)} " +
                                    "arg3=${param.args.getOrNull(3)?.javaClass?.simpleName}",
                            )
                        }

                        val text = param.args.getOrNull(0) as? String ?: return
                        val expected = backupLocalHeaderText() ?: return
                        if (text != expected) {
                            return
                        }

                        val composer = param.args.getOrNull(3) as? Composer ?: return
                        val changed = param.args.getOrNull(4) as? Int ?: 0

                        // 在原调用前执行注入区块；注入区块内部的文本来自内置文案，不会递归命中。
                        Log.i(Tag, "inject syncx section")
                        invokeInjectedSection(composer, changed)
                    }
                },
            )

            Log.i(Tag, "OptionHeader hook installed, methods=${hooked.size}")
        }.onFailure { Log.w(Tag, "OptionHeader hook failed", it) }
    }

    // 宿主文案只在 HostState 初始化后可用；首次求值可能早于 App.onCreate，
    // 因此不做 lazy 缓存，只在取到值时缓存，避免把 null 永久固定下来。
    private fun backupLocalHeaderText(): String? {
        cachedBackupLocalHeader?.let { return it }

        // OptionHeader 在组合阶段被调用时 Application 一定已创建；
        // handleLoadPackage 阶段 appContext 还为空，因此回退到 ActivityThread 的当前 Application。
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

    // @Composable 函数编译成 (Composer, Int) 普通方法；Hook 回调不是组合上下文，只能经反射调用。
    private fun invokeInjectedSection(composer: Composer, changed: Int) {
        runCatching {
            val method = injectedSectionMethod ?: run {
                val owner = Class.forName(
                    InjectedBackupSectionOwner,
                    true,
                    InjectedBackupSectionOwnerClassLoader,
                )
                owner.getDeclaredMethod("InjectedBackupSection", Composer::class.java, Integer.TYPE)
                    .apply { isAccessible = true }
                    .also { injectedSectionMethod = it }
            }

            method.invoke(null, composer, changed)
        }.onFailure { Log.w(Tag, "InjectedBackupSection invoke failed", it) }
    }

    private const val HostPackage = "com.twofasapp"
    private const val InjectedBackupSectionOwner = "com.twofasapp.syncxhook.hook.InjectedBackupSectionKt"
    private const val ProbeLimit = 12

    private val InjectedBackupSectionOwnerClassLoader = UiEntryHook::class.java.classLoader
    private val probeCounter = AtomicInteger(0)

    @Volatile
    private var cachedBackupLocalHeader: String? = null

    @Volatile
    private var injectedSectionMethod: Method? = null
}
