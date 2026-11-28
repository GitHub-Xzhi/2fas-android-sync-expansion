package com.twofasapp.syncxhook.hook

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.twofasapp.feature.syncx.data.SyncxProvider
import com.twofasapp.syncxhook.HostState
import com.twofasapp.syncxhook.ui.SyncxBackupSettingsScreen
import com.twofasapp.syncxhook.ui.SyncxSettingsScreen
import com.twofasapp.syncxhook.ui.SyncxText

// 备份页注入入口的路由状态：点击入口后由官方 App 进程内渲染对应界面。
object HostOverlayState {

    const val None = ""
    const val WebDav = "webdav"
    const val S3 = "s3"
    const val Settings = "settings"

    var route by mutableStateOf(None)
        private set

    val isOpen: Boolean get() = route != None

    fun open(target: String) {
        route = target
    }

    fun close() {
        route = None
    }
}

// 在官方 App 进程内全屏渲染扩展同步界面。
// 配置读写走 ContentResolver 桥接（HostState.hookConfigStore），
// 状态与命令直连宿主 Koin 的仓库层，不经过模块 App 跳转。
@Composable
fun HostSyncxOverlay(route: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val text = remember(context) { SyncxText(moduleContext(context)) }
    val configStore = HostState.hookConfigStore ?: return

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding(),
            color = MaterialTheme.colorScheme.background,
        ) {
            when (route) {
                HostOverlayState.WebDav -> SyncxSettingsScreen(
                    provider = SyncxProvider.WEBDAV,
                    configStore = configStore,
                    text = text,
                    onBack = onClose,
                )

                HostOverlayState.S3 -> SyncxSettingsScreen(
                    provider = SyncxProvider.S3,
                    configStore = configStore,
                    text = text,
                    onBack = onClose,
                )

                HostOverlayState.Settings -> SyncxBackupSettingsScreen(
                    configStore = configStore,
                    statusSource = remember { HostStatusSource() },
                    text = text,
                    onSyncNow = { password -> HostCommands.syncNow(password) },
                    onWipe = { HostCommands.wipeSyncx() },
                    onBack = onClose,
                )
            }
        }
    }
}

// 文案资源来自模块 App 的包资源，随宿主当前语言解析。
private fun moduleContext(context: Context): Context {
    return context.createPackageContext(ModulePackage, 0)
}

private const val ModulePackage = "com.twofasapp.syncxhook"
