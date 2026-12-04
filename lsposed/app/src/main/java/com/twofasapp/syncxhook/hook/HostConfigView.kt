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
import android.graphics.drawable.RippleDrawable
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
import com.twofasapp.common.time.TimeProvider
import com.twofasapp.feature.syncx.data.CloudFileInfo
import com.twofasapp.feature.syncx.data.CloudListResult
import com.twofasapp.feature.syncx.data.CloudStoreError
import com.twofasapp.feature.syncx.data.CloudStoreFactory
import com.twofasapp.feature.syncx.data.CloudTestResult
import com.twofasapp.feature.syncx.data.S3Config
import com.twofasapp.feature.syncx.data.SyncxBackupFileName
import com.twofasapp.feature.syncx.data.SyncxBackupFiles
import com.twofasapp.feature.syncx.data.SyncxConfig
import com.twofasapp.feature.syncx.data.SyncxProvider
import com.twofasapp.feature.syncx.data.WebDavConfig
import com.twofasapp.syncxhook.HostState
import com.twofasapp.syncxhook.R
import com.twofasapp.syncxhook.config.HookConfigStore
import com.twofasapp.syncxhook.ui.ModuleResources
import com.twofasapp.syncxhook.ui.SyncxStrings
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

// 文案优先取模块 APK 内的 syncx 资源（22 种语言），模块路径不可用时回退中/英内置表。
private fun l(zh: String, en: String): String = SyncxStrings.text(zh, en)

private fun t(id: Int, vararg args: Any): String =
    if (args.isEmpty()) SyncxStrings.resolve(id) else String.format(SyncxStrings.resolve(id), *args)

// 官方 App 进程内的扩展同步界面。
// 数值全部取自 syncx 变体与 core/designsystem 源码：
// 列表页 64dp TopAppBar（20sp/500 标题）、红色 14sp/500 分区标题、56dp 行（24dp 图标 + 16dp 间距 + 16sp/500 标题 + 14sp 副标题）、
// 46dp 胶囊按钮（1dp #767680 描边，14sp/500 文案），页面底色 #F4F4F4；
// 配置页按 BaseDialog 实现：24dp 圆角、24dp 内边距、20sp/600 标题、表单 heightIn(420..560)、
// OutlinedTextField（8dp 圆角、outlineVariant 边框、浮动标签）、OptionSwitch 开关行、右下 40dp Text 按钮。
internal object HostConfigView {

    enum class Provider { WebDav, S3, Settings }

    fun show(activity: Activity, provider: Provider) {
        ModuleResources.ensure(activity)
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

        // 与 syncx 的 loading/backupInProgress/fileActionInProgress/actionInProgress 分离：
        // 备份按钮只看 backupBusy，启用/停用只看 actionBusy。
        private var backupBusy = false
        private var actionBusy: String? = null

        // 同步状态来自宿主 cloudSyncStatusFlow，和 syncx 的 StatusBlock 一样实时显示。
        private var syncStatusName: String? = null
        private var syncErrorName: String? = null
        private var syncStartedAt = 0L
        private var statusPoll: Runnable? = null

        private val page = Page(
            activity = activity,
            title = if (provider == SyncxProvider.WEBDAV) l("WebDAV 同步", "WebDAV Sync") else l("S3 同步", "S3 Sync"),
        )

        fun show() {
            syncStatusName = HostRepositoryBridge.cloudSyncStatusName()
            syncErrorName = HostRepositoryBridge.cloudSyncStatusErrorName()
            render()
            page.attach()
            startStatusPolling()
        }

        private fun render() {
            page.reset()

            val headerText = if (provider == SyncxProvider.WEBDAV) l("WebDAV 设置", "WebDAV settings") else l("S3 设置", "S3 settings")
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

            page.header(text = l("状态", "Status"))
            page.status(
                active = config.isEnabled(if (provider == SyncxProvider.WEBDAV) SyncxProvider.WEBDAV else SyncxProvider.S3),
                remote = remoteLabel(),
                statusText = statusText(),
            )

            page.actions(
                active = config.isEnabled(provider),
                backupBusy = backupBusy,
                actionBusy = actionBusy,
                onBackupNow = { runBackup() },
                onSyncNow = { runSync() },
                onCloudFiles = { openCloudFiles() },
                onEnable = { requestEnable() },
                onDisable = { requestDisable() },
            )

            page.textBlock(
                l(
                    "凭据仅在本机加密保存；备份数据会在离开设备前由 2FAS 加密。",
                    "Credentials are stored encrypted on this device. 2FAS encrypts the backup before it leaves the device.",
                ),
            )
        }

        // 备份按钮的 busy/enabled 与 syncx 的 BackupActionsBlock 一致：
        // 只有备份进行中时禁用备份/同步/文件管理，启用/停用不受影响。
        private fun runBackup() {
            if (backupBusy) return
            backupBusy = true
            render()

            HostCommands.backupNow(provider) { result ->
                backupBusy = false
                render()
                if (result.success) {
                    page.snackbar(
                        l(
                            "${result.fileName.orEmpty()} 已上传到云端。",
                            "${result.fileName.orEmpty()} was uploaded to the cloud.",
                        ),
                    )
                } else {
                    page.snackbar(t(R.string.syncx_operation_error, result.message.orEmpty()))
                }
            }
        }

        // syncx 的「立即同步」不置 loading，也不弹结果弹窗；按钮点击后由状态区显示
        // 「正在同步…」，完成后回到「上次同步：…」，失败写 Snackbar。
        private fun runSync() {
            if (syncStartedAt != 0L) return
            syncStartedAt = SystemClock.uptimeMillis()
            syncStatusName = "Syncing"
            syncErrorName = null
            page.updateStatus(statusText(), active = true)

            HostCommands.syncNow(provider) { result ->
                if (!result.success) {
                    HostRepositoryBridge.clearProviderSync(provider)
                    syncStartedAt = 0L
                    syncStatusName = null
                    page.updateStatus(statusText(), active = true)
                    page.snackbar(t(R.string.syncx_operation_error, result.message.orEmpty()))
                }
            }
        }

        private fun statusText(): String {
            val active = config.isEnabled(provider)
            return when {
                !active -> l("未启用", "Inactive")
                syncStatusName == "Syncing" -> t(R.string.syncx_status_syncing)
                syncStatusName == "Error" -> {
                    val detail = syncErrorMessage(syncErrorName)
                    if (detail == null) {
                        t(R.string.syncx_status_waiting)
                    } else {
                        t(R.string.syncx_status_error, detail)
                    }
                }
                lastSyncMillis() == 0L -> t(R.string.syncx_status_waiting)
                else -> t(R.string.syncx_status_synced, formatRelative(lastSyncMillis()))
            }
        }

        private fun lastSyncMillis(): Long = if (provider == SyncxProvider.WEBDAV) {
            config.webDavLastSyncMillis
        } else {
            config.s3LastSyncMillis
        }

        private fun startStatusPolling() {
            stopStatusPolling()
            val poll = object : Runnable {
                override fun run() {
                    if (!page.isShowing()) {
                        statusPoll = null
                        return
                    }
                    val status = HostRepositoryBridge.cloudSyncStatusName()
                    val error = if (status == "Error") HostRepositoryBridge.cloudSyncStatusErrorName() else null
                    val now = SystemClock.uptimeMillis()
                    val holdSyncing = status != "Syncing" && syncStartedAt != 0L &&
                        now - syncStartedAt < 1500
                    val changed = status != syncStatusName || error != syncErrorName
                    val finishing = syncStartedAt != 0L && now - syncStartedAt >= 1500 &&
                        status != "Syncing"
                    var refreshed = false

                    when {
                        status == "Syncing" -> Unit

                        holdSyncing ->
                            // WorkManager 入队和发布 Syncing 有延迟，给刚点击的按钮一个稳定反馈窗口。
                            Unit

                        else -> {
                            syncStartedAt = 0L
                            if (status == "Synced" || status == "Default") {
                                if (changed || finishing) {
                                    if (status == "Synced" && finishing) {
                                        // 宿主同步成功只会更新它自己的 lastSyncMillis；
                                        // 扩展页的「上次同步」来自扩展配置，这里在手动同步成功后补写。
                                        runCatching {
                                            runBlocking {
                                                store.save(config.withLastSync(provider, System.currentTimeMillis()))
                                            }
                                        }
                                    }
                                    config = store.refresh()
                                    refreshed = true
                                }
                            }
                        }
                    }

                    if ((changed || refreshed) && !holdSyncing) {
                        syncStatusName = status
                        syncErrorName = error
                        if (status == "Synced" || status == "Error") {
                            HostRepositoryBridge.clearProviderSync(provider)
                        }
                        page.updateStatus(statusText(), active = config.isEnabled(provider))
                    }

                    page.postDelayed(this, 500)
                }
            }
            statusPoll = poll
            page.postDelayed(poll, 500)
        }

        private fun stopStatusPolling() {
            statusPoll?.let { page.removeCallbacks(it) }
            statusPoll = null
        }

        private fun requestEnable() {
            if (actionBusy != null) return
            val account = config.accountLabel(provider)
            ConfirmDialog(
                activity = activity,
                title = l("启用云端同步？", "Enable cloud sync?"),
                body = l(
                    "本地令牌将与 $account 中的备份合并，并继续使用 2FAS 现有的备份密码和加密方式。",
                    "Local services will be merged with the backup at $account. The existing 2FAS backup password and encryption are reused.",
                ),
                confirm = l("启用同步", "Enable sync"),
                icon = SyncxDrawables.Kind.CloudUpload,
                onConfirm = { runEnable() },
            ).show()
        }

        private fun runEnable() {
            if (actionBusy != null) return
            actionBusy = "enable"
            render()

            HostCommands.enableSync(provider) { result ->
                actionBusy = null
                config = store.refresh()
                render()
                if (!result.success) {
                    infoDialog(
                        title = l("错误", "Error"),
                        body = l("无法保存 WebDAV/S3 配置。", "Unable to save the WebDAV/S3 configuration."),
                    )
                }
            }
        }

        private fun requestDisable() {
            if (actionBusy != null) return
            ConfirmDialog(
                activity = activity,
                title = l("停用云端同步？", "Disable cloud sync?"),
                body = l(
                    "远程备份文件会保留，但将停止自动同步。",
                    "The remote backup file remains. Automatic syncing stops.",
                ),
                confirm = l("停用同步", "Disable sync"),
                icon = SyncxDrawables.Kind.CloudOff,
                onConfirm = { runDisable() },
            ).show()
        }

        private fun runDisable() {
            if (actionBusy != null) return
            actionBusy = "disable"
            render()

            HostCommands.disableSync(provider) { result ->
                actionBusy = null
                config = store.refresh()
                render()
                if (!result.success) {
                    infoDialog(
                        title = l("错误", "Error"),
                        body = l("无法保存 WebDAV/S3 配置。", "Unable to save the WebDAV/S3 configuration."),
                    )
                }
            }
        }

        private fun openCloudFiles() {
            if (backupBusy) return
            CloudFilesDialog(
                activity = activity,
                provider = provider,
                onChanged = {
                    config = store.refresh()
                    render()
                },
                onMessage = { message -> page.snackbar(message) },
            ).show()
        }

        private fun infoDialog(title: String, body: String) {
            if (activity.isFinishing) return
            ConfirmDialog(
                activity = activity,
                title = title,
                body = body,
                confirm = l("确定", "OK"),
                cancel = null,
                onConfirm = {},
            ).show()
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
            return t(R.string.syncx_remote_label, "$name · $path")
        }

        private fun openEditor() {
            ConfigDialog(activity, provider, config) { updated ->
                config = updated
                runCatching { runBlocking { store.save(updated) } }
                    .onSuccess { render() }
                    .onFailure {
                        infoDialog(
                            title = l("错误", "Error"),
                            body = l("无法保存 WebDAV/S3 配置。", "Unable to save the WebDAV/S3 configuration."),
                        )
                    }
            }.show()
        }
    }

