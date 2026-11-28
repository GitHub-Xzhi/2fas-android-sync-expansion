package com.twofasapp.feature.syncx.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.twofasapp.android.navigation.Navigator
import com.twofasapp.core.design.MdtIcons
import com.twofasapp.core.design.MdtTheme
import com.twofasapp.core.design.feature.settings.OptionEntry
import com.twofasapp.core.design.feature.settings.OptionHeader
import com.twofasapp.core.design.feature.settings.OptionHeaderContentPaddingFirst
import com.twofasapp.core.design.feature.settings.OptionSwitch
import com.twofasapp.core.design.foundation.button.Button
import com.twofasapp.core.design.foundation.button.ButtonStyle
import com.twofasapp.core.design.foundation.dialog.BaseDialog
import com.twofasapp.core.design.foundation.dialog.ConfirmDialog
import com.twofasapp.core.design.foundation.dialog.InfoDialog
import com.twofasapp.core.design.foundation.dialog.PasswordDialog
import com.twofasapp.core.design.foundation.textfield.TextField
import com.twofasapp.core.design.foundation.topbar.TopAppBar
import com.twofasapp.core.design.ktx.strings
import com.twofasapp.data.services.domain.CloudSyncError
import com.twofasapp.data.services.domain.CloudSyncStatus
import com.twofasapp.feature.syncx.R
import com.twofasapp.feature.syncx.data.CloudFileInfo
import com.twofasapp.feature.syncx.data.CloudStoreError
import com.twofasapp.feature.syncx.data.S3Config
import com.twofasapp.feature.syncx.data.SyncxBackupFiles
import com.twofasapp.feature.syncx.data.SyncxProvider
import com.twofasapp.feature.syncx.data.SyncxValidationError
import com.twofasapp.feature.syncx.data.WebDavConfig
import com.twofasapp.locale.MdtLocale
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// 入口传入 WEBDAV/S3；异常值退回 WebDAV，避免导航参数变化导致白屏。
@Composable
internal fun SyncxSettingsScreen(
    provider: String,
    viewModel: SyncxSettingsViewModel = koinViewModel(),
    navigator: Navigator = koinInject(),
) {
    val initialProvider = remember(provider) {
        runCatching { SyncxProvider.valueOf(provider) }.getOrDefault(SyncxProvider.WEBDAV)
    }

    LaunchedEffect(initialProvider) {
        viewModel.selectProvider(initialProvider)
    }

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    SyncxSettingsContent(
        uiState = uiState,
        onBack = { navigator.back() },
        onUpdateWebDav = viewModel::updateWebDav,
        onUpdateS3 = viewModel::updateS3,
        onToggleWebDavHttps = viewModel::toggleWebDavHttps,
        onToggleS3Https = viewModel::toggleS3Https,
        onOpenConfig = viewModel::openConfigDialog,
        onDismissConfig = viewModel::dismissConfigDialog,
        onSaveConfig = viewModel::saveConfig,
        onTestConnection = viewModel::testConnection,
        onRequestEnable = viewModel::requestEnable,
        onEnableSync = viewModel::enableSync,
        onRequestDisable = viewModel::requestDisable,
        onDisableSync = viewModel::disableSync,
        onSyncNow = viewModel::syncNow,
        onBackupNow = viewModel::backupNow,
        onOpenCloudFiles = viewModel::openCloudFiles,
        onCloseCloudFiles = viewModel::closeCloudFiles,
        onRefreshCloudFiles = viewModel::refreshCloudFiles,
        onRequestDeleteCloudFile = viewModel::requestDeleteCloudFile,
        onDismissDeleteCloudFile = viewModel::dismissDeleteCloudFile,
        onConfirmDeleteCloudFile = viewModel::confirmDeleteCloudFile,
        onRequestRestoreCloudFile = viewModel::requestRestoreCloudFile,
        onDismissRestoreCloudFile = viewModel::dismissRestoreCloudFile,
        onConfirmRestoreCloudFile = viewModel::confirmRestoreCloudFile,
        onRestorePasswordSubmit = viewModel::submitRestorePassword,
        onDismissRestorePassword = viewModel::dismissRestorePassword,
        onConsumeOperationMessage = viewModel::consumeOperationMessage,
        onPasswordSubmit = viewModel::submitPassword,
        onDismissPassword = viewModel::dismissPasswordDialog,
        onDismissEnable = viewModel::dismissEnableConfirm,
        onDismissDisable = viewModel::dismissDisableConfirm,
        onConsumeError = viewModel::consumeError,
    )
}

