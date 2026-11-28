package com.twofasapp.feature.syncx.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.twofasapp.android.navigation.Navigator
import com.twofasapp.core.design.MdtTheme
import com.twofasapp.core.design.MdtIcons
import com.twofasapp.core.design.feature.settings.OptionEntry
import com.twofasapp.core.design.feature.settings.OptionHeader
import com.twofasapp.core.design.feature.settings.OptionHeaderContentPaddingFirst
import com.twofasapp.core.design.foundation.dialog.PasswordDialog
import com.twofasapp.core.design.foundation.topbar.TopAppBar
import com.twofasapp.core.design.ktx.strings
import com.twofasapp.data.services.domain.CloudSyncStatus
import com.twofasapp.feature.syncx.R
import com.twofasapp.feature.syncx.data.SyncxProvider
import com.twofasapp.locale.MdtLocale
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

// 扩展同步设置只保留密码和状态信息，不提供删除备份入口。
@Composable
internal fun SyncxBackupSettingsScreen(
    viewModel: SyncxBackupSettingsViewModel = koinViewModel(),
    navigator: Navigator = koinInject(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    SyncxBackupSettingsContent(
        uiState = uiState,
        onBack = { navigator.back() },
        onRequestSetPassword = viewModel::requestSetPassword,
        onSetPassword = viewModel::setPassword,
        onRequestRemovePassword = viewModel::requestRemovePassword,
        onRemovePassword = viewModel::removePassword,
        onDismissSetPassword = viewModel::dismissSetPassword,
        onDismissRemovePassword = viewModel::dismissRemovePassword,
    )
}

@Composable
private fun SyncxBackupSettingsContent(
    uiState: SyncxBackupSettingsUiState,
    onBack: () -> Unit = {},
    onRequestSetPassword: () -> Unit = {},
    onSetPassword: (String) -> Unit = {},
    onRequestRemovePassword: () -> Unit = {},
    onRemovePassword: (String) -> Unit = {},
    onDismissSetPassword: () -> Unit = {},
    onDismissRemovePassword: () -> Unit = {},
) {
    val strings = LocalContext.strings

    Scaffold(topBar = { TopAppBar(title = stringResource(R.string.syncx_settings_title), onBackClick = onBack) }) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding),
            contentPadding = PaddingValues(bottom = 32.dp),
        ) {
            if (uiState.encrypted || uiState.pass.isNullOrBlank().not()) {
                item {
                    OptionEntry(
                        title = strings.backupSettingsRemovePasswordTitle,
                        subtitle = stringResource(R.string.syncx_settings_remove_password_desc),
                        icon = MdtIcons.LockOpen,
                        onClick = onRequestRemovePassword,
                    )
                }
            } else {
                item {
                    OptionEntry(
                        title = strings.backupSettingsSetPasswordTitle,
                        subtitle = stringResource(R.string.syncx_settings_set_password_desc),
                        icon = MdtIcons.Lock,
                        onClick = onRequestSetPassword,
                    )
                }
            }

            item {
                OptionHeader(
                    text = strings.commonInfo,
                    contentPadding = OptionHeaderContentPaddingFirst,
                )
            }

            item {
                ProviderStatusTable(rows = uiState.providerRows)
            }
        }
    }

    if (uiState.showSetPasswordDialog) {
        PasswordDialog(
            onDismissRequest = onDismissSetPassword,
            title = strings.backupSettingsSetPasswordTitle,
            body = stringResource(R.string.syncx_settings_set_password_desc),
            positive = strings.commonSave,
            negative = strings.commonCancel,
            onPositive = onSetPassword,
            onNegative = onDismissSetPassword,
        )
    }

    if (uiState.showRemovePasswordDialog) {
        PasswordDialog(
            onDismissRequest = onDismissRemovePassword,
            title = strings.backupSettingsRemovePasswordTitle,
            body = stringResource(R.string.syncx_settings_remove_password_desc),
            error = if (uiState.passwordError) stringResource(R.string.syncx_password_wrong) else null,
            positive = strings.commonContinue,
            negative = strings.commonCancel,
            confirmRequired = false,
            onPositive = onRemovePassword,
            onNegative = onDismissRemovePassword,
        )
    }
}

@Composable
private fun ProviderStatusTable(rows: List<SyncxProviderStatusRow>) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(16.dp),
        color = MdtTheme.color.surfaceContainerLow,
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.syncx_table_protocol),
                    modifier = Modifier.weight(1f),
                    style = MdtTheme.typo.xs.bold,
                    color = MdtTheme.color.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.syncx_table_status),
                    modifier = Modifier.weight(0.8f),
                    style = MdtTheme.typo.xs.bold,
                    color = MdtTheme.color.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.syncx_table_last_sync),
                    modifier = Modifier.weight(1.5f),
                    style = MdtTheme.typo.xs.bold,
                    color = MdtTheme.color.onSurfaceVariant,
                    textAlign = TextAlign.End,
                )
            }

            HorizontalDivider(color = MdtTheme.color.outlineVariant)

            rows.forEachIndexed { index, row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (row.provider == SyncxProvider.WEBDAV) "WebDAV" else "S3",
                        modifier = Modifier.weight(1f),
                        style = MdtTheme.typo.xs.normal,
                    )
                    Text(
                        text = if (row.enabled) {
                            stringResource(R.string.syncx_status_active)
                        } else {
                            stringResource(R.string.syncx_status_inactive)
                        },
                        modifier = Modifier.weight(0.8f),
                        style = MdtTheme.typo.xs.normal,
                        color = if (row.enabled) MdtTheme.color.primary else MdtTheme.color.onSurfaceVariant,
                    )
                    Text(
                        text = if (row.lastSyncMillis == 0L) {
                            "—"
                        } else {
                            MdtLocale.formatDuration(millis = row.lastSyncMillis)
                        },
                        modifier = Modifier.weight(1.5f),
                        style = MdtTheme.typo.xs.normal,
                        color = MdtTheme.color.onSurfaceVariant,
                        textAlign = TextAlign.End,
                    )
                }

                if (index != rows.lastIndex) {
                    HorizontalDivider(color = MdtTheme.color.outlineVariant)
                }
            }
        }
    }
}