    // ---------- 同步设置页（对应 SyncxBackupSettingsScreen） ----------

    private class SettingsPage(private val activity: Activity) {
        private val store = configStore(activity)
        private var config: SyncxConfig = store.refresh()
        private val page = Page(activity, title = l("同步设置", "Sync settings"))
        private var encrypted = false
        private var hasPassword = false

        fun show() {
            page.attach()
            refreshCredential()
        }

        // SyncxBackupSettingsScreen：encrypted 或本机已有密码时显示「删除密码」，否则显示「设置密码」。
        private fun refreshCredential() {
            val provider = config.primaryProvider() ?: SyncxProvider.WEBDAV
            HostCommands.backupCredentialState(provider) { isEncrypted, passwordSet, _ ->
                encrypted = isEncrypted
                hasPassword = passwordSet
                render()
            }
        }

        private fun render() {
            page.reset()

            if (encrypted || hasPassword) {
                page.entry(
                    icon = SyncxDrawables.Kind.LockOpen,
                    title = l("删除密码", "Remove password"),
                    subtitle = l("删除备份文件的密码。", "Remove the password for your backup file."),
                    onClick = { requestRemovePassword() },
                )
            } else {
                page.entry(
                    icon = SyncxDrawables.Kind.Lock,
                    title = l("设置密码", "Set password"),
                    subtitle = l("使用自定义密码保护备份文件。", "Secure the backup file with a custom password."),
                    onClick = { requestSetPassword() },
                )
            }

            page.header(text = l("信息", "Info"), first = true)
            page.table(
                rows = listOf(
                    Triple("WebDAV", config.webDavEnabled, config.webDavLastSyncMillis),
                    Triple("S3", config.s3Enabled, config.s3LastSyncMillis),
                ),
            )
        }

        private fun requestSetPassword() {
            lateinit var dialog: PasswordPromptDialog
            dialog = PasswordPromptDialog(
                activity = activity,
                title = l("设置密码", "Set password"),
                body = l(
                    "使用自定义密码保护备份文件。",
                    "Secure the backup file with a custom password.",
                ),
                confirmRequired = true,
                positive = l("保存", "Save"),
            ) { password ->
                HostCommands.setBackupPassword(password) { result ->
                    if (result.success) {
                        dialog.dismiss()
                        refreshCredential()
                    } else {
                        dialog.showError(t(R.string.syncx_operation_error, result.message.orEmpty()))
                    }
                }
            }
            dialog.show()
        }