@Composable
private fun SyncxSettingsContent(
    uiState: SyncxSettingsUiState,
    onBack: () -> Unit = {},
    onUpdateWebDav: ((WebDavConfig) -> WebDavConfig) -> Unit = {},
    onUpdateS3: ((S3Config) -> S3Config) -> Unit = {},
    onToggleWebDavHttps: (Boolean) -> Unit = {},
    onToggleS3Https: (Boolean) -> Unit = {},
    onOpenConfig: () -> Unit = {},
    onDismissConfig: () -> Unit = {},
    onSaveConfig: () -> Unit = {},
    onTestConnection: () -> Unit = {},
    onRequestEnable: () -> Unit = {},
    onEnableSync: () -> Unit = {},
    onRequestDisable: () -> Unit = {},
    onDisableSync: () -> Unit = {},
    onSyncNow: () -> Unit = {},
    onBackupNow: () -> Unit = {},
    onOpenCloudFiles: () -> Unit = {},
    onCloseCloudFiles: () -> Unit = {},
    onRefreshCloudFiles: () -> Unit = {},
    onRequestDeleteCloudFile: (String) -> Unit = {},
    onDismissDeleteCloudFile: () -> Unit = {},
    onConfirmDeleteCloudFile: () -> Unit = {},
    onRequestRestoreCloudFile: (String) -> Unit = {},
    onDismissRestoreCloudFile: () -> Unit = {},
    onConfirmRestoreCloudFile: () -> Unit = {},
    onRestorePasswordSubmit: (String) -> Unit = {},
    onDismissRestorePassword: () -> Unit = {},
    onConsumeOperationMessage: () -> Unit = {},
    onPasswordSubmit: (String) -> Unit = {},
    onDismissPassword: () -> Unit = {},
    onDismissEnable: () -> Unit = {},
    onDismissDisable: () -> Unit = {},
    onConsumeError: () -> Unit = {},
) {
    val strings = LocalContext.strings
    val snackbarHostState = remember { SnackbarHostState() }
    val operationMessage = uiState.operationMessage
    val operationText = operationMessage?.let { operationBody(it) }

    // 备份和恢复结果用页面底部提示，测试连接结果留在配置弹窗内。
    LaunchedEffect(operationText) {
        if (operationText != null) {
            snackbarHostState.showSnackbar(operationText)
            onConsumeOperationMessage()
        }
    }

    val titleRes = if (uiState.provider == SyncxProvider.WEBDAV) {
        R.string.syncx_title_webdav
    } else {
        R.string.syncx_title_s3
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = stringResource(titleRes),
                onBackClick = onBack,
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding),
            contentPadding = PaddingValues(bottom = 32.dp),
        ) {
            if (uiState.provider == SyncxProvider.WEBDAV) {
                item {
                    OptionHeader(
                        text = stringResource(R.string.syncx_webdav_header),
                        contentPadding = OptionHeaderContentPaddingFirst,
                    )
                }

                item {
                    OptionEntry(
                        title = stringResource(R.string.syncx_webdav_header),
                        subtitle = uiState.savedConfig?.webDav?.serverUrl?.takeIf { it.isNotBlank() },
                        icon = MdtIcons.CloudUpload,
                        onClick = onOpenConfig,
                    )
                }
            } else {
                item {
                    OptionHeader(
                        text = stringResource(R.string.syncx_s3_header),
                        contentPadding = OptionHeaderContentPaddingFirst,
                    )
                }

                item {
                    OptionEntry(
                        title = stringResource(R.string.syncx_s3_header),
                        subtitle = uiState.savedConfig?.s3?.endpoint?.takeIf { it.isNotBlank() },
                        icon = MdtIcons.CloudUpload,
                        onClick = onOpenConfig,
                    )
                }
            }

            item {
                OptionHeader(text = stringResource(R.string.syncx_status_header))
            }

            item {
                StatusBlock(uiState = uiState)
            }

            item {
                BackupActionsBlock(
                    uiState = uiState,
                    onBackupNow = onBackupNow,
                    onOpenCloudFiles = onOpenCloudFiles,
                    onSyncNow = onSyncNow,
                )
            }

            item {
                ActionsBlock(
                    uiState = uiState,
                    onRequestEnable = onRequestEnable,
                    onRequestDisable = onRequestDisable,
                )
            }

            item {
                TextBlock(text = stringResource(R.string.syncx_security_note))
            }
        }
    }

    if (uiState.showEnableConfirm) {
        ConfirmDialog(
            onDismissRequest = onDismissEnable,
            title = stringResource(R.string.syncx_enable_confirm_title),
            body = stringResource(
                R.string.syncx_enable_confirm_body,
                uiState.pendingAccountLabel.orEmpty(),
            ),
            icon = MdtIcons.CloudUpload,
            positive = stringResource(R.string.syncx_enable),
            negative = strings.commonCancel,
            onPositive = onEnableSync,
            onNegative = onDismissEnable,
        )
    }

    if (uiState.showDisableConfirm) {
        ConfirmDialog(
            onDismissRequest = onDismissDisable,
            title = stringResource(R.string.syncx_disable_confirm_title),
            body = stringResource(R.string.syncx_disable_confirm_body),
            icon = MdtIcons.CloudOff,
            positive = stringResource(R.string.syncx_disable),
            negative = strings.commonCancel,
            onPositive = onDisableSync,
            onNegative = onDismissDisable,
        )
    }

    if (uiState.showPasswordDialog) {
        PasswordDialog(
            onDismissRequest = onDismissPassword,
            title = stringResource(R.string.syncx_password_dialog_title),
            body = stringResource(R.string.syncx_password_dialog_body),
            error = if (uiState.passwordError) stringResource(R.string.syncx_password_wrong) else null,
            positive = strings.commonContinue,
            negative = strings.commonCancel,
            confirmRequired = false,
            onPositive = onPasswordSubmit,
            onNegative = onDismissPassword,
        )
    }

    uiState.deleteCandidate?.let { fileName ->
        if (uiState.showDeleteConfirm) {
            ConfirmDialog(
                onDismissRequest = onDismissDeleteCloudFile,
                title = stringResource(R.string.syncx_cloud_file_delete_title),
                body = stringResource(R.string.syncx_cloud_file_delete_body, fileName),
                icon = MdtIcons.DeleteForever,
                positive = strings.commonDelete,
                negative = strings.commonCancel,
                onPositive = onConfirmDeleteCloudFile,
                onNegative = onDismissDeleteCloudFile,
            )
        }
    }

    uiState.restoreCandidate?.let { fileName ->
        if (uiState.showRestoreConfirm) {
            ConfirmDialog(
                onDismissRequest = onDismissRestoreCloudFile,
                title = stringResource(R.string.syncx_cloud_file_restore_title),
                body = stringResource(R.string.syncx_cloud_file_restore_body, fileName),
                icon = MdtIcons.CloudUpload,
                positive = stringResource(R.string.syncx_cloud_file_restore_confirm),
                negative = strings.commonCancel,
                onPositive = onConfirmRestoreCloudFile,
                onNegative = onDismissRestoreCloudFile,
            )
        }
    }

    if (uiState.cloudFilesVisible) {
        CloudFilesDialog(
            uiState = uiState,
            onClose = onCloseCloudFiles,
            onRefresh = onRefreshCloudFiles,
            onRestore = onRequestRestoreCloudFile,
            onDelete = onRequestDeleteCloudFile,
        )
    }

    if (uiState.showConfigDialog) {
        ConfigurationDialog(
            uiState = uiState,
            onDismiss = onDismissConfig,
            onUpdateWebDav = onUpdateWebDav,
            onUpdateS3 = onUpdateS3,
            onToggleWebDavHttps = onToggleWebDavHttps,
            onToggleS3Https = onToggleS3Https,
            onTestConnection = onTestConnection,
            onSave = onSaveConfig,
        )
    }

    if (uiState.showRestorePasswordDialog) {
        PasswordDialog(
            onDismissRequest = onDismissRestorePassword,
            title = stringResource(R.string.syncx_restore_password_title),
            body = stringResource(R.string.syncx_restore_password_body),
            error = if (uiState.restorePasswordError) {
                stringResource(R.string.syncx_password_wrong)
            } else {
                null
            },
            positive = strings.commonContinue,
            negative = strings.commonCancel,
            confirmRequired = false,
            onPositive = onRestorePasswordSubmit,
            onNegative = onDismissRestorePassword,
        )
    }

    uiState.error?.let {
        InfoDialog(
            onDismissRequest = onConsumeError,
            title = strings.commonError,
            body = stringResource(R.string.syncx_error_save),
            positive = strings.commonOk,
            onPositive = onConsumeError,
        )
    }
}

