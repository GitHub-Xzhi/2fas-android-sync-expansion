package com.twofasapp.feature.syncx.navigation

import androidx.compose.runtime.Composable
import com.twofasapp.feature.syncx.ui.SyncxBackupSettingsScreen
import com.twofasapp.feature.syncx.ui.SyncxSettingsScreen

// provider 来自备份页入口，只决定默认展示哪一组表单。
@Composable
fun SyncxSettingsRoute(
    provider: String,
) {
    SyncxSettingsScreen(provider = provider)
}

// 扩展同步自己的设置页，不复用上游 Google Drive 页面。
@Composable
fun SyncxBackupSettingsRoute() {
    SyncxBackupSettingsScreen()
}
