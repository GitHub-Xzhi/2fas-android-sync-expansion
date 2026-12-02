package com.twofasapp.syncxhook.hook

import android.util.Log
import com.twofasapp.syncxhook.R
import com.twofasapp.syncxhook.ui.SyncxText
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy

// 宿主 Compose 注入桥：直接调用官方自己的 OptionHeader / OptionEntry 组合函数，
// 让扩展同步区块成为备份列表里的真实内容（参与布局、随页面滚动），而不是叠在页面上的原生 View。
//
// 三个必须遵守的约束：
// 1) 类和方法的解析、以及 Composer 实例都必须来自宿主类加载器（模块自带的 Compose 运行时不是同一个 Class）；
// 2) 点击回调要委托给宿主的 kotlin.jvm.functions.Function0，模块打包的那份接口与宿主不是同一个 Class；
// 3) 除 title/subtitle/icon/onClick 外的可选参数一律通过 Compose 的 default 位掩码跳过，
//    避免依赖被 R8 重命名或裁剪的 Material3 / Foundation 组件类。
internal object HostComposeBridge {

    private const val Tag = "SyncxHook"

    private const val OptionHeaderKtClass = "com.twofasapp.core.design.feature.settings.OptionHeaderKt"
    private const val OptionEntryKtClass = "com.twofasapp.core.design.feature.settings.OptionEntryKt"
    private const val MdtIconsClass = "com.twofasapp.core.design.MdtIcons"
    private const val Function0Class = "kotlin.jvm.functions.Function0"
    private const val UnitClass = "kotlin.Unit"

    // OptionHeader(String, Modifier, PaddingValues, Composer, int changed, int defaultMask)
    // 只传 text，modifier 与 contentPadding 走默认值 → 掩码 0b0110。
    private const val HeaderDefaultMask = 0x6

    // OptionEntry 的 16 个参数：
    // 0 title · 1 modifier · 2 contentPadding · 3 subtitle · 4 subtitleAnnotated · 5 value
    // 6 icon · 7 externalIcon · 8 image · 9 iconTint · 10 titleColor · 11 subtitleColor
    // 12 external · 13 enabled · 14 onClick · 15 content
    // 显式传入 title/subtitle/icon/onClick，其余全部走默认：0b1011_1111_1011_0110。
    private const val EntryDefaultMask = 0xBFB6

    private var classLoader: ClassLoader? = null
    private var headerMethod: Method? = null
    private var entryMethod: Method? = null
    private var iconsInstance: Any? = null
    private var cloudUploadGetter: Method? = null
    private var settingsGetter: Method? = null
    private var function0Class: Class<*>? = null
    private var unitInstance: Any? = null

    fun install(loader: ClassLoader) {
        classLoader = loader

        runCatching {
            val headerClass = Class.forName(OptionHeaderKtClass, false, loader)
            headerMethod = headerClass.declaredMethods
                .firstOrNull { it.name == "OptionHeader" && it.parameterCount == 6 }

            val entryClass = Class.forName(OptionEntryKtClass, false, loader)
            entryMethod = entryClass.declaredMethods
                .firstOrNull { it.name == "OptionEntry-vHF1ZBI" && it.parameterCount == 20 }
                ?: entryClass.declaredMethods
                    .firstOrNull { it.name.startsWith("OptionEntry") && it.parameterCount == 20 }

            val iconsClass = Class.forName(MdtIconsClass, false, loader)
            iconsInstance = iconsClass.getField("INSTANCE").get(null)
            cloudUploadGetter = iconsClass.declaredMethods.firstOrNull { it.name == "getCloudUpload" }
            settingsGetter = iconsClass.declaredMethods.firstOrNull { it.name == "getSettings" }

            function0Class = Class.forName(Function0Class, false, loader)
            // Kotlin 2.x 的 stdlib 不再给 kotlin.Unit 保留 INSTANCE 字段，取不到就返回 null 即可，
            // 宿主调用 onClick.invoke() 只当语句使用，不校验返回值。
            unitInstance = runCatching {
                Class.forName(UnitClass, false, loader).getField("INSTANCE").get(null)
            }.getOrNull()
        }.onFailure { Log.w(Tag, "compose bridge resolve failed", it) }

        Log.i(
            Tag,
            "compose bridge ready header=${headerMethod != null} entry=${entryMethod != null} " +
                "icons=${iconsInstance != null} click=${function0Class != null}",
        )
    }