@Composable
private fun WebDavForm(
    config: WebDavConfig,
    validationError: SyncxValidationError?,
    onUpdate: ((WebDavConfig) -> WebDavConfig) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        FormField(
            value = config.serverUrl,
            onValueChange = { value -> onUpdate { it.copy(serverUrl = value) } },
            label = stringResource(R.string.syncx_webdav_url),
            placeholder = stringResource(R.string.syncx_webdav_url_hint),
            isError = validationError == SyncxValidationError.WebDavUrl ||
                validationError == SyncxValidationError.WebDavHttpDisabled,
            errorText = WebDavValidationText(validationError, SyncxValidationError.WebDavUrl),
            keyboardType = KeyboardType.Uri,
        )
        Spacer(modifier = Modifier.height(12.dp))

        FormField(
            value = config.username,
            onValueChange = { value -> onUpdate { it.copy(username = value) } },
            label = stringResource(R.string.syncx_webdav_username),
        )
        Spacer(modifier = Modifier.height(12.dp))

        FormField(
            value = config.password,
            onValueChange = { value -> onUpdate { it.copy(password = value) } },
            label = stringResource(R.string.syncx_webdav_password),
            secret = true,
        )
        Spacer(modifier = Modifier.height(12.dp))

        FormField(
            value = config.directory,
            onValueChange = { value -> onUpdate { it.copy(directory = value) } },
            label = stringResource(R.string.syncx_webdav_directory),
        )
        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = stringResource(R.string.syncx_webdav_url_support),
            style = MdtTheme.typo.xs.normal,
            color = MdtTheme.color.onSurfaceVariant,
        )
    }
}

