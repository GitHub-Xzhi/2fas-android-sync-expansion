package com.twofasapp.syncxhook.hook

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composer
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.twofasapp.syncxhook.R
import com.twofasapp.syncxhook.ui.SyncxText

// 注入到官方备份页的扩展同步区块：
// 「其他同步方式」标题 + WebDAV/S3 配置行 + 同步设置入口（对齐变体 BackupScreen）。
// 官方组件 OptionEntry 在 dex 中被值类修饰为 OptionEntry-vHF1ZBI，无法按原名调用，
// 因此这里用 Material3 自绘同款列表项，只依赖宿主 Compose 主题。
// 由 UiEntryHook 在宿主 OptionHeader("文件备份") 渲染前调用。
@Composable
fun InjectedBackupSection(composer: Composer, changed: Int) {
    val text = remember { SyncxText.forHost() }

    Column(modifier = Modifier.fillMaxWidth()) {
        InjectionHeader(text = text.get(R.string.syncx_entry_header))

        InjectionRow(
            title = text.get(R.string.syncx_entry_webdav_title),
            subtitle = text.get(R.string.syncx_backup_entry_subtitle),
            onClick = { HostOverlayState.open(HostOverlayState.WebDav) },
        )

        InjectionRow(
            title = text.get(R.string.syncx_entry_s3_title),
            subtitle = text.get(R.string.syncx_backup_entry_subtitle),
            onClick = { HostOverlayState.open(HostOverlayState.S3) },
        )

        InjectionRow(
            title = text.get(R.string.syncx_settings_title),
            subtitle = null,
            onClick = { HostOverlayState.open(HostOverlayState.Settings) },
        )
    }

    // 入口点击后在宿主进程内全屏渲染扩展界面。
    if (HostOverlayState.isOpen) {
        HostSyncxOverlay(route = HostOverlayState.route, onClose = { HostOverlayState.close() })
    }
}

@Composable
private fun InjectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp),
    )
}

@Composable
private fun InjectionRow(title: String, subtitle: String?, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)

            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Text(
            text = "›",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
