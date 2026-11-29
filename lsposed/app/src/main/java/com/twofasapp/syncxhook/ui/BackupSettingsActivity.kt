package com.twofasapp.syncxhook.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.twofasapp.feature.syncx.data.SyncxConfigStore
import com.twofasapp.syncxhook.config.ConfigContracts
import com.twofasapp.syncxhook.config.SnapshotStatusSource
import com.twofasapp.syncxhook.config.SyncxSnapshotRepo
import kotlinx.coroutines.Dispatchers

// 模块 App 内的扩展同步设置页：只负责装配界面与下发命令，
// 内容见 SyncxBackupSettingsScreen（宿主进程内渲染同一份 Composable）。
class BackupSettingsActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                val appContext = applicationContext

                SyncxBackupSettingsScreen(
                    configStore = remember { SyncxConfigStore(appContext, Dispatchers.IO) },
                    statusSource = remember { SnapshotStatusSource(SyncxSnapshotRepo(appContext)) },
                    text = remember { SyncxText.forModule(appContext) },
                    onSyncNow = { password -> sendCommand(ConfigContracts.COMMAND_SYNC_NOW, password) },
                    onWipe = { sendCommand(ConfigContracts.COMMAND_WIPE_SYNCX, null) },
                    onBack = { finish() },
                )
            }
        }
    }

    // 模块 App 无法直接调用官方 2FAS 的仓库层，命令经显式广播交给宿主进程执行。
    private fun sendCommand(command: String, password: String?) {
        val intent = Intent(ConfigContracts.COMMAND_ACTION).apply {
            setPackage("com.twofasapp")
            putExtra(ConfigContracts.EXTRA_COMMAND, command)
            if (password != null) {
                putExtra(ConfigContracts.EXTRA_PASSWORD, password)
            }
        }

        sendBroadcast(intent)
    }
}