        private fun requestRemovePassword() {
            lateinit var dialog: PasswordPromptDialog
            dialog = PasswordPromptDialog(
                activity = activity,
                title = l("删除密码", "Remove password"),
                body = l(
                    "删除备份文件的密码。",
                    "Remove the password for your backup file.",
                ),
                confirmRequired = false,
                positive = l("继续", "Continue"),
            ) { password ->
                HostCommands.removeBackupPassword(password) { result ->
                    if (result.success) {
                        dialog.dismiss()
                        refreshCredential()
                    } else {
                        dialog.showError(result.message ?: l("删除密码失败", "Failed to remove password"))
                    }
                }
            }
            dialog.show()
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
        private val fieldByLabel = mutableMapOf<String, OutlinedField>()
        private val fieldErrors = mutableMapOf<String, TextView>()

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
                    label = l("服务器地址", "Server URL"),
                    value = webDav.serverUrl,
                    placeholder = "https://dav.example.com/remote.php/dav/files/user",
                )
                gap(12)
                userField = addField(l("用户名", "Username"), webDav.username)
                gap(12)
                passwordField = addField(l("密码 / 应用密码", "Password / app password"), webDav.password, secret = true)
                gap(12)
                directoryField = addField(l("远程目录", "Remote directory"), webDav.directory)
                gap(8)
                note(l("请填写目录地址，而不是备份文件地址。", "Enter the folder URL, not the backup file URL."))

