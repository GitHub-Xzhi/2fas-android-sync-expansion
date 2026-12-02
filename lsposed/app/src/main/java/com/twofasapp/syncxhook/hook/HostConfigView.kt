package com.twofasapp.syncxhook.hook

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.method.PasswordTransformationMethod
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.twofasapp.common.time.TimeProvider
import com.twofasapp.feature.syncx.data.CloudStoreError
import com.twofasapp.feature.syncx.data.CloudStoreFactory
import com.twofasapp.feature.syncx.data.CloudTestResult
import com.twofasapp.feature.syncx.data.S3Config
import com.twofasapp.feature.syncx.data.SyncxBackupFileName
import com.twofasapp.feature.syncx.data.SyncxConfig
import com.twofasapp.feature.syncx.data.SyncxProvider
import com.twofasapp.feature.syncx.data.SyncxValidator
import com.twofasapp.feature.syncx.data.WebDavConfig
import com.twofasapp.syncxhook.HostState
import com.twofasapp.syncxhook.config.HookConfigStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.util.concurrent.TimeUnit

// 官方 App 进程内的扩展同步界面。
// 数值全部取自 syncx 变体与 core/designsystem 源码：
// 列表页 64dp TopAppBar（20sp/500 标题）、红色 14sp/500 分区标题、56dp 行（24dp 图标 + 16dp 间距 + 16sp/500 标题 + 14sp 副标题）、
// 46dp 胶囊按钮（1dp #767680 描边，14sp/500 文案），页面底色 #F4F4F4；
// 配置页按 BaseDialog 实现：24dp 圆角、24dp 内边距、20sp/600 标题、表单 heightIn(420..560)、
// OutlinedTextField（8dp 圆角、outlineVariant 边框、浮动标签）、OptionSwitch 开关行、右下 40dp Text 按钮。
internal object HostConfigView {

    enum class Provider { WebDav, S3, Settings }

    fun show(activity: Activity, provider: Provider) {
        when (provider) {
            Provider.WebDav -> ProviderPage(activity, SyncxProvider.WEBDAV).show()
            Provider.S3 -> ProviderPage(activity, SyncxProvider.S3).show()
            Provider.Settings -> SettingsPage(activity).show()
        }
    }

    // 注入行的点击回调入口：从当前宿主 Activity 打开对应页面。
    fun showFor(provider: Provider) {
        val activity = HostState.currentActivity?.get() ?: return
        activity.runOnUiThread { show(activity, provider) }
    }

    // 配置存储：宿主自己的 files 目录，注入界面直接读写。
    private fun configStore(activity: Activity): HookConfigStore =
        HostState.hookConfigStore ?: HookConfigStore(activity.applicationContext)

    // ---------- WebDAV / S3 同步页（对应 SyncxSettingsScreen） ----------