@Composable
private fun S3Form(
    config: S3Config,
    validationError: SyncxValidationError?,
    onUpdate: ((S3Config) -> S3Config) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        FormField(
            value = config.endpoint,
            onValueChange = { value -> onUpdate { it.copy(endpoint = value) } },
            label = stringResource(R.string.syncx_s3_endpoint),
            placeholder = stringResource(R.string.syncx_s3_endpoint_hint),
            isError = validationError == SyncxValidationError.S3Endpoint ||
                validationError == SyncxValidationError.S3HttpDisabled,
            errorText = S3EndpointValidationText(validationError, SyncxValidationError.S3Endpoint),
            keyboardType = KeyboardType.Uri,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.syncx_s3_endpoint_note),
            style = MdtTheme.typo.xs.normal,
            color = MdtTheme.color.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(12.dp))

        FormField(
            value = config.region,
            onValueChange = { value -> onUpdate { it.copy(region = value) } },
            label = stringResource(R.string.syncx_s3_region),
            placeholder = stringResource(R.string.syncx_s3_region_hint),
            isError = validationError == SyncxValidationError.S3Region,
            errorText = validationText(validationError, SyncxValidationError.S3Region),
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.syncx_s3_region_note),
            style = MdtTheme.typo.xs.normal,
            color = MdtTheme.color.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(12.dp))

        FormField(
            value = config.bucket,
            onValueChange = { value -> onUpdate { it.copy(bucket = value) } },
            label = stringResource(R.string.syncx_s3_bucket),
            isError = validationError == SyncxValidationError.S3Bucket,
            errorText = validationText(validationError, SyncxValidationError.S3Bucket),
        )
        Spacer(modifier = Modifier.height(12.dp))

        FormField(
            value = config.prefix,
            onValueChange = { value -> onUpdate { it.copy(prefix = value) } },
            label = stringResource(R.string.syncx_s3_prefix),
        )
        Spacer(modifier = Modifier.height(12.dp))

        FormField(
            value = config.accessKey,
            onValueChange = { value -> onUpdate { it.copy(accessKey = value) } },
            label = stringResource(R.string.syncx_s3_access_key),
            isError = validationError == SyncxValidationError.S3AccessKey,
            errorText = validationText(validationError, SyncxValidationError.S3AccessKey),
        )
        Spacer(modifier = Modifier.height(12.dp))

        FormField(
            value = config.secretKey,
            onValueChange = { value -> onUpdate { it.copy(secretKey = value) } },
            label = stringResource(R.string.syncx_s3_secret_key),
            isError = validationError == SyncxValidationError.S3SecretKey,
            errorText = validationText(validationError, SyncxValidationError.S3SecretKey),
            secret = true,
        )
        Spacer(modifier = Modifier.height(12.dp))

        FormField(
            value = config.sessionToken,
            onValueChange = { value -> onUpdate { it.copy(sessionToken = value) } },
            label = stringResource(R.string.syncx_s3_session_token),
            secret = true,
        )
    }
}

