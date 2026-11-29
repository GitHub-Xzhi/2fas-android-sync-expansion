package com.twofasapp.syncxhook.hook

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import com.twofasapp.syncxhook.R
import com.twofasapp.syncxhook.ui.SyncxText

// 官方备份页的扩展同步区块（原生 View 实现）。
//
// 不能用 Compose：宿主 dex 里 Material3 / Foundation 的组件类被 R8 重命名，
// 模块自绘的 Composable 在宿主组合中既找不到这些组件、也无法与宿主 Composer 共用同一套类。
// 原生 View 与宿主 Compose 只在 View 树层面接触，因此可以安全地叠在页面内。
internal object HostSectionView {

    fun build(
        context: Context,
        onWebDav: () -> Unit,
        onS3: () -> Unit,
        onSettings: () -> Unit,
    ): View {
        val text = SyncxText.forHost()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(context, 20), dp(context, 10), dp(context, 20), dp(context, 10))
        }

        root.addView(
            TextView(context).apply {
                this.text = text.get(R.string.syncx_entry_header)
                setTextColor(HeaderColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTypeface(typeface, Typeface.BOLD)
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(context, 8)
                bottomMargin = dp(context, 2)
            },
        )

        root.addView(row(context, "☁️", text.get(R.string.syncx_entry_webdav_title), text.get(R.string.syncx_backup_entry_subtitle), onWebDav))
        root.addView(row(context, "🪣", text.get(R.string.syncx_entry_s3_title), text.get(R.string.syncx_backup_entry_subtitle), onS3))
        root.addView(row(context, "⚙️", text.get(R.string.syncx_settings_title), null, onSettings))

        return root
    }

    private fun row(
        context: Context,
        icon: String,
        title: String,
        subtitle: String?,
        onClick: () -> Unit,
    ): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(context, 10), 0, dp(context, 10))
            isClickable = true
            setOnClickListener { onClick() }
        }

        row.addView(
            TextView(context).apply {
                text = icon
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            },
            LinearLayout.LayoutParams(dp(context, 36), WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_VERTICAL
            },
        )

        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(
            TextView(context).apply {
                text = title
                setTextColor(TitleColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            },
        )
        if (subtitle != null) {
            column.addView(
                TextView(context).apply {
                    text = subtitle
                    setTextColor(SubtitleColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                },
            )
        }
        row.addView(column, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        return row
    }

    private fun dp(context: Context, value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), context.resources.displayMetrics).toInt()

    private val HeaderColor = Color.parseColor("#D32F2F")
    private val TitleColor = Color.parseColor("#1F1F1F")
    private val SubtitleColor = Color.parseColor("#8A8A8A")
}