    private class ProviderPage(
        private val activity: Activity,
        private val provider: SyncxProvider,
    ) {
        private val store = configStore(activity)
        private var config: SyncxConfig = store.refresh()

        private val page = Page(
            activity = activity,
            title = if (provider == SyncxProvider.WEBDAV) "WebDAV 同步" else "S3 同步",
        )

        fun show() {
            render()
            page.attach()
        }

        private fun render() {
            page.reset()

            val headerText = if (provider == SyncxProvider.WEBDAV) "WebDAV 设置" else "S3 设置"
            val subtitle = if (provider == SyncxProvider.WEBDAV) {
                config.webDav.serverUrl.takeIf { it.isNotBlank() }
            } else {
                config.s3.endpoint.takeIf { it.isNotBlank() }
            }

            // 首个分区标题用 First 内边距（上 12dp）。
            page.header(text = headerText, first = true)
            page.entry(
                icon = SyncxDrawables.Kind.CloudUpload,
                title = headerText,
                subtitle = subtitle,
                onClick = { openEditor() },
            )

            page.header(text = "状态")
            page.status(
                active = config.isEnabled(if (provider == SyncxProvider.WEBDAV) SyncxProvider.WEBDAV else SyncxProvider.S3),
                lastSyncMillis = if (provider == SyncxProvider.WEBDAV) {
                    config.webDavLastSyncMillis
                } else {
                    config.s3LastSyncMillis
                },
                remote = remoteLabel(),
            )

            page.actions(
                active = config.isEnabled(provider),
                onBackupNow = {
                    HostCommands.syncNow(null)
                    toast("已触发备份")
                },
                onSyncNow = {
                    HostCommands.syncNow(null)
                    toast("已触发同步")
                },
                onCloudFiles = { toast("云端文件管理暂未实现") },
                onEnable = { setEnabled(true) },
                onDisable = { setEnabled(false) },
            )

            page.textBlock("凭据仅在本机加密保存；备份数据会在离开设备前由 2FAS 加密。")
        }

        private fun setEnabled(enabled: Boolean) {
            config = config.withEnabled(provider, enabled)
            runCatching { runBlocking { store.save(config) } }
                .onFailure { toast("保存失败：${it.message}") }
                .onSuccess {
                    toast(if (enabled) "已启用同步" else "已停用同步")
                    render()
                }
        }

        // 远程位置文案：与 syncx 一致，协议名 + 主机/路径 + 目录 + 备份文件名。
        private fun remoteLabel(): String {
            val path = if (provider == SyncxProvider.WEBDAV) {
                val host = config.webDav.serverUrl
                    .trim()
                    .removePrefix("https://")
                    .removePrefix("http://")
                    .trimEnd('/')
                listOf(host, config.webDav.directory.trim('/'), SyncxBackupFileName)
                    .filter { it.isNotBlank() }
                    .joinToString("/")
            } else {
                val host = config.s3.endpoint
                    .trim()
                    .removePrefix("https://")
                    .removePrefix("http://")
                    .trimEnd('/')
                listOf(host, config.s3.prefix.trim('/'), SyncxBackupFileName)
                    .filter { it.isNotBlank() }
                    .joinToString("/")
            }
            val name = if (provider == SyncxProvider.WEBDAV) "WebDAV" else "S3"
            return "远程位置： $name · $path"
        }

        private fun openEditor() {
            ConfigDialog(activity, provider, config) { updated ->
                config = updated
                runCatching { runBlocking { store.save(updated) } }
                    .onSuccess {
                        toast("已保存")
                        render()
                    }
                    .onFailure { toast("保存失败：${it.message}") }
            }.show()
        }

        private fun toast(message: String) {
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- 同步设置页（对应 SyncxBackupSettingsScreen） ----------

    private class SettingsPage(private val activity: Activity) {
        private val store = configStore(activity)
        private val config: SyncxConfig = store.refresh()
        private val page = Page(activity, title = "同步设置")

        fun show() {
            page.entry(
                icon = SyncxDrawables.Kind.LockOpen,
                title = "删除密码",
                subtitle = "删除备份文件的密码。",
                onClick = { Toast.makeText(activity, "暂未实现", Toast.LENGTH_SHORT).show() },
            )

            page.header(text = "信息", first = true)
            page.table(
                rows = listOf(
                    Triple("WebDAV", config.webDavEnabled, config.webDavLastSyncMillis),
                    Triple("S3", config.s3Enabled, config.s3LastSyncMillis),
                ),
            )

            page.attach()
        }
    }

    // ---------- 配置弹窗（对应 SyncxSettingsScreen.kt 的 ConfigurationDialog / BaseDialog） ----------

    private class ConfigDialog(
        private val activity: Activity,
        private val provider: SyncxProvider,
        private val config: SyncxConfig,
        private val onSave: (SyncxConfig) -> Unit,
    ) {
        private var webDav: WebDavConfig = config.webDav
        private var s3: S3Config = config.s3

        private val dialog = Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar)
        private val contentColumn = LinearLayout(activity)
        private val form = LinearLayout(activity)

        private var urlField: OutlinedField? = null
        private var userField: OutlinedField? = null
        private var passwordField: OutlinedField? = null
        private var directoryField: OutlinedField? = null

        private var endpointField: OutlinedField? = null
        private var regionField: OutlinedField? = null
        private var bucketField: OutlinedField? = null
        private var prefixField: OutlinedField? = null
        private var accessKeyField: OutlinedField? = null
        private var secretKeyField: OutlinedField? = null
        private var sessionTokenField: OutlinedField? = null

        private var httpsSwitch: SwitchToggle? = null
        private var pathStyleSwitch: SwitchToggle? = null

        private var cancelButton: DialogTextButton? = null
        private var testButton: DialogTextButton? = null
        private var saveButton: DialogTextButton? = null
        private var resultRow: LinearLayout? = null
        private var resultIcon: ImageView? = null
        private var resultText: TextView? = null

        private val timeProvider = object : TimeProvider {
            override fun systemCurrentTime(): Long = System.currentTimeMillis()
            override fun systemElapsedTime(): Long = SystemClock.elapsedRealtime()
            override fun realCurrentTime(): Long = System.currentTimeMillis()
        }

        fun show() {
            buildContent()
            buildCard()
            dialog.show()
        }

        // BaseDialog：surfaceContainerLow 24dp 圆角，Column padding(top=24, bottom=24)，标题 20sp/600、padding(24, bottom=16)。
        private fun buildContent() {
            contentColumn.orientation = LinearLayout.VERTICAL
            contentColumn.clipChildren = false
            contentColumn.clipToPadding = false

            form.orientation = LinearLayout.VERTICAL
            form.setPadding(dp(16), 0, dp(16), 0)
            form.clipChildren = false
            form.clipToPadding = false

            if (provider == SyncxProvider.WEBDAV) {
                urlField = addField(
                    label = "服务器地址",
                    value = webDav.serverUrl,
                    placeholder = "https://dav.example.com/remote.php/dav/files/user",
                )
                gap(12)
                userField = addField("用户名", webDav.username)
                gap(12)
                passwordField = addField("密码 / 应用密码", webDav.password, secret = true)
                gap(12)
                directoryField = addField("远程目录", webDav.directory)
                gap(8)
                note("请填写目录地址，而不是备份文件地址。")

                contentColumn.addView(form, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

                httpsSwitch = addOptionSwitch(
                    icon = SyncxDrawables.Kind.Security,
                    title = "使用 HTTPS",
                    subtitle = "关闭后允许 HTTP 端点。仅请在可信网络中使用。",
                    checked = webDav.useHttps,
                    onChange = { webDav = webDav.copy(useHttps = it) },
                )

                textBlock("地址未填写 http:// 或 https:// 时，会按此开关自动补全。")
            } else {
                endpointField = addField(
                    label = "服务端点",
                    value = s3.endpoint,
                    placeholder = "https://s3.us-east-1.amazonaws.com",
                )
                gap(8)
                note("请填写不包含存储桶名称的服务端点。")
                gap(12)

                regionField = addField("区域", s3.region, placeholder = "us-east-1 / auto")
                gap(8)
                note("Cloudflare R2 请填写 auto。")
                gap(12)

                bucketField = addField("存储桶", s3.bucket)
                gap(12)
                prefixField = addField("路径前缀", s3.prefix)
                gap(12)
                accessKeyField = addField("Access Key", s3.accessKey)
                gap(12)
                secretKeyField = addField("Secret Key", s3.secretKey, secret = true)
                gap(12)
                sessionTokenField = addField("会话令牌（可选）", s3.sessionToken, secret = true)

                contentColumn.addView(form, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

                httpsSwitch = addOptionSwitch(
                    icon = SyncxDrawables.Kind.Security,
                    title = "使用 HTTPS",
                    subtitle = "关闭后允许 HTTP 端点。仅请在可信网络中使用。",
                    checked = s3.useHttps,
                    onChange = { s3 = s3.copy(useHttps = it) },
                )
                pathStyleSwitch = addOptionSwitch(
                    icon = SyncxDrawables.Kind.Gear,
                    title = "路径式访问",
                    subtitle = "MinIO、R2 及多数自建服务需要开启。",
                    checked = s3.pathStyle,
                    onChange = { s3 = s3.copy(pathStyle = it) },
                )
            }
        }

        // 弹窗骨架：全屏透明窗口 + 居中圆角卡片；卡片内 标题 / 可滚动内容 / 右下按钮。
        private fun buildCard() {
            val root = FrameLayout(activity).apply {
                setBackgroundColor(Color.TRANSPARENT)
                setOnClickListener { dismiss() }
            }

            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    cornerRadius = dp(24).toFloat()
                    setColor(SurfaceContainerLow)
                }
                elevation = dp(8).toFloat()
                isClickable = true
                clipChildren = false
                setPadding(0, dp(24), 0, dp(24))
            }

            card.addView(
                TextView(activity).apply {
                    text = if (provider == SyncxProvider.WEBDAV) "WebDAV 设置" else "S3 设置"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                    setTextColor(OnSurface)
                    typeface = SemiBold
                    includeFontPadding = false
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(24), 0, dp(24), dp(16))
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)),
            )

            // 内容区 heightIn(min = 420, max = 560)，内部再滚动；按钮行高 56dp（40dp 按钮 + 上下 8dp）。
            val metrics = activity.resources.displayMetrics
            val available = metrics.heightPixels - dp(48) - dp(36) - dp(48) - dp(24)
            val contentHeight = minOf(dp(560), available).coerceAtLeast(dp(360))

            val body = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
            }