@Composable
private fun FormField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String? = null,
    isError: Boolean = false,
    errorText: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    secret: Boolean = false,
) {
    var secretVisible by remember { mutableStateOf(false) }

    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        labelText = label,
        placeholderText = placeholder,
        supportingText = errorText,
        isError = isError,
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (secret) KeyboardType.Password else keyboardType,
        ),
        visualTransformation = if (secret && secretVisible.not()) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
        trailingIcon = if (secret) {
            {
                IconButton(onClick = { secretVisible = secretVisible.not() }) {
                    Icon(
                        painter = if (secretVisible) MdtIcons.VisibilityOff else MdtIcons.Visibility,
                        contentDescription = null,
                    )
                }
            }
        } else {
            null
        },
    )
}

// 状态区只展示当前页面提供方自己的同步状态，另一个提供方生效时显示未启用。
@Composable
private fun StatusBlock(uiState: SyncxSettingsUiState) {
    val lastSyncMillis = uiState.providerLastSyncMillis
    val statusText = when {
        uiState.loading -> stringResource(R.string.syncx_loading)
        uiState.isActive -> when (val status = uiState.syncStatus) {
            is CloudSyncStatus.Syncing -> stringResource(R.string.syncx_status_syncing)
            is CloudSyncStatus.Error -> {
                // 密码错误交给密码弹窗；其余失败必须显示，否则页面会一直像在等待。
                if (status.error != CloudSyncError.DecryptNoPassword &&
                    status.error != CloudSyncError.DecryptWrongPassword
                ) {
                    stringResource(R.string.syncx_status_error, syncErrorMessage(status.error))
                } else {
                    stringResource(R.string.syncx_status_waiting)
                }
            }

            is CloudSyncStatus.Synced -> {
                if (lastSyncMillis == 0L) {
                    stringResource(R.string.syncx_status_waiting)
                } else {
                    stringResource(R.string.syncx_status_synced, MdtLocale.formatDuration(millis = lastSyncMillis))
                }
            }

            is CloudSyncStatus.Default -> {
                if (lastSyncMillis == 0L) {
                    stringResource(R.string.syncx_status_waiting)
                } else {
                    stringResource(R.string.syncx_status_synced, MdtLocale.formatDuration(millis = lastSyncMillis))
                }
            }
        }

        else -> stringResource(R.string.syncx_status_inactive)
    }

    val statusColor = when {
        uiState.isActive -> MdtTheme.color.primary
        else -> MdtTheme.color.onSurfaceVariant
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        Text(
            text = statusText,
            style = MdtTheme.typo.sm.normal,
            color = statusColor,
        )

        val account = uiState.cloudStatus?.account
        if (uiState.isActive && account.isNullOrBlank().not()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.syncx_remote_label, account.orEmpty()),
                style = MdtTheme.typo.xs.normal,
                color = MdtTheme.color.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun testResultMessage(result: SyncxTestUiResult): String {
    return when (result) {
        is SyncxTestUiResult.Success -> stringResource(R.string.syncx_test_ok)
        is SyncxTestUiResult.Failure -> {
            val failed = stringResource(R.string.syncx_test_failed, cloudErrorMessage(result.error))
            val detail = result.detail?.takeIf { it.isNotBlank() }
            if (detail == null) failed else "$failed\n$detail"
        }
    }
}

// 配置保存和连接测试都放在配置弹窗里，这里只保留启用/停用。
@Composable
private fun ActionsBlock(
    uiState: SyncxSettingsUiState,
    onRequestEnable: () -> Unit,
    onRequestDisable: () -> Unit,
) {
    val actionsEnabled = uiState.actionInProgress.not() && uiState.loading.not()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        if (uiState.isActive.not()) {
            Button(
                text = stringResource(R.string.syncx_enable),
                style = ButtonStyle.Filled,
                contentColor = Color.White,
                loading = uiState.actionInProgress,
                enabled = actionsEnabled,
                modifier = Modifier.fillMaxWidth(),
                onClick = onRequestEnable,
            )
        }

        if (uiState.isActive) {
            Button(
                text = stringResource(R.string.syncx_disable),
                style = ButtonStyle.Text,
                enabled = actionsEnabled,
                modifier = Modifier.fillMaxWidth(),
                onClick = onRequestDisable,
            )
        }
    }
}

// 备份和文件管理只依赖已保存配置，配置页未启用时也可以使用。
@Composable
private fun BackupActionsBlock(
    uiState: SyncxSettingsUiState,
    onBackupNow: () -> Unit,
    onOpenCloudFiles: () -> Unit,
    onSyncNow: () -> Unit,
) {
    val enabled = uiState.loading.not() &&
        uiState.backupInProgress.not() &&
        uiState.fileActionInProgress.not()
    val syncEnabled = enabled && uiState.isActive

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        if (uiState.isActive) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    text = stringResource(R.string.syncx_backup_now),
                    style = ButtonStyle.Outlined,
                    contentColor = Color.Black,
                    loading = uiState.backupInProgress,
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                    onClick = onBackupNow,
                )

                Button(
                    text = stringResource(R.string.syncx_sync_now),
                    style = ButtonStyle.Outlined,
                    contentColor = Color.Black,
                    enabled = syncEnabled,
                    modifier = Modifier.weight(1f),
                    onClick = onSyncNow,
                )
            }
        } else {
            Button(
                text = stringResource(R.string.syncx_backup_now),
                style = ButtonStyle.Outlined,
                contentColor = Color.Black,
                loading = uiState.backupInProgress,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
                onClick = onBackupNow,
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Button(
            text = stringResource(R.string.syncx_cloud_files),
            style = ButtonStyle.Outlined,
            contentColor = Color.Black,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            onClick = onOpenCloudFiles,
        )
    }
}

