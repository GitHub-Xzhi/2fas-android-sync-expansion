package com.twofasapp.syncxhook.hook

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.twofasapp.feature.syncx.data.SyncxConfig
import com.twofasapp.syncxhook.HostState
import com.twofasapp.syncxhook.config.HookConfigStore
import kotlinx.coroutines.runBlocking

// 官方 App 进程内的扩展同步配置界面。
// 宿主 dex 的 Compose 组件类被 R8 重命名，模块的 Composable 无法在其中执行，
// 因此配置页也使用原生 View，直接读写宿主的 syncx_config.json。
internal object HostConfigView {

    enum class Provider { WebDav, S3 }

    fun show(activity: Activity, provider: Provider) {
        when (provider) {
            Provider.WebDav -> showWebDav(activity)
            Provider.S3 -> showS3(activity)
        }
    }

    // 注入行的点击回调入口：从当前宿主 Activity 上打开配置页。
    fun showFor(provider: Provider) {
        val activity = HostState.currentActivity?.get() ?: return
        activity.runOnUiThread { show(activity, provider) }
    }

    private fun showWebDav(activity: Activity) {
        val store = store(activity)
        val config = store.refresh()
        val webDav = config.webDav

        val page = Page(activity, "WebDAV 同步")
        val serverUrl = page.field("服务器地址", webDav.serverUrl, hint = "https://example.com/remote.php/dav")
        val username = page.field("用户名", webDav.username)
        val password = page.field("密码", webDav.password, password = true)
        val directory = page.field("同步目录", webDav.directory)
        val useHttps = page.toggle("使用 HTTPS", webDav.useHttps)
        val enabled = page.toggle("启用 WebDAV 同步", config.webDavEnabled)

        page.action("保存") {
            val updated = config.copy(
                webDavEnabled = enabled.isChecked,
                enabled = enabled.isChecked || config.enabled,
                webDav = webDav.copy(
                    serverUrl = serverUrl.text.toString().trim(),
                    username = username.text.toString().trim(),
                    password = password.text.toString(),
                    directory = directory.text.toString().trim(),
                    useHttps = useHttps.isChecked,
                ),
            )
            persist(activity, store, updated, page)
        }

        page.attach()
    }

    private fun showS3(activity: Activity) {
        val store = store(activity)
        val config = store.refresh()
        val s3 = config.s3

        val page = Page(activity, "S3 同步")
        val endpoint = page.field("服务端点", s3.endpoint, hint = "https://s3.example.com")
        val region = page.field("区域", s3.region)
        val bucket = page.field("存储桶", s3.bucket)
        val prefix = page.field("路径前缀", s3.prefix)
        val accessKey = page.field("Access Key", s3.accessKey)
        val secretKey = page.field("Secret Key", s3.secretKey, password = true)
        val pathStyle = page.toggle("路径风格访问", s3.pathStyle)
        val useHttps = page.toggle("使用 HTTPS", s3.useHttps)
        val enabled = page.toggle("启用 S3 同步", config.s3Enabled)

        page.action("保存") {
            val updated = config.copy(
                s3Enabled = enabled.isChecked,
                enabled = enabled.isChecked || config.enabled,
                s3 = s3.copy(
                    endpoint = endpoint.text.toString().trim(),
                    region = region.text.toString().trim(),
                    bucket = bucket.text.toString().trim(),
                    prefix = prefix.text.toString().trim(),
                    accessKey = accessKey.text.toString().trim(),
                    secretKey = secretKey.text.toString().trim(),
                    pathStyle = pathStyle.isChecked,
                    useHttps = useHttps.isChecked,
                ),
            )
            persist(activity, store, updated, page)
        }

        page.attach()
    }

    private fun persist(activity: Activity, store: HookConfigStore, config: SyncxConfig, page: Page) {
        runCatching { runBlocking { store.save(config) } }
            .onFailure { Toast.makeText(activity, "保存失败：${it.message}", Toast.LENGTH_LONG).show() }
            .onSuccess {
                Toast.makeText(activity, "已保存", Toast.LENGTH_SHORT).show()
                page.detach()
            }
    }

    private fun store(activity: Activity): HookConfigStore =
        HostState.hookConfigStore ?: HookConfigStore(activity.applicationContext)

    // 覆盖在 Activity 内容之上的一页原生 View。
    private class Page(private val activity: Activity, private val title: String) {

        private val content = activity.findViewById<ViewGroup>(android.R.id.content)
        private val root = FrameLayout(activity)
        private val form = LinearLayout(activity)

        init {
            root.setBackgroundColor(Color.WHITE)

            val column = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.WHITE)
                setPadding(0, statusBarHeight(), 0, 0)
            }

            val header = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(10), dp(16), dp(10))
            }
            header.addView(
                Button(activity).apply {
                    text = "←"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                    setBackgroundColor(Color.TRANSPARENT)
                    setTextColor(Color.parseColor("#D32F2F"))
                    setOnClickListener { detach() }
                },
                LinearLayout.LayoutParams(dp(52), dp(44)),
            )
            header.addView(
                TextView(activity).apply {
                    text = this@Page.title
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(Color.parseColor("#1F1F1F"))
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            column.addView(header)

            form.orientation = LinearLayout.VERTICAL
            form.setPadding(dp(20), 0, dp(20), dp(24))

            val scroll = ScrollView(activity).apply { isFillViewport = true }
            scroll.addView(form, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            column.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

            root.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

        fun field(label: String, value: String, password: Boolean = false, hint: String = ""): EditText {
            form.addView(
                TextView(activity).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(Color.parseColor("#8A8A8A"))
                    setPadding(0, dp(14), 0, dp(4))
                },
            )

            val input = EditText(activity).apply {
                setText(value)
                this.hint = hint
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setSingleLine(true)
                if (password) {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
            }
            form.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return input
        }

        fun toggle(label: String, checked: Boolean): Switch {
            val toggle = Switch(activity).apply {
                text = label
                isChecked = checked
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setPadding(0, dp(10), 0, dp(4))
            }
            form.addView(toggle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return toggle
        }

        fun action(label: String, onClick: () -> Unit) {
            form.addView(
                Button(activity).apply {
                    text = label
                    setTextColor(Color.WHITE)
                    setBackgroundColor(Color.parseColor("#D32F2F"))
                    setOnClickListener { onClick() }
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)).apply { topMargin = dp(24) },
            )
        }

        fun attach() {
            if (root.parent != null) {
                return
            }
            content.addView(
                root,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
            root.bringToFront()
            root.elevation = 32f
        }

        fun detach() {
            content.removeView(root)
        }

        private fun dp(value: Int): Int =
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), activity.resources.displayMetrics).toInt()

        private fun statusBarHeight(): Int {
            val resId = activity.resources.getIdentifier("status_bar_height", "dimen", "android")
            return if (resId > 0) activity.resources.getDimensionPixelSize(resId) else dp(24)
        }
    }
}
