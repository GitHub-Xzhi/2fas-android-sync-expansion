package com.twofasapp.syncxhook.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.twofasapp.feature.syncx.data.SyncxConfigStore
import com.twofasapp.feature.syncx.data.SyncxProvider
import kotlinx.coroutines.Dispatchers

// 模块 App 内的 WebDAV/S3 配置页：只负责装配界面，内容见 SyncxSettingsScreen。
// 宿主进程内的同名界面由注入层直接渲染同一份 Composable。
class SettingsActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val providerName = intent.getStringExtra(ExtraProvider) ?: SyncxProvider.WEBDAV.name
        val provider = runCatching { SyncxProvider.valueOf(providerName) }.getOrDefault(SyncxProvider.WEBDAV)

        setContent {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                SyncxSettingsScreen(
                    provider = provider,
                    configStore = remember { SyncxConfigStore(applicationContext, Dispatchers.IO) },
                    text = remember { SyncxText.forModule(applicationContext) },
                    onBack = { finish() },
                )
            }
        }
    }

    private companion object {
        const val ExtraProvider = "provider"
    }
}