@Composable
private fun ConfigurationDialog(
    uiState: SyncxSettingsUiState,
    onDismiss: () -> Unit,
    onUpdateWebDav: ((WebDavConfig) -> WebDavConfig) -> Unit,
    onUpdateS3: ((S3Config) -> S3Config) -> Unit,
    onToggleWebDavHttps: (Boolean) -> Unit,
    onToggleS3Https: (Boolean) -> Unit,
    onTestConnection: () -> Unit,
    onSave: () -> Unit,
) {
    val strings = LocalContext.strings
    val busy = uiState.testing || uiState.actionInProgress
    val titleRes = if (uiState.provider == SyncxProvider.WEBDAV) {
        R.string.syncx_webdav_header
    } else {
        R.string.syncx_s3_header
    }

    BaseDialog(
        onDismissRequest = onDismiss,
        title = stringResource(titleRes),
        contentScrollable = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 420.dp, max = 560.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (uiState.provider == SyncxProvider.WEBDAV) {
                    WebDavForm(
                        config = uiState.webDav,
                        validationError = uiState.validationError,
                        onUpdate = onUpdateWebDav,
                    )
                    HttpsSwitch(
                        checked = uiState.webDav.useHttps,
                        onToggle = onToggleWebDavHttps,
                    )
                    TextBlock(text = stringResource(R.string.syncx_url_scheme_note))
                } else {
                    S3Form(
                        config = uiState.s3,
                        validationError = uiState.validationError,
                        onUpdate = onUpdateS3,
                    )
                    HttpsSwitch(
                        checked = uiState.s3.useHttps,
                        onToggle = onToggleS3Https,
                    )
                    OptionSwitch(
                        title = stringResource(R.string.syncx_s3_path_style),
                        subtitle = stringResource(R.string.syncx_s3_path_style_desc),
                        icon = MdtIcons.Settings,
                        checked = uiState.s3.pathStyle,
                        onToggle = { checked ->
                            onUpdateS3 { it.copy(pathStyle = checked) }
                        },
                    )
                }
            }

            uiState.testResult?.let { result ->
                val success = result is SyncxTestUiResult.Success
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = if (success) MdtIcons.Check else MdtIcons.Error,
                        contentDescription = null,
                        tint = if (success) MdtTheme.color.onSurfaceVariant else MdtTheme.color.error,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = testResultMessage(result),
                        style = MdtTheme.typo.sm.normal,
                        color = if (success) MdtTheme.color.onSurface else MdtTheme.color.error,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    text = strings.commonCancel,
                    style = ButtonStyle.Text,
                    enabled = busy.not(),
                    onClick = onDismiss,
                )

                Button(
                    text = stringResource(R.string.syncx_test_connection),
                    style = ButtonStyle.Text,
                    loading = uiState.testing,
                    enabled = busy.not() || uiState.testing,
                    onClick = onTestConnection,
                )

                Button(
                    text = strings.commonSave,
                    style = ButtonStyle.Text,
                    loading = uiState.actionInProgress,
                    enabled = busy.not() || uiState.actionInProgress,
                    onClick = onSave,
                )
            }
        }
    }
}