            val scroll = ScrollView(activity).apply {
                isFillViewport = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                addView(
                    contentColumn,
                    ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
            }
            body.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

            val testResultRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(4), dp(16), dp(4))
                visibility = View.GONE
            }
            resultIcon = ImageView(activity).apply {
                scaleType = ImageView.ScaleType.CENTER_INSIDE
            }
            testResultRow.addView(resultIcon, LinearLayout.LayoutParams(dp(16), dp(16)))
            testResultRow.addView(View(activity), LinearLayout.LayoutParams(dp(8), dp(1)))
            resultText = TextView(activity).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                includeFontPadding = false
                letterSpacing = 0.0179f
            }
            testResultRow.addView(resultText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            body.addView(testResultRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            resultRow = testResultRow

            val actions = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL or Gravity.END
                setPadding(dp(16), dp(8), dp(16), dp(8))
            }

            cancelButton = DialogTextButton(activity, "取消") { dismiss() }
            testButton = DialogTextButton(activity, "测试连接") { testConnection() }
            saveButton = DialogTextButton(activity, "保存") { save() }

            actions.addView(cancelButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)))
            actions.addView(testButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)))
            actions.addView(saveButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)))

            body.addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)))
            card.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, contentHeight))

            // Compose Dialog 走平台默认宽度：手机 320dp，宽屏最高 560dp。
            val cardWidth = if (metrics.widthPixels < dp(600)) {
                dp(320)
            } else {
                minOf(dp(560), metrics.widthPixels - dp(48))
            }

            root.addView(
                card,
                FrameLayout.LayoutParams(
                    cardWidth,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER,
                ),
            )

            dialog.setContentView(root)
            dialog.setCanceledOnTouchOutside(false)
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0.32f)
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
        }

        private fun dismiss() {
            runCatching { dialog.dismiss() }
        }

        // TextField：fillMaxWidth、singleLine、labelText、RoundedShape8、unfocusedIndicatorColor=outlineVariant。
        private fun addField(
            label: String,
            value: String,
            placeholder: String? = null,
            secret: Boolean = false,
        ): OutlinedField {
            val field = OutlinedField(activity, label, value, placeholder, secret)
            form.addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)))
            return field
        }

        private fun gap(height: Int) {
            form.addView(View(activity), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(height)))
        }

        // WebDavForm / S3Form 里的说明文字：xs 13sp/16，onSurfaceVariant，无额外内边距。
        private fun note(text: String) {
            form.addView(
                TextView(activity).apply {
                    this.text = text
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(OnSurfaceVariant)
                    includeFontPadding = false
                    setLineSpacing((dp(16) - dp(13)).toFloat(), 1f)
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }

        // TextBlock：xs 13sp/16，onSurfaceVariant，padding(horizontal = 16, vertical = 8)。
        private fun textBlock(text: String) {
            contentColumn.addView(
                TextView(activity).apply {
                    this.text = text
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(OnSurfaceVariant)
                    includeFontPadding = false
                    setLineSpacing((dp(16) - dp(13)).toFloat(), 1f)
                    setPadding(dp(16), dp(8), dp(16), dp(8))
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }

        // OptionSwitch：OptionEntry 行（heightIn 56、padding 16/14、24dp 图标 + 16dp 间距、titleMedium/bodyMedium），
        // 末尾 8dp 后接 Switch（52dp x 32dp）。
        private fun addOptionSwitch(
            icon: SyncxDrawables.Kind,
            title: String,
            subtitle: String,
            checked: Boolean,
            onChange: (Boolean) -> Unit,
        ): SwitchToggle {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                setPadding(dp(16), dp(14), dp(16), dp(14))
            }

            row.addView(
                ImageView(activity).apply {
                    setImageDrawable(BitmapDrawable(resources, SyncxDrawables.create(icon, Primary, dp(24))))
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                },
                LinearLayout.LayoutParams(dp(24), dp(24)),
            )
            row.addView(View(activity), LinearLayout.LayoutParams(dp(16), dp(1)))

            val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            column.addView(
                TextView(activity).apply {
                    text = title
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                    setTextColor(OnSurface)
                    typeface = Medium
                    includeFontPadding = false
                    letterSpacing = 0.01f
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            column.addView(
                TextView(activity).apply {
                    this.text = subtitle
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTextColor(OnSurfaceVariant)
                    includeFontPadding = false
                    letterSpacing = 0.0179f
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            row.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            row.addView(View(activity), LinearLayout.LayoutParams(dp(8), dp(1)))

            val toggle = SwitchToggle(activity).apply {
                setChecked(checked, animate = false)
                onToggle = onChange
            }
            row.addView(toggle, LinearLayout.LayoutParams(dp(52), dp(32)))

            contentColumn.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return toggle
        }

        // ConfigurationDialog：busy = testing || actionInProgress，
        // 取消 = !busy，测试连接 = !busy || testing（loading 中不可点），保存 = !busy || saving。
        private fun updateActionsState(testing: Boolean = false, saving: Boolean = false) {
            val busy = testing || saving
            cancelButton?.setEnabledState(!busy)
            testButton?.setEnabledState(!busy || testing)
            saveButton?.setEnabledState(!busy || saving)
            testButton?.setLoading(testing)
            saveButton?.setLoading(saving)
        }

        // testResult 行：成功 Check 16dp + onSurfaceVariant，失败 Error 16dp + error 色，文案 14sp。
        private fun showTestResult(success: Boolean, message: String) {
            val iconColor = if (success) OnSurfaceVariant else ErrorColor
            resultIcon?.setImageDrawable(
                BitmapDrawable(
                    activity.resources,
                    SyncxDrawables.create(
                        if (success) SyncxDrawables.Kind.Check else SyncxDrawables.Kind.Error,
                        iconColor,
                        dp(16),
                    ),
                ),
            )
            resultText?.apply {
                text = message
                setTextColor(if (success) OnSurface else ErrorColor)
            }
            resultRow?.visibility = View.VISIBLE
        }

        private fun hideTestResult() {
            resultRow?.visibility = View.GONE
        }

        private fun describeError(error: CloudStoreError?): String = when (error) {
            CloudStoreError.AuthFailure -> "身份验证失败，请检查凭据。"
            CloudStoreError.NotFound -> "未找到远程路径或存储桶。"
            CloudStoreError.NetworkUnavailable -> "网络不可用，请检查端点和网络连接。"
            CloudStoreError.HttpApiFailure -> "服务器返回错误。"
            CloudStoreError.Configuration -> "配置不完整或无效。"
            CloudStoreError.Unknown, null -> "未知错误。"
        }

        private fun currentWebDav(): WebDavConfig = webDav.copy(
            serverUrl = urlField?.edit?.text?.toString()?.trim().orEmpty(),
            username = userField?.edit?.text?.toString()?.trim().orEmpty(),
            password = passwordField?.edit?.text?.toString().orEmpty(),
            directory = directoryField?.edit?.text?.toString()?.trim().orEmpty(),
            useHttps = httpsSwitch?.checked ?: webDav.useHttps,
        )

        private fun currentS3(): S3Config = s3.copy(
            endpoint = endpointField?.edit?.text?.toString()?.trim().orEmpty(),
            region = regionField?.edit?.text?.toString()?.trim().orEmpty(),
            bucket = bucketField?.edit?.text?.toString()?.trim().orEmpty(),
            prefix = prefixField?.edit?.text?.toString()?.trim().orEmpty(),
            accessKey = accessKeyField?.edit?.text?.toString()?.trim().orEmpty(),
            secretKey = secretKeyField?.edit?.text?.toString().orEmpty(),
            sessionToken = sessionTokenField?.edit?.text?.toString().orEmpty(),
            pathStyle = pathStyleSwitch?.checked ?: s3.pathStyle,
            useHttps = httpsSwitch?.checked ?: s3.useHttps,
        )

        private fun save() {
            if (provider == SyncxProvider.WEBDAV) {
                val updated = currentWebDav().let { it.copy(serverUrl = normalizeUrl(it.serverUrl, it.useHttps)) }
                if (updated.serverUrl.isEmpty()) {
                    toast("请输入服务器地址")
                    return
                }
                onSave(config.copy(webDav = updated))
            } else {
                val updated = currentS3().let { it.copy(endpoint = normalizeUrl(it.endpoint, it.useHttps)) }
                if (updated.endpoint.isEmpty()) {
                    toast("请输入服务端点")
                    return
                }
                if (updated.region.isEmpty()) {
                    toast("请输入 S3 区域")
                    return
                }
                if (updated.bucket.isEmpty() || updated.bucket.contains('/')) {
                    toast("请输入不含斜杠的有效存储桶名称")
                    return
                }
                if (updated.accessKey.isEmpty()) {
                    toast("请输入 Access Key")
                    return
                }
                if (updated.secretKey.isEmpty()) {
                    toast("请输入 Secret Key")
                    return
                }
                onSave(config.copy(s3 = updated))
            }
            dismiss()
        }

        // 测试连接：复用 syncx 数据层的 CloudFileStore.test()（写入并删除探针文件，验证真实读写权限）。
        private fun testConnection() {
            val currentConfig = if (provider == SyncxProvider.WEBDAV) {
                config.copy(webDav = currentWebDav())
            } else {
                config.copy(s3 = currentS3())
            }
            val validated = SyncxValidator.validate(currentConfig, provider).config
            if (validated == null) {
                showTestResult(false, "连接失败：配置不完整或无效。")
                return
            }

            hideTestResult()
            updateActionsState(testing = true)

            Thread {
                val client = HttpClient(OkHttp) {
                    install(HttpTimeout) {
                        requestTimeoutMillis = 15000
                        connectTimeoutMillis = 15000
                        socketTimeoutMillis = 15000
                    }
                }

                val result = runCatching {
                    val store = CloudStoreFactory(client, timeProvider, Dispatchers.IO)
                        .create(validated, provider)
                    if (store == null) {
                        CloudTestResult(success = false, error = CloudStoreError.Configuration)
                    } else {
                        runBlocking { store.test() }
                    }
                }.getOrElse {
                    CloudTestResult(success = false, error = CloudStoreError.Unknown, detail = it.message)
                }
                client.close()

                activity.runOnUiThread {
                    updateActionsState()
                    if (result.success) {
                        showTestResult(true, "连接成功，已验证写入和删除权限。")
                    } else {
                        showTestResult(false, "连接失败：${describeError(result.error)}")
                    }
                }
            }.start()
        }

        private fun normalizeUrl(url: String, useHttps: Boolean): String {
            val trimmed = url.trim()
            if (trimmed.isEmpty()) {
                return trimmed
            }
            if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                return trimmed
            }
            return (if (useHttps) "https://" else "http://") + trimmed
        }

        private fun toast(message: String) {
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
        }

        private fun dp(value: Int): Int = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            activity.resources.displayMetrics,
        ).toInt()

        private fun selectableItemBackground(): Int {
            val value = TypedValue()
            activity.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, value, true)
            return value.resourceId
        }
    }

    // OutlinedTextField 的原生实现：组件高 64dp（上方 8dp 给浮动标签、边框盒 56dp）、
    // 8dp 圆角、1dp outlineVariant 边框（聚焦转 primary），标签 12sp/16 用 surfaceContainerLow 遮出边框缺口，
    // 输入文字 16sp/24；字段之间 12dp 间距，可见空隙即 8dp + 12dp = 20dp。
    private class OutlinedField(
        private val activity: Activity,
        label: String,
        initial: String,
        private val placeholder: String?,
        private val secret: Boolean,
    ) : FrameLayout(activity) {

        val edit: EditText = EditText(activity)
        private val labelView = TextView(activity)
        private val box = FrameLayout(activity)
        private var secretVisible = false
        private var floatedState: Boolean? = null

        init {
            clipChildren = false
            clipToPadding = false

            box.apply {
                background = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused), border(Primary))
                    addState(intArrayOf(), border(OutlineVariant))
                }
                setAddStatesFromChildren(true)
            }

            edit.apply {
                setText(initial)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextColor(OnSurface)
                includeFontPadding = false
                isSingleLine = true
                gravity = Gravity.CENTER_VERTICAL
                background = null
                setPadding(0, 0, 0, 0)
                setHintTextColor(OnSurfaceVariant)
                if (secret) {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    transformationMethod = PasswordTransformationMethod()
                }
            }
            box.addView(
                edit,
                LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply {
                    leftMargin = dp(16)
                    rightMargin = dp(if (secret) 48 else 16)
                },
            )

            if (secret) {
                val eye = ImageView(activity).apply {
                    setImageDrawable(BitmapDrawable(resources, SyncxDrawables.create(SyncxDrawables.Kind.Visibility, OnSurfaceVariant, dp(24))))
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    isClickable = true
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    setOnClickListener { toggleSecret(this) }
                }
                box.addView(
                    eye,
                    LayoutParams(dp(40), dp(40), Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = dp(4) },
                )
            }

            // M3 OutlinedTextField：64dp 组件里上方 8dp 留给浮动标签，边框盒 56dp。
            addView(box, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56), Gravity.BOTTOM))

            labelView.apply {
                text = label
                setTextColor(OnSurfaceVariant)
                includeFontPadding = false
                maxLines = 1
            }
            addView(labelView, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

            edit.onFocusChangeListener = OnFocusChangeListener { _, _ -> syncFloatState() }
            edit.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) = syncFloatState()
            })

            syncFloatState()
        }

        private fun toggleSecret(eye: ImageView) {
            secretVisible = !secretVisible
            edit.inputType = InputType.TYPE_CLASS_TEXT or if (secretVisible) {
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            } else {
                InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            edit.transformationMethod = if (secretVisible) null else PasswordTransformationMethod()
            edit.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            edit.setSelection(edit.length())
            eye.setImageDrawable(
                BitmapDrawable(
                    resources,
                    SyncxDrawables.create(
                        if (secretVisible) SyncxDrawables.Kind.VisibilityOff else SyncxDrawables.Kind.Visibility,
                        OnSurfaceVariant,
                        dp(24),
                    ),
                ),
            )
        }

        // 标签浮起：聚焦或已有内容时为 12sp、坐在边框上；否则 16sp 作为框内提示。
        private fun syncFloatState() {
            val floated = edit.hasFocus() || edit.text.isNotEmpty()
            if (floated == floatedState) {
                edit.hint = if (floated && edit.text.isEmpty()) placeholder else null
                return
            }
            floatedState = floated

            labelView.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (floated) 12f else 16f)
            labelView.setPadding(if (floated) dp(4) else 0, 0, if (floated) dp(4) else 0, 0)
            labelView.setBackgroundColor(if (floated) SurfaceContainerLow else Color.TRANSPARENT)

            val params = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            if (floated) {
                params.gravity = Gravity.TOP or Gravity.START
                params.leftMargin = dp(12)
                params.topMargin = 0
            } else {
                params.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                params.leftMargin = dp(16)
                params.topMargin = dp(8)
            }
            labelView.layoutParams = params
            edit.hint = if (floated && edit.text.isEmpty()) placeholder else null
        }

        private fun border(color: Int): GradientDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(8).toFloat()
            setColor(Color.TRANSPARENT)
            setStroke(dp(1), color)
        }

        private fun dp(value: Int): Int = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics,
        ).toInt()
    }

    // androidx material3 TextButton 的原生实现：40dp 高、最小宽 58dp、contentPadding horizontal 12dp、
    // CircleShape、14sp/500 primary 文案；loading 时换成 24dp、2dp 描边的 CircularProgressIndicator。
    private class DialogTextButton(
        private val activity: Activity,
        text: String,
        private val onClick: () -> Unit,
    ) : FrameLayout(activity) {

        private val label = TextView(activity)
        private val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleSmall)
        private var loading = false
        private var enabledState = true

        init {
            minimumWidth = dp(58)
            setPadding(dp(12), 0, dp(12), 0)
            isClickable = true
            setBackgroundResource(selectableItemBackgroundBorderless())

            label.apply {
                this.text = text
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(Primary)
                typeface = Medium
                gravity = Gravity.CENTER
                includeFontPadding = false
                letterSpacing = 0.0179f
            }
            addView(label, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

            progress.apply {
                isIndeterminate = true
                visibility = View.GONE
                indeterminateTintList = ColorStateList.valueOf(Primary)
            }
            addView(progress, LayoutParams(dp(24), dp(24), Gravity.CENTER))

            setOnClickListener {
                if (enabledState && !loading) {
                    onClick.invoke()
                }
            }
        }

        fun setLoading(value: Boolean) {
            loading = value
            progress.visibility = if (value) View.VISIBLE else View.GONE
            label.visibility = if (value) View.INVISIBLE else View.VISIBLE
            refresh()
        }

        fun setEnabledState(enabled: Boolean) {
            enabledState = enabled
            refresh()
        }

        private fun refresh() {
            label.setTextColor(if (enabledState) Primary else DisabledContent)
            isClickable = enabledState && !loading
        }

        private fun dp(value: Int): Int = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics,
        ).toInt()

        private fun selectableItemBackgroundBorderless(): Int {
            val value = TypedValue()
            activity.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, value, true)
            return value.resourceId
        }
    }

    // androidx material3 Switch 的原生实现：52dp x 32dp 轨道、28dp 滑块，
    // 选中时轨道 primary、白滑块内 16dp Check 图标（checkedIconColor = primary）。
    private class SwitchToggle(activity: Activity) : View(activity) {

        private var checkedState: Boolean = true
        val checked: Boolean get() = checkedState
        var onToggle: ((Boolean) -> Unit)? = null
        private var fraction: Float = 1f
        private var animator: ValueAnimator? = null

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val checkBitmap by lazy { SyncxDrawables.create(SyncxDrawables.Kind.Check, Primary, dp(16)) }

        init {
            isClickable = true
            contentDescription = "开关"
            setOnClickListener {
                setChecked(checkedState.not(), animate = true)
                onToggle?.invoke(checkedState)
            }
        }

        fun setChecked(value: Boolean, animate: Boolean) {
            checkedState = value
            animator?.cancel()
            if (!animate) {
                fraction = if (value) 1f else 0f
                invalidate()
                return
            }
            animator = ValueAnimator.ofFloat(fraction, if (value) 1f else 0f).apply {
                duration = 150
                addUpdateListener {
                    fraction = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(dp(52), dp(32))
        }

        override fun onDraw(canvas: Canvas) {
            val trackColor = blend(TrackOff, Primary, fraction)
            paint.color = trackColor
            canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), dp(16).toFloat(), dp(16).toFloat(), paint)

            val radius = dp(14).toFloat()
            val left = dp(2) + radius
            val right = width - dp(2) - radius
            val cx = left + (right - left) * fraction
            val cy = height / 2f

            paint.color = blend(OnSurfaceVariant, Color.WHITE, fraction)
            canvas.drawCircle(cx, cy, radius, paint)

            if (fraction > 0f) {
                paint.alpha = (fraction * 255).toInt()
                canvas.drawBitmap(checkBitmap, cx - dp(8), cy - dp(8), paint)
                paint.alpha = 255
            }
        }

        private fun blend(from: Int, to: Int, fraction: Float): Int = Color.argb(
            Color.alpha(from) + ((Color.alpha(to) - Color.alpha(from)) * fraction).toInt(),
            Color.red(from) + ((Color.red(to) - Color.red(from)) * fraction).toInt(),
            Color.green(from) + ((Color.green(to) - Color.green(from)) * fraction).toInt(),
            Color.blue(from) + ((Color.blue(to) - Color.blue(from)) * fraction).toInt(),
        )

        private fun dp(value: Int): Int = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics,
        ).toInt()
    }

    // ---------- 通用页面骨架（64dp TopAppBar + 可滚动内容） ----------

    private class Page(private val activity: Activity, private val title: String) {

        private val dialog = Dialog(activity, android.R.style.Theme_Black_NoTitleBar)
        private val root = FrameLayout(activity)
        private val content = LinearLayout(activity)

        init {
            root.setBackgroundColor(PageBackground)

            val column = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(PageBackground)
            }

            // 64dp TopAppBar：48dp 返回按钮 + 20sp/500 标题。
            val topBar = FrameLayout(activity).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64))
            }

            val back = ImageView(activity).apply {
                setImageDrawable(
                    BitmapDrawable(
                        resources,
                        SyncxDrawables.create(
                            SyncxDrawables.Kind.ArrowBack,
                            OnSurface,
                            dp(24),
                        ),
                    ),
                )
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(14), dp(14), dp(14), dp(14))
                isClickable = true
                setOnClickListener { dismiss() }
            }
            topBar.addView(
                back,
                FrameLayout.LayoutParams(dp(48), dp(48), Gravity.START or Gravity.CENTER_VERTICAL).apply {
                    leftMargin = dp(4)
                },
            )

            topBar.addView(
                TextView(activity).apply {
                    text = this@Page.title
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                    setTextColor(OnSurface)
                    typeface = Medium
                    includeFontPadding = false
                },
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.START or Gravity.CENTER_VERTICAL,
                ).apply { leftMargin = dp(60) },
            )

            column.addView(topBar)

            val scroll = ScrollView(activity).apply {
                isFillViewport = true
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            }
            content.orientation = LinearLayout.VERTICAL
            content.setPadding(0, 0, 0, dp(32))
            scroll.addView(
                content,
                ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            column.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

            root.addView(
                column,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )

            dialog.setContentView(root)
            dialog.setCanceledOnTouchOutside(false)
            dialog.window?.apply {
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(PageBackground))
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                statusBarColor = PageBackground
                navigationBarColor = PageBackground
            }
        }

        fun attach() {
            if (!dialog.isShowing) {
                dialog.show()
            }
        }

        fun dismiss() {
            runCatching { dialog.dismiss() }
        }

        fun reset() {
            content.removeAllViews()
        }

        // 分区标题：14sp/500 primary；首个分组上 12dp，其余上 28dp，下 8dp。
        fun header(text: String, first: Boolean = false) {
            content.addView(
                TextView(activity).apply {
                    this.text = text
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTextColor(Primary)
                    typeface = Medium
                    includeFontPadding = false
                    setPadding(dp(16), dp(if (first) 12 else 28), dp(16), dp(8))
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }

        // 列表行：24dp 图标 + 16dp 间距 + 16sp/500 标题 + 14sp 副标题；最小高度 56dp。
        fun entry(icon: SyncxDrawables.Kind, title: String, subtitle: String?, onClick: () -> Unit) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                setPadding(dp(16), dp(14), dp(16), dp(14))
                isClickable = true
                setBackgroundResource(selectableItemBackground())
                setOnClickListener { onClick() }
            }

            row.addView(
                ImageView(activity).apply {
                    setImageDrawable(
                        BitmapDrawable(
                            resources,
                            SyncxDrawables.create(icon, Primary, dp(24)),
                        ),
                    )
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                },
                LinearLayout.LayoutParams(dp(24), dp(24)),
            )

            val column = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), 0, 0, 0)
            }

            column.addView(
                TextView(activity).apply {
                    text = title
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                    setTextColor(OnSurface)
                    typeface = Medium
                    includeFontPadding = false
                },
            )

            if (!subtitle.isNullOrBlank()) {
                column.addView(
                    TextView(activity).apply {
                        text = subtitle
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTextColor(OnSurfaceVariant)
                        includeFontPadding = false
                        setPadding(0, dp(2), 0, 0)
                    },
                )
            }

            row.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            content.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        // 状态区：14sp 状态行（生效时 primary）；远程位置 13sp onSurfaceVariant。
        fun status(active: Boolean, lastSyncMillis: Long, remote: String) {
            val column = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), 0, dp(16), 0)
            }

            column.addView(
                TextView(activity).apply {
                    text = if (active) "上次同步： ${formatRelative(lastSyncMillis)}" else "未启用"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTextColor(if (active) Primary else OnSurfaceVariant)
                    includeFontPadding = false
                },
            )

            if (active) {
                column.addView(
                    TextView(activity).apply {
                        text = remote
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setTextColor(OnSurfaceVariant)
                        includeFontPadding = false
                        setPadding(0, dp(8), 0, 0)
                    },
                )
            }

            content.addView(column, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        // 按钮区：两个 46dp 胶囊描边按钮 + 云端文件管理 + 启用/停用。
        fun actions(
            active: Boolean,
            onBackupNow: () -> Unit,
            onSyncNow: () -> Unit,
            onCloudFiles: () -> Unit,
            onEnable: () -> Unit,
            onDisable: () -> Unit,
        ) {
            val block = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(8), dp(16), 0)
            }

            if (active) {
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                row.addView(
                    outlinedButton("立即备份", onBackupNow),
                    LinearLayout.LayoutParams(0, dp(46), 1f),
                )
                row.addView(
                    View(activity),
                    LinearLayout.LayoutParams(dp(8), dp(1)),
                )
                row.addView(
                    outlinedButton("立即同步", onSyncNow),
                    LinearLayout.LayoutParams(0, dp(46), 1f),
                )
                block.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            } else {
                block.addView(
                    outlinedButton("立即备份", onBackupNow),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)),
                )
            }

            block.addView(
                outlinedButton("云端文件管理", onCloudFiles).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)).apply {
                        topMargin = dp(8)
                    }
                },
            )
            content.addView(block, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

            val actionBlock = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(16), dp(16), dp(16))
            }

            if (active) {
                actionBlock.addView(
                    TextView(activity).apply {
                        text = "停用同步"
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTextColor(Primary)
                        typeface = Medium
                        gravity = Gravity.CENTER
                        isClickable = true
                        setBackgroundResource(selectableItemBackground())
                        setOnClickListener { onDisable() }
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)),
                )
            } else {
                actionBlock.addView(
                    filledButton("启用同步", onEnable),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)),
                )
            }

            content.addView(actionBlock, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        // 说明文字：13sp onSurfaceVariant。
        fun textBlock(text: String) {
            content.addView(
                TextView(activity).apply {
                    this.text = text
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(OnSurfaceVariant)
                    includeFontPadding = false
                    setPadding(dp(16), dp(8), dp(16), dp(8))
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }

        // 信息表格：16dp 圆角卡片，表头 13sp/700，正文 13sp。
        fun table(rows: List<Triple<String, Boolean, Long>>) {
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(SurfaceContainerLow)
                }
            }

            card.addView(tableRow("存储协议", "状态", "最近一次同步", header = true, 12))
            card.addView(divider())
            rows.forEachIndexed { index, row ->
                card.addView(
                    tableRow(
                        protocol = row.first,
                        status = if (row.second) "已启用" else "未启用",
                        lastSync = if (row.third == 0L) "—" else formatRelative(row.third),
                        header = false,
                        vPad = 14,
                        statusColor = if (row.second) Primary else OnSurfaceVariant,
                    ),
                )
                if (index != rows.lastIndex) {
                    card.addView(divider())
                }
            }

            content.addView(
                card,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    leftMargin = dp(16)
                    rightMargin = dp(16)
                    topMargin = dp(8)
                    bottomMargin = dp(8)
                },
            )
        }

        private fun tableRow(
            protocol: String,
            status: String,
            lastSync: String,
            header: Boolean,
            vPad: Int,
            statusColor: Int = OnSurfaceVariant,
        ): View {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(vPad), dp(16), dp(vPad))
            }

            fun cell(text: String, weight: Float, color: Int, align: Int = Gravity.START): TextView {
                return TextView(activity).apply {
                    this.text = text
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(color)
                    typeface = if (header) Bold else NormalTypeface
                    gravity = align or Gravity.CENTER_VERTICAL
                    includeFontPadding = false
                }
            }

            row.addView(cell(protocol, 1f, if (header) OnSurfaceVariant else OnSurface), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(cell(status, 0.8f, if (header) OnSurfaceVariant else statusColor), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f))
            row.addView(cell(lastSync, 1.5f, OnSurfaceVariant, Gravity.END), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.5f))

            return row
        }

        private fun divider(): View = View(activity).apply {
            setBackgroundColor(OutlineVariant)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        }

        // 胶囊描边按钮：46dp 高、圆角 23dp、1dp #767680 描边、14sp/500 黑字。
        fun outlinedButton(text: String, onClick: () -> Unit): TextView {
            return TextView(activity).apply {
                this.text = text
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(Color.BLACK)
                typeface = Medium
                gravity = Gravity.CENTER
                isClickable = true
                background = pillOutline()
                setOnClickListener { onClick() }
            }
        }

        private fun filledButton(text: String, onClick: () -> Unit): TextView {
            return TextView(activity).apply {
                this.text = text
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(Color.WHITE)
                typeface = Medium
                gravity = Gravity.CENTER
                isClickable = true
                background = GradientDrawable().apply {
                    cornerRadius = dp(23).toFloat()
                    setColor(Primary)
                }
                setOnClickListener { onClick() }
            }
        }

        private fun pillOutline(): GradientDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(23).toFloat()
            setStroke(dp(1), Outline)
            setColor(Color.TRANSPARENT)
        }

        private fun selectableItemBackground(): Int {
            val value = TypedValue()
            activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, value, true)
            return value.resourceId
        }

        private fun dp(value: Int): Int = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            activity.resources.displayMetrics,
        ).toInt()
    }

    // 相对时间：与 MdtLocale.formatDuration 的展示口径一致。
    private fun formatRelative(millis: Long): String {
        if (millis <= 0L) {
            return "等待首次同步"
        }

        val diff = System.currentTimeMillis() - millis
        if (diff < TimeUnit.MINUTES.toMillis(1)) {
            return "刚刚"
        }

        val minutes = TimeUnit.MILLISECONDS.toMinutes(diff)
        if (minutes < 60) {
            return "$minutes 分钟前"
        }

        val hours = TimeUnit.MILLISECONDS.toHours(diff)
        if (hours < 24) {
            return "$hours 小时前"
        }

        val days = TimeUnit.MILLISECONDS.toDays(diff)
        return "$days 天前"
    }

    private val Primary = Color.parseColor("#ED1C24")
    private val OnSurface = Color.parseColor("#1B1B1B")
    private val OnSurfaceVariant = Color.parseColor("#5C5C5C")
    private val Outline = Color.parseColor("#767680")
    private val OutlineVariant = Color.parseColor("#C6C5D0")
    private val PageBackground = Color.parseColor("#F4F4F4")
    private val SurfaceContainerLow = Color.parseColor("#F4F4F4")
    private val TrackOff = Color.parseColor("#E2E2E2")
    private val ErrorColor = Color.parseColor("#BA1A1A")
    private val DisabledContent = Color.argb(97, 27, 27, 27)

    private val Medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val SemiBold: Typeface = Typeface.create("sans-serif", 600)
    private val NormalTypeface: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    private val Bold: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
}
