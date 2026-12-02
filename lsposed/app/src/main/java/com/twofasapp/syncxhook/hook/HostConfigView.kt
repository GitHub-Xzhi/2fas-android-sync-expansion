package com.twofasapp.syncxhook.hook

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.twofasapp.feature.syncx.data.SyncxConfig
import com.twofasapp.feature.syncx.data.SyncxBackupFileName
import com.twofasapp.feature.syncx.data.SyncxProvider
import com.twofasapp.syncxhook.HostState
import com.twofasapp.syncxhook.config.HookConfigStore
import kotlinx.coroutines.runBlocking
import java.util.concurrent.TimeUnit

// 官方 App 进程内的扩展同步界面。
// 版式按 syncx 变体（feature/syncx/ui）的数值实现：
// 64dp TopAppBar（20sp/500 标题）、红色 14sp/500 分区标题、56dp 行（24dp 图标 + 16sp 标题 + 14sp 副标题）、
// 46dp 胶囊按钮（1dp #767680 描边，14sp/500 文案），页面底色 #F4F4F4。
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
            EditorPage(activity, provider, config) { updated ->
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

    // ---------- 配置编辑页（沿用表单，供行点击进入） ----------

    private class EditorPage(
        private val activity: Activity,
        private val provider: SyncxProvider,
        private val config: SyncxConfig,
        private val onSave: (SyncxConfig) -> Unit,
    ) {
        private val page = Page(
            activity = activity,
            title = if (provider == SyncxProvider.WEBDAV) "WebDAV 设置" else "S3 设置",
        )

        fun show() {
            page.header(text = "配置", first = true)

            if (provider == SyncxProvider.WEBDAV) {
                val url = page.field("服务器地址", config.webDav.serverUrl, "https://example.com/remote.php/dav")
                val user = page.field("用户名", config.webDav.username)
                val pass = page.field("密码", config.webDav.password, secret = true)
                val dir = page.field("目录", config.webDav.directory)

                page.buttonRow(
                    leftText = "取消",
                    rightText = "保存",
                    onLeft = { page.dismiss() },
                    onRight = {
                        onSave(
                            config.copy(
                                webDav = config.webDav.copy(
                                    serverUrl = url.text.toString().trim(),
                                    username = user.text.toString().trim(),
                                    password = pass.text.toString(),
                                    directory = dir.text.toString().trim(),
                                ),
                            ),
                        )
                        page.dismiss()
                    },
                )
            } else {
                val endpoint = page.field("Endpoint", config.s3.endpoint, "https://s3.example.com")
                val region = page.field("Region", config.s3.region)
                val bucket = page.field("Bucket", config.s3.bucket)
                val prefix = page.field("Prefix", config.s3.prefix)
                val access = page.field("Access Key", config.s3.accessKey)
                val secret = page.field("Secret Key", config.s3.secretKey, secret = true)

                page.buttonRow(
                    leftText = "取消",
                    rightText = "保存",
                    onLeft = { page.dismiss() },
                    onRight = {
                        onSave(
                            config.copy(
                                s3 = config.s3.copy(
                                    endpoint = endpoint.text.toString().trim(),
                                    region = region.text.toString().trim(),
                                    bucket = bucket.text.toString().trim(),
                                    prefix = prefix.text.toString().trim(),
                                    accessKey = access.text.toString().trim(),
                                    secretKey = secret.text.toString().trim(),
                                ),
                            ),
                        )
                        page.dismiss()
                    },
                )
            }

            page.attach()
        }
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

            val padH = dp(16)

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

        // 表单字段：标签 13sp onSurfaceVariant，输入框下划线 1dp outline。
        fun field(label: String, value: String, hint: String = "", secret: Boolean = false): EditText {
            content.addView(
                TextView(activity).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(OnSurfaceVariant)
                    includeFontPadding = false
                    setPadding(dp(16), dp(16), dp(16), dp(4))
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )

            val input = EditText(activity).apply {
                setText(value)
                this.hint = hint
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextColor(OnSurface)
                setSingleLine(true)
                setPadding(dp(16), dp(8), dp(16), dp(8))
                background = GradientDrawable().apply {
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(1), Outline)
                }
                if (secret) {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
            }
            content.addView(
                input,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    leftMargin = dp(16)
                    rightMargin = dp(16)
                },
            )
            return input
        }

        fun buttonRow(leftText: String, rightText: String, onLeft: () -> Unit, onRight: () -> Unit) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(24), dp(16), 0)
            }
            row.addView(
                outlinedButton(leftText, onLeft),
                LinearLayout.LayoutParams(0, dp(46), 1f),
            )
            row.addView(View(activity), LinearLayout.LayoutParams(dp(8), dp(1)))
            row.addView(
                filledButton(rightText, onRight),
                LinearLayout.LayoutParams(0, dp(46), 1f),
            )
            content.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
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

    private val Medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val NormalTypeface: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    private val Bold: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
}