@Composable
private fun CloudFilesDialog(
    uiState: SyncxSettingsUiState,
    onClose: () -> Unit,
    onRefresh: () -> Unit,
    onRestore: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val strings = LocalContext.strings
    val enabled = uiState.cloudFilesLoading.not() && uiState.fileActionInProgress.not()

    BaseDialog(
        onDismissRequest = onClose,
        title = stringResource(R.string.syncx_cloud_files),
        positive = strings.commonOk,
        onPositiveClick = onClose,
        dismissOnPositive = true,
        contentScrollable = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.syncx_cloud_files_hint),
                    style = MdtTheme.typo.xs.normal,
                    color = MdtTheme.color.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = onRefresh,
                    enabled = enabled,
                ) {
                    Icon(
                        painter = MdtIcons.Refresh,
                        contentDescription = stringResource(R.string.syncx_cloud_files_refresh),
                    )
                }
            }

            if (uiState.cloudFilesLoading) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.syncx_loading),
                    style = MdtTheme.typo.sm.normal,
                    color = MdtTheme.color.onSurfaceVariant,
                )
            } else if (uiState.cloudFilesError != null) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = cloudErrorMessage(uiState.cloudFilesError),
                    style = MdtTheme.typo.sm.normal,
                    color = MdtTheme.color.error,
                )
                uiState.cloudFilesErrorDetail?.let { detail ->
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = detail,
                        style = MdtTheme.typo.xs3.normal,
                        color = MdtTheme.color.onSurfaceVariant,
                    )
                }
            } else if (uiState.cloudFiles.isEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.syncx_cloud_files_empty),
                    style = MdtTheme.typo.sm.normal,
                    color = MdtTheme.color.onSurfaceVariant,
                )
            } else {
                Spacer(modifier = Modifier.height(8.dp))
                // 文件列表单独滚动，说明和刷新按钮固定在上方。
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                ) {
                    itemsIndexed(
                        items = uiState.cloudFiles,
                        key = { _, file -> file.name },
                    ) { index, file ->
                        if (index > 0) {
                            HorizontalDivider()
                        }

                        CloudFileRow(
                            file = file,
                            enabled = enabled,
                            onRestore = onRestore,
                            onDelete = onDelete,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudFileRow(
    file: CloudFileInfo,
    enabled: Boolean,
    onRestore: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val active = SyncxBackupFiles.isActive(file.name)
    val date = file.lastModifiedMillis?.let(::formatFileDate)
    val size = file.sizeBytes?.let(::formatFileSize)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onRestore(file.name) }
            .padding(vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.name,
                    style = MdtTheme.typo.xs.normal,
                    color = MdtTheme.color.onSurface,
                )
                if (active) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.syncx_cloud_file_current),
                        style = MdtTheme.typo.xs3.normal,
                        color = MdtTheme.color.primary,
                    )
                }
            }

            // 当前同步文件是自动同步的基准，界面上不提供删除入口。
            if (active.not()) {
                IconButton(
                    onClick = { onDelete(file.name) },
                    enabled = enabled,
                ) {
                    Icon(
                        painter = MdtIcons.Delete,
                        contentDescription = stringResource(R.string.syncx_cloud_file_delete_title),
                        tint = MdtTheme.color.error,
                    )
                }
            }
        }

        if (date != null || size != null) {
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = date.orEmpty(),
                    style = MdtTheme.typo.xs3.normal,
                    color = MdtTheme.color.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = size.orEmpty(),
                    style = MdtTheme.typo.xs3.normal,
                    color = MdtTheme.color.onSurfaceVariant,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

@Composable
private fun operationBody(message: SyncxOperationMessage): String {
    return when (message.kind) {
        SyncxOperationKind.BackupSuccess -> stringResource(
            R.string.syncx_backup_success_body,
            message.fileName.orEmpty(),
        )

        SyncxOperationKind.RestoreSuccess -> stringResource(
            R.string.syncx_restore_success_body,
            message.fileName.orEmpty(),
        )

        SyncxOperationKind.DeleteSuccess -> stringResource(
            R.string.syncx_delete_success_body,
            message.fileName.orEmpty(),
        )

        else -> {
            val reason = cloudErrorMessage(message.error ?: CloudStoreError.Unknown)
            val body = stringResource(R.string.syncx_operation_error, reason)
            message.detail?.let { detail -> "$body\n$detail" } ?: body
        }
    }
}

private fun formatFileDate(millis: Long): String {
    return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(millis))
}

