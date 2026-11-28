package com.twofasapp.syncxhook.ui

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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.twofasapp.feature.syncx.data.CloudStoreError
import com.twofasapp.feature.syncx.data.CloudStoreFactory
import com.twofasapp.feature.syncx.data.SyncxConfig
import com.twofasapp.feature.syncx.data.SyncxConfigStore
import com.twofasapp.feature.syncx.data.SyncxProvider
import com.twofasapp.feature.syncx.data.SyncxValidationError
import com.twofasapp.feature.syncx.data.SyncxValidator
import com.twofasapp.feature.syncx.data.createSyncxHttpClient
import com.twofasapp.syncxhook.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// WebDAV/S3 配置页：表单编辑、测试连接、保存与启用/停用同步。
// 保存后宿主进程的 HostReconciler 会读取配置并自动驱动云同步。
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
                SyncxSettingsScreen(provider = provider, onBack = { finish() })
            }
        }
    }

    private companion object {
        const val ExtraProvider = "provider"
    }
}

@Composable
fun SyncxSettingsScreen(provider: SyncxProvider, onBack: () -> Unit) {
    val appContext = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()

    val configStore = remember { SyncxConfigStore(appContext, Dispatchers.IO) }
    val storeFactory = remember {
        CloudStoreFactory(
            httpClient = createSyncxHttpClient(),
            timeProvider = SystemTimeProvider(),
            io = Dispatchers.IO,
        )
    }

    // 已保存配置（跟随配置流，宿主回写 lastSync 后也会刷新）。
    var savedConfig by remember { mutableStateOf<SyncxConfig?>(null) }
    // 表单草稿：首次加载已保存配置后初始化，编辑不回写。
    var draft by remember { mutableStateOf<SyncxConfig?>(null) }

    LaunchedEffect(Unit) {
        savedConfig = configStore.get()
        configStore.flow.filterNotNull().collect { savedConfig = it }
    }

    LaunchedEffect(savedConfig) {
        if (draft == null) {
            savedConfig?.let { draft = it }
        }
    }

    var testing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<TestResult?>(null) }
    var validationError by remember { mutableStateOf<SyncxValidationError?>(null) }
    var showEnableConfirm by remember { mutableStateOf(false) }
    var showDisableConfirm by remember { mutableStateOf(false) }

    val isWebDav = provider == SyncxProvider.WEBDAV
    val isEnabled = savedConfig?.isEnabled(provider) == true
    val lastSync = when (provider) {
        SyncxProvider.WEBDAV -> savedConfig?.webDavLastSyncMillis ?: 0L
        SyncxProvider.S3 -> savedConfig?.s3LastSyncMillis ?: 0L
    }

    fun validatedDraft(): SyncxConfig? {
        val current = draft ?: return null
        val result = SyncxValidator.validate(current, provider)
        validationError = result.error
        if (result.error != null) {
            return null
        }

        draft = result.config
        return result.config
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

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(if (isWebDav) R.string.hook_provider_webdav else R.string.hook_provider_s3),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(
                    if (isEnabled) R.string.syncx_status_enabled else R.string.syncx_status_disabled,
                ),
                style = MaterialTheme.typography.labelLarge,
                color = if (isEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        HorizontalDivider()

        // 启用/停用开关
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.syncx_enable),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = isEnabled,
                onCheckedChange = { checked ->
                    if (checked) {
                        showEnableConfirm = true
                    } else {
                        showDisableConfirm = true
                    }
                },
            )
        }

        // 状态信息
        StatusLine(
            label = stringResource(R.string.syncx_status),
            value = when {
                isEnabled -> stringResource(R.string.syncx_status_enabled)
                else -> stringResource(R.string.syncx_status_disabled)
            },
        )
        StatusLine(
            label = stringResource(R.string.syncx_last_sync),
            value = if (lastSync > 0) formatTime(lastSync) else stringResource(R.string.syncx_never),
        )

        HorizontalDivider()

        if (isWebDav) {
            WebDavForm(draft = draft, onDraftChange = { draft = it })
        } else {
            S3Form(draft = draft, onDraftChange = { draft = it })
        }

        validationError?.let { error ->
            Text(
                text = stringResource(validationErrorText(error)),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        testResult?.let { result ->
            val (textRes, isSuccess) = when (result) {
                is TestResult.Success -> R.string.syncx_test_success to true
                is TestResult.Failure -> storeErrorText(result.error) to false
            }

            val detail = (result as? TestResult.Failure)?.detail
            Text(
                text = stringResource(textRes) + if (detail.isNullOrBlank()) "" else " ($detail)",
                color = if (isSuccess) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        if (saveFailed) {
            Text(
                text = stringResource(R.string.syncx_save_failed),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(
                onClick = {
                    val validated = validatedDraft() ?: return@OutlinedButton
                    scope.launch {
                        testing = true
                        testResult = null

                        val result = runCatching {
                            storeFactory.create(validated, provider)?.test()
                        }.getOrNull()

                        testing = false
                        testResult = when {
                            result == null -> TestResult.Failure(CloudStoreError.Configuration, null)
                            result.success -> TestResult.Success
                            else -> TestResult.Failure(result.error ?: CloudStoreError.Unknown, result.detail)
                        }
                    }
                },
                enabled = testing.not(),
                modifier = Modifier.weight(1f),
            ) {
                Text(if (testing) stringResource(R.string.syncx_testing) else stringResource(R.string.syncx_test_connection))
            }

            Button(
                onClick = {
                    val validated = validatedDraft() ?: return@Button
                    scope.launch {
                        saving = true
                        runCatching { configStore.save(validated) }
                            .onFailure { saveFailed = true }
                        saving = false
                    }
                },
                enabled = saving.not(),
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.syncx_save))
            }
        }

        Spacer(Modifier.height(24.dp))
    }

    // 启用确认
    if (showEnableConfirm) {
        val confirmedDraft = validatedDraft()?.withEnabled(provider, true)

        AlertDialog(
            onDismissRequest = { showEnableConfirm = false },
            title = { Text(stringResource(R.string.syncx_enable_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.syncx_enable_confirm_msg,
                        confirmedDraft?.accountLabel(provider).orEmpty(),
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showEnableConfirm = false
                        val toSave = confirmedDraft ?: return@TextButton
                        scope.launch {
                            runCatching { configStore.save(toSave) }
                                .onFailure { saveFailed = true }
                        }
                    },
                ) {
                    Text(stringResource(R.string.syncx_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showEnableConfirm = false }) {
                    Text(stringResource(R.string.syncx_cancel))
                }
            },
        )
    }

    // 停用确认
    if (showDisableConfirm) {
        AlertDialog(
            onDismissRequest = { showDisableConfirm = false },
            title = { Text(stringResource(R.string.syncx_disable_confirm_title)) },
            text = { Text(stringResource(R.string.syncx_disable_confirm_msg)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDisableConfirm = false
                        val current = savedConfig ?: return@TextButton
                        scope.launch {
                            runCatching { configStore.save(current.withEnabled(provider, false)) }
                                .onFailure { saveFailed = true }
                        }
                    },
                ) {
                    Text(stringResource(R.string.syncx_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDisableConfirm = false }) {
                    Text(stringResource(R.string.syncx_cancel))
                }
            },
        )
    }
}

@Composable
private fun StatusLine(label: String, value: String) {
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

@Composable
private fun WebDavForm(draft: SyncxConfig?, onDraftChange: (SyncxConfig) -> Unit) {
    val webDav = draft?.webDav
    if (webDav == null || draft == null) {
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = webDav.serverUrl,
            onValueChange = { value ->
                onDraftChange(draft.copy(webDav = webDav.copy(serverUrl = value)))
            },
            label = { Text(stringResource(R.string.syncx_field_server_url)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = webDav.username,
            onValueChange = { value ->
                onDraftChange(draft.copy(webDav = webDav.copy(username = value)))
            },
            label = { Text(stringResource(R.string.syncx_field_username)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = webDav.password,
            onValueChange = { value ->
                onDraftChange(draft.copy(webDav = webDav.copy(password = value)))
            },
            label = { Text(stringResource(R.string.syncx_field_password)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
        )
        OutlinedTextField(
            value = webDav.directory,
            onValueChange = { value ->
                onDraftChange(draft.copy(webDav = webDav.copy(directory = value)))
            },
            label = { Text(stringResource(R.string.syncx_field_directory)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.syncx_field_use_https),
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = webDav.useHttps,
                onCheckedChange = { checked ->
                    onDraftChange(
                        draft.copy(
                            webDav = webDav.copy(
                                serverUrl = SyncxValidator.withScheme(webDav.serverUrl, checked),
                                useHttps = checked,
                            ),
                        ),
                    )
                },
            )
        }
    }
}

@Composable
private fun S3Form(draft: SyncxConfig?, onDraftChange: (SyncxConfig) -> Unit) {
    val s3 = draft?.s3
    if (s3 == null || draft == null) {
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = s3.endpoint,
            onValueChange = { value ->
                onDraftChange(draft.copy(s3 = s3.copy(endpoint = value)))
            },
            label = { Text(stringResource(R.string.syncx_field_endpoint)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = s3.region,
            onValueChange = { value ->
                onDraftChange(draft.copy(s3 = s3.copy(region = value)))
            },
            label = { Text(stringResource(R.string.syncx_field_region)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = s3.bucket,
            onValueChange = { value ->
                onDraftChange(draft.copy(s3 = s3.copy(bucket = value)))
            },
            label = { Text(stringResource(R.string.syncx_field_bucket)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = s3.prefix,
            onValueChange = { value ->
                onDraftChange(draft.copy(s3 = s3.copy(prefix = value)))
            },
            label = { Text(stringResource(R.string.syncx_field_prefix)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = s3.accessKey,
            onValueChange = { value ->
                onDraftChange(draft.copy(s3 = s3.copy(accessKey = value)))
            },
            label = { Text(stringResource(R.string.syncx_field_access_key)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = s3.secretKey,
            onValueChange = { value ->
                onDraftChange(draft.copy(s3 = s3.copy(secretKey = value)))
            },
            label = { Text(stringResource(R.string.syncx_field_secret_key)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
        )
        OutlinedTextField(
            value = s3.sessionToken,
            onValueChange = { value ->
                onDraftChange(draft.copy(s3 = s3.copy(sessionToken = value)))
            },
            label = { Text(stringResource(R.string.syncx_field_session_token)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.syncx_field_use_https),
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = s3.useHttps,
                onCheckedChange = { checked ->
                    onDraftChange(
                        draft.copy(
                            s3 = s3.copy(
                                endpoint = SyncxValidator.withScheme(s3.endpoint, checked),
                                useHttps = checked,
                            ),
                        ),
                    )
                },
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.syncx_field_path_style),
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = s3.pathStyle,
                onCheckedChange = { checked ->
                    onDraftChange(draft.copy(s3 = s3.copy(pathStyle = checked)))
                },
            )
        }
    }
}

private sealed interface TestResult {
    data object Success : TestResult
    data class Failure(val error: CloudStoreError, val detail: String?) : TestResult
}

@Composable
private fun validationErrorText(error: SyncxValidationError): Int {
    return when (error) {
        SyncxValidationError.WebDavUrl -> R.string.syncx_err_webdav_url
        SyncxValidationError.WebDavHttpDisabled -> R.string.syncx_err_webdav_http
        SyncxValidationError.S3Endpoint -> R.string.syncx_err_s3_endpoint
        SyncxValidationError.S3HttpDisabled -> R.string.syncx_err_s3_http
        SyncxValidationError.S3Region -> R.string.syncx_err_s3_region
        SyncxValidationError.S3Bucket -> R.string.syncx_err_s3_bucket
        SyncxValidationError.S3AccessKey -> R.string.syncx_err_s3_access_key
        SyncxValidationError.S3SecretKey -> R.string.syncx_err_s3_secret_key
    }
}

@Composable
private fun storeErrorText(error: CloudStoreError): Int {
    return when (error) {
        CloudStoreError.AuthFailure -> R.string.syncx_err_auth
        CloudStoreError.NetworkUnavailable -> R.string.syncx_err_network
        CloudStoreError.HttpApiFailure -> R.string.syncx_err_http
        CloudStoreError.Configuration -> R.string.syncx_err_configuration
        CloudStoreError.NotFound,
        CloudStoreError.Unknown,
        -> R.string.syncx_err_unknown
    }
}

private fun formatTime(millis: Long): String {
    return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(millis))
}