                contentColumn.addView(form, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

                httpsSwitch = addOptionSwitch(
                    icon = SyncxDrawables.Kind.Security,
                    title = l("使用 HTTPS", "Use HTTPS"),
                    subtitle = l(
                        "关闭后允许 HTTP 端点。仅请在可信网络中使用。",
                        "Turn off to allow HTTP endpoints. Only use this on trusted networks.",
                    ),
                    checked = webDav.useHttps,
                    onChange = { enabled ->
                        // 与 syncx 的 toggleWebDavHttps 一致：开关切换时直接把 scheme 写进地址栏。
                        val current = urlField?.edit?.text?.toString().orEmpty()
                        val updated = withScheme(current, enabled)
                        webDav = webDav.copy(useHttps = enabled, serverUrl = updated)
                        if (updated != current) {
                            urlField?.edit?.setText(updated)
                            urlField?.edit?.setSelection(updated.length)
                        }
                    },
                )

                textBlock(
                    l(
                        "地址未填写 http:// 或 https:// 时，会按此开关自动补全。",
                        "If you omit http:// or https://, the app adds it according to this switch.",
                    ),
                )
            } else {
                endpointField = addField(
                    label = l("服务端点", "Endpoint"),
                    value = s3.endpoint,
                    placeholder = "https://s3.us-east-1.amazonaws.com",
                )
                gap(8)
                note(l("请填写不包含存储桶名称的服务端点。", "Enter the service endpoint without the bucket name."))
                gap(12)

                regionField = addField(l("区域", "Region"), s3.region, placeholder = "us-east-1 / auto")
                gap(8)
                note(l("Cloudflare R2 请填写 auto。", "Use auto for Cloudflare R2."))
                gap(12)

                bucketField = addField(l("存储桶", "Bucket"), s3.bucket)
                gap(12)
                prefixField = addField(l("路径前缀", "Path prefix"), s3.prefix)
                gap(12)
                accessKeyField = addField("Access Key", s3.accessKey)
                gap(12)
                secretKeyField = addField("Secret Key", s3.secretKey, secret = true)
                gap(12)
                sessionTokenField = addField(l("会话令牌（可选）", "Session token (optional)"), s3.sessionToken, secret = true)

                contentColumn.addView(form, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

                httpsSwitch = addOptionSwitch(
                    icon = SyncxDrawables.Kind.Security,
                    title = l("使用 HTTPS", "Use HTTPS"),
                    subtitle = l(
                        "关闭后允许 HTTP 端点。仅请在可信网络中使用。",
                        "Turn off to allow HTTP endpoints. Only use this on trusted networks.",
                    ),
                    checked = s3.useHttps,
                    onChange = { enabled ->
                        val current = endpointField?.edit?.text?.toString().orEmpty()
                        val updated = withScheme(current, enabled)
                        s3 = s3.copy(useHttps = enabled, endpoint = updated)
                        if (updated != current) {
                            endpointField?.edit?.setText(updated)
                            endpointField?.edit?.setSelection(updated.length)
                        }
                    },
                )
                pathStyleSwitch = addOptionSwitch(
                    icon = SyncxDrawables.Kind.Gear,
                    title = l("路径式访问", "Path-style access"),
                    subtitle = l(
                        "MinIO、R2 及多数自建服务需要开启。",
                        "Enable for MinIO, R2, and most self-hosted services.",
                    ),
                    checked = s3.pathStyle,
                    onChange = { s3 = s3.copy(pathStyle = it) },
                )
            }

            // 与 syncx 的 updateWebDav/updateS3 一致：地址里显式写了 scheme 时，开关跟着地址走。
            urlField?.edit?.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    val scheme = schemeOf(s?.toString().orEmpty()) ?: return
                    if (httpsSwitch?.checked != scheme) {
                        httpsSwitch?.setChecked(scheme, animate = false)
                        webDav = webDav.copy(useHttps = scheme)
                    }
                }
            })
            endpointField?.edit?.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    val scheme = schemeOf(s?.toString().orEmpty()) ?: return
                    if (httpsSwitch?.checked != scheme) {
                        httpsSwitch?.setChecked(scheme, animate = false)
                        s3 = s3.copy(useHttps = scheme)
                    }
                }
            })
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
                    text = if (provider == SyncxProvider.WEBDAV) l("WebDAV 设置", "WebDAV settings") else l("S3 设置", "S3 settings")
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
            val contentHeight = minOf(dp(560), available).coerceAtLeast(dp(420))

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

            cancelButton = DialogTextButton(activity, l("取消", "Cancel")) { dismiss() }
            testButton = DialogTextButton(activity, l("测试连接", "Test connection")) { testConnection() }
            saveButton = DialogTextButton(activity, l("保存", "Save")) { save() }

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

            // M3 supportingText：12sp/16 error，只在字段校验失败时占位。
            val error = TextView(activity).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(ErrorColor)
                includeFontPadding = false
                setLineSpacing((dp(16) - dp(12)).toFloat(), 1f)
                setPadding(dp(16), dp(4), dp(16), 0)
                visibility = View.GONE
            }
            form.addView(error, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            fieldErrors[label] = error
            fieldByLabel[label] = field

            field.edit.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    if (error.visibility == View.VISIBLE) {
                        error.visibility = View.GONE
                        field.setError(false)
                    }
                }
            })
            return field
        }

        private fun showFieldError(label: String, message: String) {
            clearFieldErrors()
            fieldErrors[label]?.apply {
                text = message
                visibility = View.VISIBLE
            }
            fieldByLabel[label]?.setError(true)
        }

        private fun clearFieldErrors() {
            fieldErrors.forEach { (label, view) ->
                view.visibility = View.GONE
                fieldByLabel[label]?.setError(false)
            }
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
            CloudStoreError.AuthFailure -> l("身份验证失败，请检查凭据。", "Authentication failed. Check the credentials.")
            CloudStoreError.NotFound -> l("未找到远程路径或存储桶。", "The remote path or bucket was not found.")
            CloudStoreError.NetworkUnavailable -> l("网络不可用，请检查端点和网络连接。", "Network unavailable. Check the endpoint and connection.")
            CloudStoreError.HttpApiFailure -> l("服务器返回错误。", "The server returned an error.")
            CloudStoreError.Configuration -> l("配置不完整或无效。", "The configuration is incomplete or invalid.")
            CloudStoreError.Unknown, null -> l("未知错误。", "Unknown error.")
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
            val validated = validatedConfig() ?: return
            onSave(validated)
            dismiss()
        }

        // 与 syncx 的 validatedConfig 一致：第一条错误写进对应字段的 supportingText，
        // 不弹 Toast，也不关闭弹窗。
        private fun validatedConfig(): SyncxConfig? {
            val urlLabel = l("服务器地址", "Server URL")
            val endpointLabel = l("服务端点", "Endpoint")
            val httpDisabled = l(
                "HTTP 已禁用。请关闭 HTTPS 开关，或改用 HTTPS 地址。",
                "HTTP is disabled. Turn off the HTTPS switch or use an HTTPS URL.",
            )
            if (provider == SyncxProvider.WEBDAV) {
                val current = currentWebDav()
                val normalized = normalizeScheme(current.serverUrl, current.useHttps)
                if (normalized == null) {
                    val explicitHttp = current.serverUrl.trim().startsWith("http://", ignoreCase = true)
                    showFieldError(
                        urlLabel,
                        if (explicitHttp && current.useHttps) {
                            httpDisabled
                        } else {
                            l("请输入有效的 HTTPS 地址。", "Enter a valid HTTPS URL.")
                        },
                    )
                    return null
                }
                if (!isUsableUrl(normalized)) {
                    showFieldError(urlLabel, l("请输入有效的 HTTPS 地址。", "Enter a valid HTTPS URL."))
                    return null
                }
                clearFieldErrors()
                return config.copy(webDav = current.copy(serverUrl = normalized))
            }

            val current = currentS3()
            val normalized = normalizeScheme(current.endpoint, current.useHttps)
            if (normalized == null) {
                val explicitHttp = current.endpoint.trim().startsWith("http://", ignoreCase = true)
                showFieldError(
                    endpointLabel,
                    if (explicitHttp && current.useHttps) {
                        httpDisabled
                    } else {
                        l("请输入有效的 HTTPS 端点。", "Enter a valid HTTPS endpoint.")
                    },
                )
                return null
            }
            if (!isUsableUrl(normalized)) {
                showFieldError(endpointLabel, l("请输入有效的 HTTPS 端点。", "Enter a valid HTTPS endpoint."))
                return null
            }
            if (current.region.isEmpty()) {
                showFieldError(l("区域", "Region"), l("请输入 S3 区域。", "Enter the S3 region."))
                return null
            }
            if (current.bucket.isEmpty() || current.bucket.contains('/')) {
                showFieldError(
                    l("存储桶", "Bucket"),
                    l("请输入不含斜杠的有效存储桶名称。", "Enter a valid bucket name without slashes."),
                )
                return null
            }
            if (current.accessKey.isEmpty()) {
                showFieldError("Access Key", l("请输入 Access Key。", "Enter the access key."))
                return null
            }
            if (current.secretKey.isEmpty()) {
                showFieldError("Secret Key", l("请输入 Secret Key。", "Enter the secret key."))
                return null
            }
            clearFieldErrors()
            return config.copy(s3 = current.copy(endpoint = normalized))
        }

        // 测试连接：复用 syncx 数据层的 CloudFileStore.test()（写入并删除探针文件，验证真实读写权限）。
        private fun testConnection() {
            val validated = validatedConfig() ?: return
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
                        showTestResult(
                            true,
                            l(
                                "连接成功，已验证写入和删除权限。",
                                "Connection successful. Write and delete permissions verified.",
                            ),
                        )
                    } else {
                        val failed = l(
                            "连接失败：${describeError(result.error)}",
                            "Connection failed: ${describeError(result.error)}",
                        )
                        val detail = result.detail?.takeIf { it.isNotBlank() }
                        showTestResult(false, if (detail == null) failed else "$failed\n$detail")
                    }
                }
            }.start()
        }

        private fun schemeOf(raw: String): Boolean? {
            val value = raw.trim()
            return when {
                value.startsWith("https://", ignoreCase = true) -> true
                value.startsWith("http://", ignoreCase = true) -> false
                else -> null
            }
        }

        private fun withScheme(raw: String, useHttps: Boolean): String {
            val value = raw.trim()
            if (value.isEmpty()) return raw
            val current = schemeOf(value)
            val prefix = if (useHttps) "https://" else "http://"
            return when {
                current == null -> prefix + value
                current == useHttps -> raw
                else -> prefix + value.drop(if (current) 8 else 7)
            }
        }

        private fun normalizeScheme(raw: String, useHttps: Boolean): String? {
            val value = raw.trim().trimEnd('/')
            if (value.isEmpty()) return null
            return when {
                value.startsWith("https://", ignoreCase = true) -> lowercaseScheme(value)
                value.startsWith("http://", ignoreCase = true) -> {
                    if (useHttps) null else lowercaseScheme(value)
                }
                value.contains("://") -> null
                else -> (if (useHttps) "https://" else "http://") + value
            }
        }

        private fun lowercaseScheme(value: String): String {
            val separator = value.indexOf("://")
            return value.take(separator).lowercase() + value.drop(separator)
        }

        private fun isUsableUrl(value: String): Boolean {
            val url = runCatching { io.ktor.http.Url(value) }.getOrNull() ?: return false
            return url.host.isNotBlank() && url.parameters.isEmpty() && url.fragment.isEmpty()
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

    // ---------- 通用确认弹窗（BaseDialog：24dp 圆角、20sp/600 标题、15sp 正文、右下 Text 按钮） ----------

    private class ConfirmDialog(
        private val activity: Activity,
        private val title: String,
        private val body: String,
        private val confirm: String,
        private val cancel: String? = l("取消", "Cancel"),
        private val icon: SyncxDrawables.Kind? = null,
        private val onConfirm: () -> Unit,
    ) {
        private val dialog = Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar)

        fun show() {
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
                setPadding(0, dp(24), 0, dp(8))
            }

            if (icon != null) {
                card.addView(
                    ImageView(activity).apply {
                        setImageDrawable(
                            BitmapDrawable(
                                resources,
                                SyncxDrawables.create(icon, OnSurfaceVariant, dp(24)),
                            ),
                        )
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                    },
                    LinearLayout.LayoutParams(dp(24), dp(24)).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        bottomMargin = dp(16)
                    },
                )
            }

            card.addView(
                TextView(activity).apply {
                    text = title
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                    setTextColor(OnSurface)
                    typeface = SemiBold
                    includeFontPadding = false
                    gravity = Gravity.CENTER_VERTICAL or (if (icon != null) Gravity.CENTER_HORIZONTAL else Gravity.START)
                    setPadding(dp(24), 0, dp(24), dp(16))
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)),
            )

            card.addView(
                TextView(activity).apply {
                    text = body
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    setTextColor(OnSurfaceVariant)
                    includeFontPadding = false
                    setLineSpacing(dp(2).toFloat(), 1f)
                    setPadding(dp(24), 0, dp(24), dp(16))
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )

            val actions = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL or Gravity.END
                setPadding(0, dp(8), 0, 0)
            }

            if (cancel != null) {
                actions.addView(
                    DialogTextButton(activity, cancel) { dismiss() },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)),
                )
                actions.addView(View(activity), LinearLayout.LayoutParams(dp(8), dp(1)))
            }

            actions.addView(
                DialogTextButton(activity, confirm) {
                    dismiss()
                    onConfirm()
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)),
            )
            actions.addView(View(activity), LinearLayout.LayoutParams(dp(16), dp(1)))

            card.addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))

            val metrics = activity.resources.displayMetrics
            val cardWidth = if (metrics.widthPixels < dp(600)) dp(320) else minOf(dp(560), metrics.widthPixels - dp(48))
            root.addView(card, FrameLayout.LayoutParams(cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

            dialog.setContentView(root)
            dialog.setCanceledOnTouchOutside(false)
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0.32f)
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
            dialog.show()
        }

        fun dismiss() {
            runCatching { dialog.dismiss() }
        }

        private fun dp(value: Int): Int = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            activity.resources.displayMetrics,
        ).toInt()
    }

    // ---------- 云端文件管理（SyncxSettingsScreen.kt 的 CloudFilesDialog / CloudFileRow） ----------

    private class CloudFilesDialog(
        private val activity: Activity,
        private val provider: SyncxProvider,
        private val onChanged: () -> Unit,
        private val onMessage: (String) -> Unit,
    ) {
        private val dialog = Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar)
        private val rows = LinearLayout(activity)
        private val state = TextView(activity)
        private val refresh = FrameLayout(activity)
        private var listScroll: ScrollView? = null
        private var loading = false
        private var actionInProgress = false

        fun show() {
            build()
            dialog.show()
            load()
        }

        private fun build() {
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
                setPadding(0, dp(24), 0, dp(8))
            }

            card.addView(
                TextView(activity).apply {
                    text = l("云端文件管理", "Cloud file management")
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                    setTextColor(OnSurface)
                    typeface = SemiBold
                    includeFontPadding = false
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(24), 0, dp(24), dp(16))
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)),
            )

            val content = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), 0, dp(16), 0)
            }

            val header = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            header.addView(
                TextView(activity).apply {
                    text = l(
                        "时间戳快照可以删除，当前同步文件受保护。",
                        "Snapshots can be deleted. The current sync file is protected.",
                    )
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(OnSurfaceVariant)
                    includeFontPadding = false
                    setLineSpacing((dp(16) - dp(13)).toFloat(), 1f)
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )

            refresh.apply {
                isClickable = true
                setBackgroundResource(selectableItemBackgroundBorderless())
                addView(
                    ImageView(activity).apply {
                        setImageDrawable(
                            BitmapDrawable(
                                resources,
                                SyncxDrawables.create(SyncxDrawables.Kind.Refresh, OnSurfaceVariant, dp(24)),
                            ),
                        )
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                    },
                    FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER),
                )
                setOnClickListener { if (!loading && !actionInProgress) load() }
            }
            header.addView(refresh, LinearLayout.LayoutParams(dp(48), dp(48)))
            content.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

            state.apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(OnSurfaceVariant)
                includeFontPadding = false
                setPadding(0, dp(12), 0, 0)
                visibility = View.GONE
            }
            content.addView(state, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

            rows.orientation = LinearLayout.VERTICAL
            rows.setPadding(0, dp(8), 0, 0)
            val scroll = MaxHeightScrollView(activity, dp(360)).apply {
                isFillViewport = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                addView(rows, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            listScroll = scroll
            content.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

            card.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

            val actions = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL or Gravity.END
                setPadding(0, dp(8), 0, 0)
            }
            actions.addView(
                DialogTextButton(activity, l("确定", "OK")) { dismiss() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)),
            )
            actions.addView(View(activity), LinearLayout.LayoutParams(dp(16), dp(1)))
            card.addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))

            val metrics = activity.resources.displayMetrics
            val cardWidth = if (metrics.widthPixels < dp(600)) dp(320) else minOf(dp(560), metrics.widthPixels - dp(48))
            root.addView(card, FrameLayout.LayoutParams(cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

            dialog.setContentView(root)
            dialog.setCanceledOnTouchOutside(false)
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0.32f)
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
        }

        private fun load() {
            loading = true
            actionInProgress = false
            state.visibility = View.VISIBLE
            state.setTextColor(OnSurfaceVariant)
            state.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            state.text = l("加载中…", "Loading…")
            listScroll?.visibility = View.GONE
            refreshUi()

            HostCommands.listCloudFiles(provider) { result ->
                loading = false
                render(result)
                refreshUi()
            }
        }

        private fun refreshUi() {
            val enabled = !loading && !actionInProgress
            refresh.alpha = if (enabled) 1f else 0.38f
            refresh.isClickable = enabled
        }

        private fun render(result: CloudListResult) {
            rows.removeAllViews()

            when (result) {
                is CloudListResult.Failure -> {
                    listScroll?.visibility = View.GONE
                    state.visibility = View.VISIBLE
                    state.setTextColor(ErrorColor)
                    state.text = t(R.string.syncx_operation_error, describeCloudError(result.error))
                    result.detail?.takeIf { it.isNotBlank() }?.let {
                        state.append("\n$it")
                    }
                    state.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                }

                is CloudListResult.Success -> {
                    if (result.files.isEmpty()) {
                        listScroll?.visibility = View.GONE
                        state.visibility = View.VISIBLE
                        state.setTextColor(OnSurfaceVariant)
                        state.text = l("未找到备份文件。", "No backup files found.")
                        state.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        return
                    }

                    state.visibility = View.GONE
                    listScroll?.visibility = View.VISIBLE
                    result.files.forEachIndexed { index, file ->
                        if (index > 0) {
                            rows.addView(
                                View(activity).apply { setBackgroundColor(OutlineVariant) },
                                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)),
                            )
                        }
                        rows.addView(fileRow(file), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    }
                }
            }
        }

        // CloudFileRow：对应 syncx 的两层结构——第一行是文件名/当前同步标记 + 删除图标，
        // 第二行才是日期和大小。删除图标只和第一行垂直居中，不能跨整行居中。
        private fun fileRow(file: CloudFileInfo): View {
            val active = SyncxBackupFiles.isActive(file.name)
            val enabled = !loading && !actionInProgress

            val container = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(12), 0, dp(12))
                isClickable = enabled
                setBackgroundResource(selectableItemBackground())
                setOnClickListener { if (enabled) requestRestore(file.name) }
            }

            val header = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val info = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            info.addView(
                TextView(activity).apply {
                    text = file.name
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(OnSurface)
                    includeFontPadding = false
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            if (active) {
                info.addView(
                    TextView(activity).apply {
                        text = l("当前同步文件", "Current sync file")
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTextColor(Primary)
                        includeFontPadding = false
                        setPadding(0, dp(2), 0, 0)
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
            }

            header.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            if (!active) {
                val delete = FrameLayout(activity).apply {
                    isClickable = enabled
                    setBackgroundResource(selectableItemBackgroundBorderless())
                    alpha = if (enabled) 1f else 0.38f
                    addView(
                        ImageView(activity).apply {
                            setImageDrawable(
                                BitmapDrawable(
                                    resources,
                                    SyncxDrawables.create(SyncxDrawables.Kind.Delete, ErrorColor, dp(24)),
                                ),
                            )
                            scaleType = ImageView.ScaleType.CENTER_INSIDE
                        },
                        FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER),
                    )
                    setOnClickListener { if (enabled) requestDelete(file.name) }
                }
                header.addView(delete, LinearLayout.LayoutParams(dp(48), dp(48)))
            }

            container.addView(
                header,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )

            val date = file.lastModifiedMillis?.let { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(it)) }
            val size = file.sizeBytes?.let { formatFileSize(it) }
            if (date != null || size != null) {
                val meta = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(2), 0, 0)
                }
                meta.addView(
                    TextView(activity).apply {
                        text = date.orEmpty()
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTextColor(OnSurfaceVariant)
                        includeFontPadding = false
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                meta.addView(
                    TextView(activity).apply {
                        text = size.orEmpty()
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTextColor(OnSurfaceVariant)
                        includeFontPadding = false
                        gravity = Gravity.END
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
                container.addView(meta, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }

            return container
        }

        private fun requestDelete(fileName: String) {
            ConfirmDialog(
                activity = activity,
                title = l("删除备份文件？", "Delete backup file?"),
                body = t(R.string.syncx_cloud_file_delete_body, fileName),
                confirm = l("删除", "Delete"),
                icon = SyncxDrawables.Kind.DeleteForever,
                onConfirm = { performDelete(fileName) },
            ).show()
        }

        private fun performDelete(fileName: String) {
            actionInProgress = true
            refreshUi()

            HostCommands.deleteCloudFile(provider, fileName) { result ->
                actionInProgress = false
                dismiss()
                if (result.success) {
                    onChanged()
                    onMessage(t(R.string.syncx_delete_success_body, fileName))
                } else {
                    onMessage(t(R.string.syncx_operation_error, result.message.orEmpty()))
                }
            }
        }

        private fun requestRestore(fileName: String) {
            ConfirmDialog(
                activity = activity,
                title = l("恢复备份？", "Restore backup?"),
                body = t(R.string.syncx_cloud_file_restore_body, fileName),
                confirm = l("恢复", "Restore"),
                icon = SyncxDrawables.Kind.CloudUpload,
                onConfirm = { performRestore(fileName) },
            ).show()
        }

        private fun performRestore(fileName: String) {
            actionInProgress = true
            refreshUi()

            HostCommands.restoreCloudFile(provider, fileName) { result ->
                actionInProgress = false
                dismiss()
                if (result.success) {
                    onChanged()
                    onMessage(t(R.string.syncx_restore_success_body, fileName))
                } else {
                    onMessage(t(R.string.syncx_operation_error, result.message.orEmpty()))
                }
            }
        }

        fun dismiss() {
            runCatching { dialog.dismiss() }
        }

        private fun selectableItemBackground(): Int {
            val value = TypedValue()
            activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, value, true)
            return value.resourceId
        }

        private fun selectableItemBackgroundBorderless(): Int {
            val value = TypedValue()
            activity.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, value, true)
            return value.resourceId
        }

        private fun dp(value: Int): Int = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            activity.resources.displayMetrics,
        ).toInt()
    }

    // LazyColumn(heightIn max = 360dp) 的原生等价：列表自身滚动，标题与说明固定。
    private class MaxHeightScrollView(context: android.content.Context, private val maxHeight: Int) : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val spec = MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST)
            super.onMeasure(widthMeasureSpec, spec)
        }
    }

    // ---------- 密码弹窗（BaseDialog + PasswordDialog：标题/正文 + 1~2 个密码框 + 保存/取消） ----------

    private class PasswordPromptDialog(
        private val activity: Activity,
        private val title: String,
        private val body: String,
        private val confirmRequired: Boolean,
        private val positive: String,
        private val onPositive: (String) -> Unit,
    ) {
        private val dialog = Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar)
        private val password = OutlinedField(activity, l("密码", "Password"), "", null, secret = true)
        private val confirm = OutlinedField(activity, l("重复密码", "Repeat password"), "", null, secret = true)
        private val error = TextView(activity)
        private var positiveButton: DialogTextButton? = null

        fun show() {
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
                setPadding(0, dp(24), 0, dp(8))
            }

            card.addView(
                TextView(activity).apply {
                    text = title
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                    setTextColor(OnSurface)
                    typeface = SemiBold
                    includeFontPadding = false
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(24), 0, dp(24), dp(16))
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)),
            )

            card.addView(
                TextView(activity).apply {
                    text = body
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    setTextColor(OnSurfaceVariant)
                    includeFontPadding = false
                    setLineSpacing(dp(2).toFloat(), 1f)
                    setPadding(dp(24), 0, dp(24), dp(16))
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )

            val content = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(24), dp(10), dp(24), 0)
            }

            content.addView(password, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)))
            if (confirmRequired) {
                content.addView(View(activity), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(16)))
                content.addView(confirm, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)))
            }

            error.apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(ErrorColor)
                includeFontPadding = false
                visibility = View.GONE
                setPadding(0, dp(4), 0, 0)
            }
            content.addView(error, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

            card.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

            val actions = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL or Gravity.END
                setPadding(0, dp(8), 0, 0)
            }
            actions.addView(
                DialogTextButton(activity, l("取消", "Cancel")) { dismiss() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)),
            )
            actions.addView(View(activity), LinearLayout.LayoutParams(dp(8), dp(1)))
            positiveButton = DialogTextButton(activity, positive) {
                onPositive(password.edit.text.toString().trim())
            }.apply { setEnabledState(canSubmit()) }
            actions.addView(positiveButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)))
            actions.addView(View(activity), LinearLayout.LayoutParams(dp(16), dp(1)))
            card.addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))

            val metrics = activity.resources.displayMetrics
            val cardWidth = if (metrics.widthPixels < dp(600)) dp(320) else minOf(dp(560), metrics.widthPixels - dp(48))
            root.addView(card, FrameLayout.LayoutParams(cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

            dialog.setContentView(root)
            dialog.setCanceledOnTouchOutside(false)
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0.32f)
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
            dialog.show()
            watch(password)
            watch(confirm)
            password.edit.requestFocus()
        }

        fun showError(message: String) {
            error.text = message
            error.visibility = View.VISIBLE
        }

        fun dismiss() {
            runCatching { dialog.dismiss() }
        }

        private fun canSubmit(): Boolean {
            val value = password.edit.text.toString().trim()
            if (value.length < 3) return false
            return !confirmRequired || value == confirm.edit.text.toString().trim()
        }

        private fun watch(field: OutlinedField) {
            field.edit.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    positiveButton?.setEnabledState(canSubmit())
                }
            })
        }

        private fun dp(value: Int): Int = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            activity.resources.displayMetrics,
        ).toInt()
    }

    private fun describeCloudError(error: CloudStoreError): String = when (error) {
        CloudStoreError.AuthFailure -> l("身份验证失败，请检查凭据。", "Authentication failed. Check the credentials.")
        CloudStoreError.NotFound -> l("未找到远程路径或存储桶。", "The remote path or bucket was not found.")
        CloudStoreError.NetworkUnavailable -> l("网络不可用，请检查端点和网络连接。", "Network unavailable. Check the endpoint and connection.")
        CloudStoreError.HttpApiFailure -> l("服务器返回错误。", "The server returned an error.")
        CloudStoreError.Configuration -> l("配置不完整或无效。", "The configuration is incomplete or invalid.")
        CloudStoreError.Unknown -> l("未知错误。", "Unknown error.")
    }

    private fun formatFileSize(bytes: Long): String {
        if (bytes < 1024) {
            return "$bytes B"
        }
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unitIndex = -1
        while (value >= 1024 && unitIndex < units.lastIndex) {
            value /= 1024
            unitIndex++
        }
        return String.format(Locale.getDefault(), "%.1f %s", value, units[unitIndex])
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
        private var errorState = false

        init {
            clipChildren = false
            clipToPadding = false

            box.apply {
                background = borderStates()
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

            // M3 OutlinedTextField：字段总高 64dp，下方 56dp 为边框盒，上方 8dp 容纳浮起标签。
            minimumHeight = dp(64)
            addView(box, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56), Gravity.BOTTOM))

            labelView.apply {
                text = label
                setTextColor(OnSurfaceVariant)
                includeFontPadding = false
                maxLines = 1
                gravity = Gravity.CENTER_VERTICAL
            }
            addView(labelView, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(16)))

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
            labelView.setTextColor(if (edit.hasFocus()) Primary else OnSurfaceVariant)
            val floated = edit.hasFocus() || edit.text.isNotEmpty()
            if (floated == floatedState) {
                edit.hint = if (floated && edit.text.isEmpty()) placeholder else null
                return
            }
            floatedState = floated

            labelView.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (floated) 12f else 16f)
            labelView.setPadding(if (floated) dp(4) else 0, 0, if (floated) dp(4) else 0, 0)
            labelView.setBackgroundColor(if (floated) SurfaceContainerLow else Color.TRANSPARENT)

            // 收起的标签是 16sp（行高约 21dp），必须给足高度，否则字形顶部会被裁剪。
            val labelHeight = dp(if (floated) 16 else 22)
            val params = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, labelHeight)
            params.gravity = Gravity.TOP or Gravity.START
            params.leftMargin = dp(if (floated) 12 else 16)
            // 浮起时标签中心压在边框（距字段顶 8dp）；收起时中心对齐边框盒中心（8dp + 28dp）。
            params.topMargin = if (floated) 0 else dp(25)
            labelView.layoutParams = params
            edit.hint = if (floated && edit.text.isEmpty()) placeholder else null
        }

        fun setError(value: Boolean) {
            if (errorState == value) return
            errorState = value
            box.background = borderStates()
            refreshDrawableState()
        }

        private fun borderStates(): StateListDrawable = StateListDrawable().apply {
            val normalColor = if (errorState) ErrorColor else OutlineVariant
            val focusedColor = if (errorState) ErrorColor else Primary
            addState(intArrayOf(android.R.attr.state_focused), border(focusedColor, 2))
            addState(intArrayOf(), border(normalColor, 1))
        }

        private fun border(color: Int, width: Int): GradientDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(8).toFloat()
            setColor(Color.TRANSPARENT)
            setStroke(dp(width), color)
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
            background = textButtonRipple()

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
            val interactive = enabledState && !loading
            isClickable = interactive
            // 必须同时置为 disabled：只改 clickable 时 RippleDrawable 仍会响应按压，
            // 出现 syncx 没有的「禁用按钮也能弹出波纹」。
            isEnabled = interactive
        }

        // M3 TextButton 的 bounded ripple：波纹裁在 40dp 胶囊内，颜色取 primary 12%，
        // 不能再用 selectableItemBackgroundBorderless，否则波纹会溢出并叠到相邻按钮上。
        private fun textButtonRipple(): RippleDrawable {
            val mask = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(20).toFloat()
                setColor(Color.WHITE)
            }
            val rippleColor = Color.argb(31, Color.red(Primary), Color.green(Primary), Color.blue(Primary))
            return RippleDrawable(ColorStateList.valueOf(rippleColor), null, mask)
        }

        private fun dp(value: Int): Int = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics,
        ).toInt()
    }

    // androidx material3 Button 的原生实现（46dp 胶囊）：
    // Outlined：1dp outline、透明底、14sp/500 onBackground；Filled：primary 底、白字。
    // loading 时文案换成 24dp CircularProgressIndicator，busy 期间按钮 disabled。
    private class PillButton(
        private val activity: Activity,
        private val text: String,
        private val filled: Boolean,
        loading: Boolean,
        enabled: Boolean,
        private val onClick: () -> Unit,
    ) : FrameLayout(activity) {

        private val label = TextView(activity)
        private val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleSmall)
        private var loadingState = loading
        private var enabledState = enabled

        init {
            isClickable = true
            isEnabled = enabledState && !loadingState
            background = rippleBackground(enabledState)

            label.text = text
            label.apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Medium
                gravity = Gravity.CENTER
                includeFontPadding = false
                letterSpacing = 0.0179f
                setTextColor(contentColor(enabled))
            }
            addView(label, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

            progress.apply {
                isIndeterminate = true
                visibility = if (loadingState) View.VISIBLE else View.GONE
                indeterminateTintList = ColorStateList.valueOf(contentColor(enabled))
            }
            addView(progress, LayoutParams(dp(24), dp(24), Gravity.CENTER))

            label.visibility = if (loadingState) View.INVISIBLE else View.VISIBLE
            alpha = if (enabledState) 1f else 1f

            setOnClickListener {
                if (enabledState && !loadingState) {
                    onClick.invoke()
                }
            }
        }

        private fun contentColor(enabled: Boolean): Int = when {
            !enabled -> DisabledContent
            filled -> Color.WHITE
            else -> OnSurface
        }

        private fun backgroundFor(enabled: Boolean): GradientDrawable {
            val shape = GradientDrawable().apply {
                this.shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(23).toFloat()
            }
            if (filled) {
                shape.setColor(if (enabled) Primary else Color.argb(31, 27, 27, 27))
            } else {
                shape.setColor(Color.TRANSPARENT)
                shape.setStroke(dp(1), if (enabled) Outline else Color.argb(31, 27, 27, 27))
            }
            return shape
        }

        // M3 Button 的按压波纹被裁在 46dp 胶囊内；禁用时 isEnabled=false，波纹不响应。
        private fun rippleBackground(enabled: Boolean): RippleDrawable {
            val mask = GradientDrawable().apply {
                this.shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(23).toFloat()
                setColor(Color.WHITE)
            }
            val rippleColor = if (filled) {
                Color.argb(31, 255, 255, 255)
            } else {
                Color.argb(31, Color.red(OnSurface), Color.green(OnSurface), Color.blue(OnSurface))
            }
            return RippleDrawable(ColorStateList.valueOf(rippleColor), backgroundFor(enabled), mask)
        }

        private fun dp(value: Int): Int = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics,
        ).toInt()
    }

    // androidx material3 Switch 的原生实现：52dp x 32dp 轨道、28dp 滑块，
    // 选中时轨道 primary、滑块 onPrimary，未选中轨道 surfaceVariant、滑块 onSurfaceVariant。
    private class SwitchToggle(activity: Activity) : View(activity) {

        private var checkedState: Boolean = true
        val checked: Boolean get() = checkedState
        var onToggle: ((Boolean) -> Unit)? = null
        private var fraction: Float = 1f
        private var animator: ValueAnimator? = null

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            isClickable = true
            contentDescription = l("开关", "Switch")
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
        private val snackbarView = TextView(activity)
        private var snackbarHide: Runnable? = null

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

            // M3 Snackbar：inverseSurface 底、14sp、4dp 圆角、离底 16dp。
            snackbarView.apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(Color.parseColor("#F4EFF4"))
                includeFontPadding = false
                setPadding(dp(16), dp(14), dp(16), dp(14))
                background = GradientDrawable().apply {
                    cornerRadius = dp(4).toFloat()
                    setColor(Color.parseColor("#313033"))
                }
                elevation = dp(6).toFloat()
                visibility = View.GONE
            }
            root.addView(
                snackbarView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
                ).apply {
                    leftMargin = dp(16)
                    rightMargin = dp(16)
                    bottomMargin = dp(16)
                },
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

        fun isShowing(): Boolean = runCatching { dialog.isShowing }.getOrDefault(false)

        fun postDelayed(runnable: Runnable, delayMillis: Long) {
            root.postDelayed(runnable, delayMillis)
        }

        fun removeCallbacks(runnable: Runnable) {
            root.removeCallbacks(runnable)
        }

        fun reset() {
            content.removeAllViews()
        }

        fun snackbar(message: String) {
            if (message.isBlank()) return
            snackbarHide?.let { snackbarView.removeCallbacks(it) }
            snackbarView.text = message
            snackbarView.visibility = View.VISIBLE
            snackbarView.alpha = 1f
            val hide = Runnable {
                snackbarView.animate().alpha(0f).setDuration(180).withEndAction {
                    snackbarView.visibility = View.GONE
                }.start()
            }
            snackbarHide = hide
            snackbarView.postDelayed(hide, 4000)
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

        private var statusView: TextView? = null

        // 状态区：14sp 状态行（生效时 primary）；远程位置 13sp onSurfaceVariant。
        // 文案与 syncx 的 StatusBlock 一致：优先显示 live CloudSyncStatus，其次回退到最近同步时间。
        fun status(
            active: Boolean,
            remote: String,
            statusText: String,
        ) {
            val column = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), 0, dp(16), 0)
            }

            val status = TextView(activity).apply {
                text = statusText
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(if (active) Primary else OnSurfaceVariant)
                includeFontPadding = false
            }
            statusView = status
            column.addView(status)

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

        // 只更新状态文字，不重建整页：否则点击「立即同步」时按钮会被立刻替换，按压反馈会被打断。
        fun updateStatus(statusText: String, active: Boolean) {
            statusView?.let {
                it.text = statusText
                it.setTextColor(if (active) Primary else OnSurfaceVariant)
            }
        }

        // 按钮区：与 syncx 的 BackupActionsBlock / ActionsBlock 一致。
        // 未激活：整宽「立即备份」+ 8dp + 整宽「云端文件管理」；激活时两个 weight=1 按钮。
        // 启用/停用单独一块，padding horizontal 16 / vertical 16。
        fun actions(
            active: Boolean,
            backupBusy: Boolean,
            actionBusy: String?,
            onBackupNow: () -> Unit,
            onSyncNow: () -> Unit,
            onCloudFiles: () -> Unit,
            onEnable: () -> Unit,
            onDisable: () -> Unit,
        ) {
            val backupEnabled = !backupBusy
            val actionsEnabled = actionBusy == null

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
                    PillButton(
                        activity = activity,
                        text = l("立即备份", "Back up now"),
                        filled = false,
                        loading = backupBusy,
                        enabled = backupEnabled,
                        onClick = onBackupNow,
                    ),
                    LinearLayout.LayoutParams(0, dp(46), 1f),
                )
                row.addView(
                    View(activity),
                    LinearLayout.LayoutParams(dp(8), dp(1)),
                )
                row.addView(
                    PillButton(
                        activity = activity,
                        text = l("立即同步", "Sync now"),
                        filled = false,
                        loading = false,
                        enabled = backupEnabled,
                        onClick = onSyncNow,
                    ),
                    LinearLayout.LayoutParams(0, dp(46), 1f),
                )
                block.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            } else {
                block.addView(
                    PillButton(
                        activity = activity,
                        text = l("立即备份", "Back up now"),
                        filled = false,
                        loading = backupBusy,
                        enabled = backupEnabled,
                        onClick = onBackupNow,
                    ),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)),
                )
            }

            block.addView(
                PillButton(
                    activity = activity,
                    text = l("云端文件管理", "Cloud file management"),
                    filled = false,
                    loading = false,
                    enabled = backupEnabled,
                    onClick = onCloudFiles,
                ),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)).apply {
                    topMargin = dp(8)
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
                        text = l("停用同步", "Disable sync")
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTextColor(Primary)
                        typeface = Medium
                        gravity = Gravity.CENTER
                        isClickable = actionsEnabled
                        isEnabled = actionsEnabled
                        alpha = if (actionsEnabled) 1f else 0.38f
                        setBackgroundResource(selectableItemBackground())
                        setOnClickListener { if (actionsEnabled) onDisable() }
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)),
                )
            } else {
                actionBlock.addView(
                    PillButton(
                        activity = activity,
                        text = l("启用同步", "Enable sync"),
                        filled = true,
                        loading = actionBusy == "enable",
                        enabled = actionsEnabled,
                        onClick = onEnable,
                    ),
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

            card.addView(
                tableRow(
                    l("存储协议", "Storage protocol"),
                    l("状态", "Status"),
                    l("最近一次同步", "Last sync"),
                    header = true,
                    12,
                ),
            )
            card.addView(divider())
            rows.forEachIndexed { index, row ->
                card.addView(
                    tableRow(
                        protocol = row.first,
                        status = if (row.second) t(R.string.syncx_status_active) else t(R.string.syncx_status_inactive),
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

    // 与 syncx 的 syncErrorMessage 对应；密码解密错误不显示错误，回到「等待同步」由密码弹窗处理。
    private fun syncErrorMessage(name: String?): String? = when (name) {
        "AuthFailure", "CredentialsNotFound", "GoogleAuthFailure", "GoogleUserPermissionDenied" ->
            t(R.string.syncx_error_auth)
        "NetworkUnavailable", "GooglePlayServicesUnavailable" -> t(R.string.syncx_error_network)
        "HttpApiFailure" -> t(R.string.syncx_error_http)
        "FileNotFound", "NotFound" -> t(R.string.syncx_error_not_found)
        "Configuration" -> t(R.string.syncx_error_configuration)
        "DecryptNoPassword", "DecryptWrongPassword", "DecryptUnknownFailure" -> null
        else -> t(R.string.syncx_error_unknown)
    }

    // 相对时间：与 MdtLocale.formatDuration 的展示口径一致。
    private fun formatRelative(millis: Long): String {
        if (millis <= 0L) {
            return SyncxStrings.resolve(R.string.syncx_status_waiting)
        }

        val diff = System.currentTimeMillis() - millis
        if (diff < TimeUnit.MINUTES.toMillis(1)) {
            return SyncxStrings.getQuantity(R.plurals.past_duration_seconds, 1)
                ?: l("刚刚", "Just now")
        }

        val minutes = TimeUnit.MILLISECONDS.toMinutes(diff)
        if (minutes < 60) {
            return SyncxStrings.getQuantity(R.plurals.past_duration_minutes, minutes.toInt())
                ?: "$minutes 分钟前"
        }

        val hours = TimeUnit.MILLISECONDS.toHours(diff)
        if (hours < 24) {
            return SyncxStrings.getQuantity(R.plurals.past_duration_hours, hours.toInt())
                ?: "$hours 小时前"
        }

        val days = TimeUnit.MILLISECONDS.toDays(diff)
        return SyncxStrings.getQuantity(R.plurals.past_duration_days, days.toInt())
            ?: "$days 天前"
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