private fun formatFileSize(bytes: Long): String {
    if (bytes < 1024) {
        return "$bytes B"
    }

    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unitIndex = -1
    while (value >= 1024 && unitIndex < units.lastIndex) {
        value /= 1024
        unitIndex++
    }

    return String.format(Locale.getDefault(), "%.1f %s", value, units[unitIndex])
}

@Composable
private fun TextBlock(text: String) {
    Text(
        text = text,
        style = MdtTheme.typo.xs.normal,
        color = MdtTheme.color.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

// HTTPS 开关同时控制协议补全和 HTTP 校验。
@Composable
private fun HttpsSwitch(
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    OptionSwitch(
        title = stringResource(R.string.syncx_use_https),
        subtitle = stringResource(R.string.syncx_use_https_desc),
        icon = MdtIcons.Security,
        checked = checked,
        onToggle = onToggle,
    )
}

// URL 字段可能同时出现格式错误和 HTTP 被禁用，这里把错误落到同一个输入框下。
@Composable
private fun WebDavValidationText(
    current: SyncxValidationError?,
    expected: SyncxValidationError,
): String? {
    return when {
        current == SyncxValidationError.WebDavUrl && expected == SyncxValidationError.WebDavUrl ->
            stringResource(R.string.syncx_validation_url)

        current == SyncxValidationError.WebDavHttpDisabled && expected == SyncxValidationError.WebDavUrl ->
            stringResource(R.string.syncx_validation_http_disabled)

        else -> null
    }
}

@Composable
private fun S3EndpointValidationText(
    current: SyncxValidationError?,
    expected: SyncxValidationError,
): String? {
    return when {
        current == SyncxValidationError.S3Endpoint && expected == SyncxValidationError.S3Endpoint ->
            stringResource(R.string.syncx_validation_endpoint)

        current == SyncxValidationError.S3HttpDisabled && expected == SyncxValidationError.S3Endpoint ->
            stringResource(R.string.syncx_validation_http_disabled)

        else -> null
    }
}

@Composable
private fun validationText(
    current: SyncxValidationError?,
    expected: SyncxValidationError,
): String? {
    return if (current == expected) {
        when (expected) {
            SyncxValidationError.S3Region -> stringResource(R.string.syncx_validation_region)
            SyncxValidationError.S3Bucket -> stringResource(R.string.syncx_validation_bucket)
            SyncxValidationError.S3AccessKey -> stringResource(R.string.syncx_validation_access_key)
            SyncxValidationError.S3SecretKey -> stringResource(R.string.syncx_validation_secret_key)
            else -> null
        }
    } else {
        null
    }
}

@Composable
private fun syncErrorMessage(error: CloudSyncError): String {
    return when (error) {
        CloudSyncError.NetworkUnavailable -> stringResource(R.string.syncx_error_network)
        CloudSyncError.GoogleUserPermissionDenied,
        CloudSyncError.GooglePlayServicesUnavailable,
        CloudSyncError.GoogleAuthFailure,
        CloudSyncError.CredentialsNotFound,
        -> stringResource(R.string.syncx_error_auth)

        CloudSyncError.FileNotFound -> stringResource(R.string.syncx_error_not_found)
        CloudSyncError.HttpApiFailure -> stringResource(R.string.syncx_error_http)
        else -> stringResource(R.string.syncx_error_unknown)
    }
}

@Composable
private fun cloudErrorMessage(error: CloudStoreError): String {
    return when (error) {
        CloudStoreError.AuthFailure -> stringResource(R.string.syncx_error_auth)
        CloudStoreError.NotFound -> stringResource(R.string.syncx_error_not_found)
        CloudStoreError.NetworkUnavailable -> stringResource(R.string.syncx_error_network)
        CloudStoreError.HttpApiFailure -> stringResource(R.string.syncx_error_http)
        CloudStoreError.Configuration -> stringResource(R.string.syncx_error_configuration)
        CloudStoreError.Unknown -> stringResource(R.string.syncx_error_unknown)
    }
}
