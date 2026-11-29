package com.twofasapp.syncxhook.hook

import android.app.Activity
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import com.twofasapp.syncxhook.HostState
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicInteger

// 备份页入口注入：Hook 官方 OptionHeader 组合函数，
// 命中「文件备份」标题时把扩展同步区块插入当前 Activity 的 View 树。
object UiEntryHook {

    private const val Tag = "SyncxHook"
    private const val OptionHeaderClass = "com.twofasapp.core.design.feature.settings.OptionHeaderKt"
    private const val BackupLocalHeaderRes = "backup__file_backup"
    private const val SectionTag = "syncx_section_view"

    fun install(classLoader: ClassLoader) {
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

                    Log.i(Tag, "backup header matched, attaching section")
                    insertSection()
                }
            },
        )

        Log.i(Tag, "OptionHeader hook installed, methods=${hooked.size}")
    }

    // 记录当前前台 Activity：备份页区块要插到它的 android.R.id.content 里。
    private fun installActivityHook(classLoader: ClassLoader) {
        XposedHelpers.findAndHookMethod(
            "android.app.Activity",
            classLoader,
            "onResume",
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val activity = param.thisObject as? Activity ?: return
                    HostState.currentActivity = WeakReference(activity)
                    hookActivityTouch(activity)
                }
            },
        )
        Log.i(Tag, "Activity.onResume hook installed")

        // 绝大多数页面不覆盖 dispatchTouchEvent，直接挂基类即可；
        // 少数覆盖的页面在 onResume 时再按实际类补挂。
        runCatching {
            XposedHelpers.findAndHookMethod(
                "android.app.Activity",
                classLoader,
                "dispatchTouchEvent",
                android.view.MotionEvent::class.java,
                touchCallback,
            )
            Log.i(Tag, "Activity.dispatchTouchEvent hooked")
        }.onFailure { Log.w(Tag, "Activity.dispatchTouchEvent hook failed", it) }
    }

    private val touchCallback = object : XC_MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            val activity = param.thisObject as? Activity ?: return
            val event = param.args.getOrNull(0) as? android.view.MotionEvent ?: return
            if (SectionTouchProxy.onTouch(activity, event)) {
                param.result = true
            }
        }
    }

    // Activity 的 dispatchTouchEvent 常被子类覆盖，因此对实际运行的 Activity 类单独挂钩。
    private fun hookActivityTouch(activity: Activity) {
        val activityClass = activity.javaClass
        if (!hookedActivityClasses.add(activityClass.name)) {
            return
        }

        runCatching {
            val hooked = XposedBridge.hookAllMethods(activityClass, "dispatchTouchEvent", touchCallback)
            Log.i(Tag, "dispatchTouchEvent hooked on ${activityClass.name}, methods=${hooked.size}")
        }.onFailure { Log.w(Tag, "dispatchTouchEvent hook failed on ${activityClass.name}", it) }
    }

    private fun insertSection() {
        val activity = HostState.currentActivity?.get()
        if (activity == null) {
            Log.w(Tag, "no current activity, skip")
            return
        }

        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        if (content == null) {
            Log.w(Tag, "content view not found, skip")
            return
        }

        // 组合阶段不能直接改 View 树，延后到下一帧；重复命中时靠 tag 去重。
        content.post {
            if (content.findViewWithTag<View>(SectionTag) != null) {
                return@post
            }

            val section = HostSectionView.build(
                context = activity,
                onWebDav = { HostConfigView.show(activity, HostConfigView.Provider.WebDav) },
                onS3 = { HostConfigView.show(activity, HostConfigView.Provider.S3) },
                onSettings = { HostConfigView.show(activity, HostConfigView.Provider.WebDav) },
            )
            section.tag = SectionTag

            val lp = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(activity, SectionTopMarginDp)
            }

            content.addView(section, lp)
            SectionTouchProxy.section = section
            Log.i(Tag, "section view attached")
        }
    }

    private fun toast(activity: Activity, message: String) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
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

    private fun dp(activity: Activity, value: Int): Int {
        val density = activity.resources.displayMetrics.density
        return (value * density).toInt()
    }

    private const val HostPackage = "com.twofasapp"
    private const val ProbeLimit = 8

    // 紧接在「导入 / 导出」下方，作为备份列表的自然延伸。
    private const val SectionTopMarginDp = 548

    private val probeCounter = AtomicInteger(0)
    private val hookedActivityClasses = java.util.Collections.synchronizedSet(HashSet<String>())

    @Volatile
    private var cachedBackupLocalHeader: String? = null
}
