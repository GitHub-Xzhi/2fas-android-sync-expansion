package com.twofasapp.syncxhook.hook

import android.util.Log
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composer
import androidx.compose.ui.Modifier
import com.twofasapp.syncxhook.HostState
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import java.lang.reflect.Method

// 备份页入口注入：Hook 官方 OptionHeader 组合函数，
// 在"本地备份"标题渲染前插入「其他同步方式」区块（对齐变体 BackupScreen 的注入位置）。
object UiEntryHook {

    private const val Tag = "SyncxHook"
    private const val OptionHeaderClass = "com.twofasapp.core.design.feature.settings.OptionHeaderKt"
    private const val BackupLocalHeaderRes = "backup__file_backup"

    private val backupLocalHeader by lazy {
        val context = HostState.appContext ?: return@lazy null
        val resId = context.resources.getIdentifier(BackupLocalHeaderRes, "string", "com.twofasapp")
        if (resId == 0) null else context.getString(resId)
    }

    fun install(classLoader: ClassLoader) {
        runCatching {
            val optionHeaderClass = XposedHelpers.findClass(OptionHeaderClass, classLoader)

            XposedHelpers.findAndHookMethod(
                optionHeaderClass,
                "OptionHeader",
                String::class.java,
                Modifier::class.java,
                PaddingValues::class.java,
                Composer::class.java,
                Integer.TYPE,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val text = param.args[0] as? String ?: return
                        val expected = backupLocalHeader ?: return
                        if (text != expected) {
                            return
                        }

                        val composer = param.args[3] as? Composer ?: return
                        val changed = param.args[4] as? Int ?: 0

                        // 在原调用前执行注入区块；注入区块内部的 OptionHeader 文本不同，不会递归命中。
                        invokeInjectedSection(composer, changed)
                    }
                },
            )
        }.onFailure { Log.w(Tag, "OptionHeader hook failed", it) }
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

    private val InjectedBackupSectionOwner = "com.twofasapp.syncxhook.hook.InjectedBackupSectionKt"
    private val InjectedBackupSectionOwnerClassLoader = UiEntryHook::class.java.classLoader

    @Volatile
    private var injectedSectionMethod: Method? = null
}