    val isReady: Boolean
        get() = headerMethod != null && entryMethod != null && classLoader != null

    // 在宿主组合里追加「其他同步方式」区块；composer 必须取自宿主方法的参数。
    fun emitSection(composer: Any): Boolean {
        val header = headerMethod ?: return false
        val entry = entryMethod ?: return false
        val text = SyncxText.forHost()

        return runCatching {
            header.invoke(
                null,
                text.get(R.string.syncx_entry_header),
                null,
                null,
                composer,
                0,
                HeaderDefaultMask,
            )

            emitEntry(
                entry = entry,
                title = text.get(R.string.syncx_entry_webdav_title),
                subtitle = text.get(R.string.syncx_backup_entry_subtitle),
                icon = icon(cloudUploadGetter, composer),
                composer = composer,
                onClick = { HostConfigView.showFor(HostConfigView.Provider.WebDav) },
            )

            emitEntry(
                entry = entry,
                title = text.get(R.string.syncx_entry_s3_title),
                subtitle = text.get(R.string.syncx_backup_entry_subtitle),
                icon = icon(cloudUploadGetter, composer),
                composer = composer,
                onClick = { HostConfigView.showFor(HostConfigView.Provider.S3) },
            )

            emitEntry(
                entry = entry,
                title = text.get(R.string.syncx_settings_title),
                subtitle = null,
                icon = icon(settingsGetter, composer),
                composer = composer,
                onClick = { HostConfigView.showFor(HostConfigView.Provider.Settings) },
            )

            true
        }.getOrElse {
            Log.w(Tag, "emit section failed", it)
            false
        }
    }

    private fun emitEntry(
        entry: Method,
        title: String,
        subtitle: String?,
        icon: Any?,
        composer: Any,
        onClick: () -> Unit,
    ) {
        var mask = EntryDefaultMask
        if (subtitle == null) {
            mask = mask or (1 shl 3)
        }
        if (icon == null) {
            mask = mask or (1 shl 6)
        }

        val click = clickProxy(onClick)
        if (click == null) {
            mask = mask or (1 shl 14)
        }

        runCatching {
            entry.invoke(
                null,
                title,
                null,
                null,
                subtitle,
                null,
                null,
                icon,
                null,
                null,
                null,
                0L,
                0L,
                false,
                true,
                click,
                null,
                composer,
                0,
                0,
                mask,
            )
        }.onFailure { Log.w(Tag, "emit entry failed: $title", it) }
    }

    // 图标 getter 是 @Composable，需要同一个 Composer；失败时降级为无图标。
    private fun icon(getter: Method?, composer: Any): Any? {
        val instance = iconsInstance ?: return null
        val method = getter ?: return null

        return runCatching { method.invoke(instance, composer, 0) }
            .onFailure { Log.w(Tag, "icon ${method.name} failed", it) }
            .getOrNull()
    }

    // 宿主只看得到自己类加载器里的 kotlin.jvm.functions.Function0，
    // 因此用宿主的接口类做动态代理，而不是直接传模块里的 lambda。
    private fun clickProxy(action: () -> Unit): Any? {
        val iface = function0Class ?: return null
        val loader = classLoader ?: return null
        val unit = unitInstance

        return runCatching {
            Proxy.newProxyInstance(
                loader,
                arrayOf(iface),
                InvocationHandler { proxy, method, args ->
                    when (method.name) {
                        "invoke" -> {
                            runCatching { action() }
                            unit
                        }

                        "toString" -> "SyncxOnClick"
                        "hashCode" -> System.identityHashCode(proxy)
                        "equals" -> proxy === args?.getOrNull(0)
                        else -> null
                    }
                },
            )
        }.getOrElse {
            Log.w(Tag, "click proxy failed", it)
            null
        }
    }
}
