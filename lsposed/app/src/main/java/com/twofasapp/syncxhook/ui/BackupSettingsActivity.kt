package com.twofasapp.syncxhook.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.twofasapp.feature.syncx.data.SyncxConfig
import com.twofasapp.feature.syncx.data.SyncxConfigStore
import com.twofasapp.feature.syncx.data.SyncxProvider
import com.twofasapp.syncxhook.R
import com.twofasapp.syncxhook.config.ConfigContracts
import com.twofasapp.syncxhook.config.SyncxSnapshot
import com.twofasapp.syncxhook.config.SyncxSnapshotRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// 同步设置页：显示云同步状态（快照来自宿主进程），并下发「立即同步 / 删除云端备份」命令。
class BackupSettingsActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                SyncxBackupSettingsScreen(onBack = { finish() })
            }
        }
    }
}

@Composable
fun SyncxBackupSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val appContext = context.applicationContext

    val configStore = remember { SyncxConfigStore(appContext, Dispatchers.IO) }
    val snapshotRepo = remember { SyncxSnapshotRepo(appContext) }

    var config by remember { mutableStateOf<SyncxConfig?>(null) }
    var snapshot by remember { mutableStateOf<SyncxSnapshot?>(null) }

    var showPasswordDialog by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var showWipeConfirm by remember { mutableStateOf(false) }
    var commandSent by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        config = configStore.get()
        configStore.flow.filterNotNull().collect { config = it }
    }

    LaunchedEffect(Unit) {
        snapshot = snapshotRepo.reload()
        snapshotRepo.flow.collect { snapshot = it }
    }

    val anyEnabled = config?.enabledProviders()?.isNotEmpty() == true
    val activeAndSyncx = snapshot?.isSyncx == true && snapshot?.isActive == true

    fun sendCommand(command: String, passwordValue: String? = null) {
        val intent = Intent(ConfigContracts.COMMAND_ACTION).apply {
            setPackage("com.twofasapp")
            putExtra(ConfigContracts.EXTRA_COMMAND, command)
            if (passwordValue != null) {
                putExtra(ConfigContracts.EXTRA_PASSWORD, passwordValue)
            }
        }

        context.sendBroadcast(intent)
        commandSent = true
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TextButton(onClick = onBack) {
            Text(stringResource(R.string.syncx_back))
        }

        Text(
            text = stringResource(R.string.syncx_settings_title),
            style = MaterialTheme.typography.titleLarge,
        )

        HorizontalDivider()

        // 提供方状态
        StatusRow(
            label = stringResource(R.string.hook_provider_webdav),
            value = stringResource(
                if (config?.isEnabled(SyncxProvider.WEBDAV) == true) R.string.syncx_status_enabled
                else R.string.syncx_status_disabled,
            ),
        )
        StatusRow(
            label = stringResource(R.string.hook_provider_s3),
            value = stringResource(
                if (config?.isEnabled(SyncxProvider.S3) == true) R.string.syncx_status_enabled
                else R.string.syncx_status_disabled,
            ),
        )

        HorizontalDivider()

        StatusRow(
            label = stringResource(R.string.syncx_status),
            value = stringResource(
                when {
                    activeAndSyncx -> R.string.syncx_status_active
                    anyEnabled -> R.string.syncx_status_enabled
                    else -> R.string.syncx_status_disabled
                },
            ),
        )

        StatusRow(
            label = stringResource(R.string.syncx_account),
            value = snapshot?.account ?: stringResource(R.string.syncx_not_configured),
        )

        StatusRow(
            label = stringResource(R.string.syncx_last_sync),
            value = if ((snapshot?.lastSyncMillis ?: 0L) > 0) {
                formatTime(snapshot!!.lastSyncMillis)
            } else {
                stringResource(R.string.syncx_never)
            },
        )

        StatusRow(
            label = stringResource(R.string.syncx_encrypted),
            value = stringResource(if (snapshot?.encrypted == true) R.string.syncx_encrypted else R.string.syncx_plain),
        )

        StatusRow(
            label = stringResource(R.string.syncx_sync_status_label),
            value = stringResource(
                when (snapshot?.syncStatus) {
                    "Syncing" -> R.string.syncx_sync_status_syncing
                    "Synced" -> R.string.syncx_sync_status_synced
                    "Error" -> R.string.syncx_sync_status_error
                    else -> R.string.syncx_sync_status_default
                },
            ),
        )

        HorizontalDivider()

        Button(
            onClick = { showPasswordDialog = true },
            enabled = anyEnabled,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.syncx_sync_now))
        }

        OutlinedButton(
            onClick = { showWipeConfirm = true },
            enabled = anyEnabled,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.syncx_wipe))
        }

        if (commandSent) {
            Text(
                text = stringResource(R.string.syncx_cmd_sent),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        Spacer(Modifier.height(24.dp))
    }

    if (showPasswordDialog) {
        AlertDialog(
            onDismissRequest = { showPasswordDialog = false },
            title = { Text(stringResource(R.string.syncx_password_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.syncx_password_hint))
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showPasswordDialog = false
                        sendCommand(ConfigContracts.COMMAND_SYNC_NOW, password.ifBlank { null })
                    },
                ) {
                    Text(stringResource(R.string.syncx_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showPasswordDialog = false }) {
                    Text(stringResource(R.string.syncx_cancel))
                }
            },
        )
    }

    if (showWipeConfirm) {
        AlertDialog(
            onDismissRequest = { showWipeConfirm = false },
            title = { Text(stringResource(R.string.syncx_wipe_confirm_title)) },
            text = { Text(stringResource(R.string.syncx_wipe_confirm_msg)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showWipeConfirm = false
                        sendCommand(ConfigContracts.COMMAND_WIPE_SYNCX)
                    },
                ) {
                    Text(stringResource(R.string.syncx_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showWipeConfirm = false }) {
                    Text(stringResource(R.string.syncx_cancel))
                }
            },
        )
    }
}

@Composable
private fun StatusRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(110.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun formatTime(millis: Long): String {
    return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(millis))
}
