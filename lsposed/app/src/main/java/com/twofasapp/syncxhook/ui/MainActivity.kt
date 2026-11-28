package com.twofasapp.syncxhook.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.twofasapp.feature.syncx.data.SyncxConfig
import com.twofasapp.feature.syncx.data.SyncxConfigStore
import com.twofasapp.feature.syncx.data.SyncxProvider
import com.twofasapp.syncxhook.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull

// 模块 App 首页：配置入口 + 同步设置 + 模块说明。
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                MainScreen()
            }
        }
    }
}

@Composable
fun MainScreen() {
    val context = LocalContext.current
    val configStore = remember { SyncxConfigStore(context.applicationContext, Dispatchers.IO) }
    var config by remember { mutableStateOf<SyncxConfig?>(null) }

    LaunchedEffect(Unit) {
        config = configStore.get()
        configStore.flow.filterNotNull().collect { config = it }
    }

    fun open(activity: Class<*>, extra: Pair<String, String>? = null) {
        val intent = Intent(context, activity)
        extra?.let { intent.putExtra(it.first, it.second) }
        context.startActivity(intent)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(R.string.syncx_entry_header),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(bottom = 8.dp),
        )

        EntryRow(
            title = stringResource(R.string.hook_provider_webdav),
            subtitle = stringResource(R.string.hook_provider_webdav_desc),
            value = stringResource(
                if (config?.isEnabled(SyncxProvider.WEBDAV) == true) R.string.syncx_status_enabled
                else R.string.syncx_status_disabled,
            ),
            onClick = { open(SettingsActivity::class.java, "provider" to SyncxProvider.WEBDAV.name) },
        )

        HorizontalDivider()

        EntryRow(
            title = stringResource(R.string.hook_provider_s3),
            subtitle = stringResource(R.string.hook_provider_s3_desc),
            value = stringResource(
                if (config?.isEnabled(SyncxProvider.S3) == true) R.string.syncx_status_enabled
                else R.string.syncx_status_disabled,
            ),
            onClick = { open(SettingsActivity::class.java, "provider" to SyncxProvider.S3.name) },
        )

        HorizontalDivider()

        EntryRow(
            title = stringResource(R.string.syncx_settings_title),
            subtitle = stringResource(R.string.syncx_backup_entry_subtitle),
            value = null,
            onClick = { open(BackupSettingsActivity::class.java) },
        )

        Spacer(Modifier.height(24.dp))

        Text(
            text = stringResource(R.string.hook_note),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun EntryRow(
    title: String,
    subtitle: String,
    value: String?,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            value?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}
