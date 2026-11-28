package com.twofasapp.feature.syncx.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.twofasapp.android.navigation.Navigator
import com.twofasapp.core.design.MdtIcons
import com.twofasapp.core.design.MdtTheme
import com.twofasapp.core.design.feature.settings.OptionEntry
import com.twofasapp.core.design.feature.settings.OptionHeader
import com.twofasapp.core.design.feature.settings.OptionHeaderContentPaddingFirst
import com.twofasapp.core.design.foundation.dialog.ConfirmDialog
import com.twofasapp.core.design.foundation.dialog.InfoDialog
import com.twofasapp.core.design.foundation.dialog.PasswordDialog
import com.twofasapp.core.design.foundation.topbar.TopAppBar
import com.twofasapp.core.design.ktx.strings
import com.twofasapp.data.services.domain.CloudSyncStatus
import com.twofasapp.feature.syncx.R
import com.twofasapp.locale.MdtLocale
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

// 删除成功后回到上一页，由调用方消费 finishRequested，避免重复导航。
@Composable
internal fun SyncxBackupSettingsScreen(
    viewModel: SyncxBackupSettingsViewModel = koinViewModel(),
    navigator: Navigator = koinInject(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(uiState.finishRequested) {
        if (uiState.finishRequested) {
            viewModel.consumeFinish()
            navigator.back()
        }
    }

    SyncxBackupSettingsContent(
        uiState = uiState,
        onBack = { navigator.back() },
        onRequestSetPassword = viewModel::requestSetPassword,
        onSetPassword = viewModel::setPassword,
        onRequestRemovePassword = viewModel::requestRemovePassword,
        onRemovePassword = viewModel::removePassword,
        onRequestDeleteBackup = viewModel::requestDeleteBackup,
        onConfirmDeleteBackup = viewModel::confirmDeleteBackup,
        onSubmitWipePassword = viewModel::submitWipePassword,
        onDismissSetPassword = viewModel::dismissSetPassword,
        onDismissRemovePassword = viewModel::dismissRemovePassword,
        onDismissDeleteConfirm = viewModel::dismissDeleteConfirm,
        onDismissWipePassword = viewModel::dismissWipePassword,
        onDismissDeleteError = viewModel::dismissDeleteError,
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
    onRequestDeleteBackup: () -> Unit = {},
    onConfirmDeleteBackup: () -> Unit = {},
    onSubmitWipePassword: (String) -> Unit = {},
    onDismissSetPassword: () -> Unit = {},
    onDismissRemovePassword: () -> Unit = {},
    onDismissDeleteConfirm: () -> Unit = {},
    onDismissWipePassword: () -> Unit = {},
    onDismissDeleteError: () -> Unit = {},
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

            if (uiState.syncActive) {
                item {
                    OptionEntry(
                        title = strings.backupSettingsDeleteBackupTitle,
                        subtitle = stringResource(R.string.syncx_settings_delete_desc),
                        icon = MdtIcons.Delete,
                        onClick = onRequestDeleteBackup,
                    )
                }

                item {
                    OptionHeader(
                        text = strings.commonInfo,
                        contentPadding = OptionHeaderContentPaddingFirst,
                    )
                }

                item {
                    OptionEntry(
                        title = stringResource(R.string.syncx_settings_account_title),
                        value = uiState.account,
                    )
                }

                item {
                    OptionEntry(
                        title = strings.backupSettingsSyncTitle,
                        value = syncStatusText(uiState),
                    )
                }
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

    if (uiState.showDeleteConfirm) {
        ConfirmDialog(
            onDismissRequest = onDismissDeleteConfirm,
            title = strings.backupDeleteConfirmTitle,
            body = stringResource(R.string.syncx_settings_delete_desc),
            icon = MdtIcons.Warning,
            positive = strings.commonDelete,
            negative = strings.commonCancel,
            onPositive = onConfirmDeleteBackup,
            onNegative = onDismissDeleteConfirm,
        )
    }

    if (uiState.showWipePasswordDialog) {
        PasswordDialog(
            onDismissRequest = onDismissWipePassword,
            title = strings.backupEnterCloudPasswordTitle,
            body = stringResource(R.string.syncx_settings_delete_desc),
            error = if (uiState.passwordError) stringResource(R.string.syncx_password_wrong) else null,
            positive = strings.commonContinue,
            negative = strings.commonCancel,
            confirmRequired = false,
            onPositive = onSubmitWipePassword,
            onNegative = onDismissWipePassword,
        )
    }

    if (uiState.deleteFailed) {
        InfoDialog(
            onDismissRequest = onDismissDeleteError,
            title = strings.commonError,
            body = stringResource(R.string.syncx_error_unknown),
        )
    }
}

// 这里只展示同步状态，不展开错误详情；详细错误仍在提供方配置页处理。
@Composable
private fun syncStatusText(uiState: SyncxBackupSettingsUiState): String {
    return when (uiState.syncStatus) {
        is CloudSyncStatus.Syncing -> stringResource(R.string.syncx_status_syncing)
        is CloudSyncStatus.Synced -> {
            if (uiState.lastSyncMillis == 0L) {
                stringResource(R.string.syncx_status_waiting)
            } else {
                MdtLocale.formatDuration(millis = uiState.lastSyncMillis)
            }
        }

        is CloudSyncStatus.Error -> stringResource(R.string.syncx_error_unknown)
        is CloudSyncStatus.Default -> stringResource(R.string.syncx_status_waiting)
    }
}
