package com.twofasapp.syncxhook.hook

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.twofasapp.syncxhook.R
import com.twofasapp.syncxhook.ui.SyncxText

// 官方备份页的扩展同步区块（原生 View 实现）。
//
// 不能用 Compose：宿主 dex 里 Material3 / Foundation 的组件类被 R8 重命名，
// 模块自绘的 Composable 在宿主组合中既找不到这些组件、也无法与宿主 Composer 共用同一套类。
// 原生 View 与宿主 Compose 只在 View 树层面接触，因此可以安全地叠在页面内。
// 外观对齐 syncx 版：页面同色底、红色分区标题、红色线条图标、标题加灰色副标题。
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
            setBackgroundColor(Color.TRANSPARENT)
        }

        root.addView(
            TextView(context).apply {
                this.text = text.get(R.string.syncx_entry_header)
                setTextColor(AccentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 6))
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )

        root.addView(
            row(
                context = context,
                icon = SyncxIcons.cloud(AccentColor),
                title = text.get(R.string.syncx_entry_webdav_title),
                subtitle = text.get(R.string.syncx_backup_entry_subtitle),
                onClick = onWebDav,
            ),
        )
        root.addView(
            row(
                context = context,
                icon = SyncxIcons.cloud(AccentColor),
                title = text.get(R.string.syncx_entry_s3_title),
                subtitle = text.get(R.string.syncx_backup_entry_subtitle),
                onClick = onS3,
            ),
        )
        root.addView(
            row(
                context = context,
                icon = SyncxIcons.gear(AccentColor),
                title = text.get(R.string.syncx_settings_title),
                subtitle = null,
                onClick = onSettings,
            ),
        )

        return root
    }

    private fun row(
        context: Context,
        icon: Drawable,
        title: String,
        subtitle: String?,
        onClick: () -> Unit,
    ): View {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 16), dp(context, 10), dp(context, 16), dp(context, 10))
            isClickable = true
            isFocusable = true
            setBackgroundResource(selectableBackground(context))
            setOnClickListener { onClick() }
        }

        container.addView(
            ImageView(context).apply { setImageDrawable(icon) },
            LinearLayout.LayoutParams(dp(context, 26), dp(context, 26)),
        )

        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 16), 0, 0, 0)
        }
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
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setPadding(0, dp(context, 2), 0, 0)
                },
            )
        }
        container.addView(column, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        return container
    }

    private fun selectableBackground(context: Context): Int {
        val value = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, value, true)
        return value.resourceId
    }

    private fun dp(context: Context, value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), context.resources.displayMetrics).toInt()

    private val PageBackground = Color.parseColor("#F7F7F8")
    private val AccentColor = Color.parseColor("#FF4B4B")
    private val TitleColor = Color.parseColor("#1A1A1A")
    private val SubtitleColor = Color.parseColor("#9E9E9E")
}
