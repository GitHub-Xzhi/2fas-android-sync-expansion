package com.twofasapp.syncxhook.hook

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composer
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.twofasapp.core.design.MdtIcons
import com.twofasapp.core.design.feature.settings.OptionEntry
import com.twofasapp.core.design.feature.settings.OptionHeader
import com.twofasapp.syncxhook.R

// 注入到官方备份页的扩展同步区块：
// 「其他同步方式」标题 + WebDAV/S3 配置行 + 同步设置入口（对齐变体 BackupScreen）。
// 由 UiEntryHook 在宿主 OptionHeader("本地备份") 渲染前调用，复用宿主设计组件。
@Composable
fun InjectedBackupSection(composer: Composer, changed: Int) {
    val context = LocalContext.current
    val moduleContext = remember(context) { moduleContext(context) }

    OptionHeader(text = moduleContext.getString(R.string.syncx_entry_header))

    OptionEntry(
        title = moduleContext.getString(R.string.syncx_entry_webdav_title),
        subtitle = moduleContext.getString(R.string.syncx_backup_entry_subtitle),
        icon = MdtIcons.CloudUpload,
        onClick = { openModuleScreen(context, "com.twofasapp.syncxhook.ui.SettingsActivity", "provider", "WEBDAV") },
    )

    OptionEntry(
        title = moduleContext.getString(R.string.syncx_entry_s3_title),
        subtitle = moduleContext.getString(R.string.syncx_backup_entry_subtitle),
        icon = MdtIcons.CloudUpload,
        onClick = { openModuleScreen(context, "com.twofasapp.syncxhook.ui.SettingsActivity", "provider", "S3") },
    )

    OptionEntry(
        title = moduleContext.getString(R.string.syncx_settings_title),
        icon = MdtIcons.Settings,
        onClick = { openModuleScreen(context, "com.twofasapp.syncxhook.ui.BackupSettingsActivity", null, null) },
    )
}

// 读取模块 App 的资源：跟随宿主当前语言，保证注入文案与官方界面一致。
private fun moduleContext(context: Context): Context {
    return context.createPackageContext("com.twofasapp.syncxhook", 0)
}

private fun openModuleScreen(context: Context, className: String, extraKey: String?, extraValue: String?) {
    runCatching {
        val intent = Intent().apply {
            setClassName("com.twofasapp.syncxhook", className)
            if (extraKey != null && extraValue != null) {
                putExtra(extraKey, extraValue)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        context.startActivity(intent)
    }
}
