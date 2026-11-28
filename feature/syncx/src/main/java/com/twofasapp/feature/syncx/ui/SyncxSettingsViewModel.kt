package com.twofasapp.feature.syncx.ui

import androidx.lifecycle.ViewModel
import com.twofasapp.common.ktx.launchScoped
import com.twofasapp.data.services.BackupRepository
import com.twofasapp.data.services.domain.CloudBackupStatus
import com.twofasapp.data.services.domain.CloudSyncError
import com.twofasapp.data.services.domain.CloudSyncStatus
import com.twofasapp.data.services.domain.CloudSyncTrigger
import com.twofasapp.feature.syncx.data.CloudStoreError
import com.twofasapp.feature.syncx.data.CloudStoreFactory
import com.twofasapp.feature.syncx.data.S3Config
import com.twofasapp.feature.syncx.data.SyncxActiveProviderTracker
import com.twofasapp.feature.syncx.data.SyncxConfig
import com.twofasapp.feature.syncx.data.SyncxConfigStore
import com.twofasapp.feature.syncx.data.SyncxProvider
import com.twofasapp.feature.syncx.data.SyncxValidationError
import com.twofasapp.feature.syncx.data.SyncxValidator
import com.twofasapp.feature.syncx.data.WebDavConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

internal data class SyncxSettingsUiState(
    val loading: Boolean = true,
    val provider: SyncxProvider = SyncxProvider.WEBDAV,
    val webDav: WebDavConfig = WebDavConfig(),
    val s3: S3Config = S3Config(),
    val savedConfig: SyncxConfig? = null,
    val isActive: Boolean = false,
    val cloudStatus: CloudBackupStatus? = null,
    val syncStatus: CloudSyncStatus = CloudSyncStatus.Default,
    val testing: Boolean = false,
    val actionInProgress: Boolean = false,
    val testResult: SyncxTestUiResult? = null,
    val validationError: SyncxValidationError? = null,
    val error: SyncxUiError? = null,
    val showEnableConfirm: Boolean = false,
    val showDisableConfirm: Boolean = false,
    val pendingAccountLabel: String? = null,
    val showPasswordDialog: Boolean = false,
    val passwordError: Boolean = false,
) {
    fun toConfig(enabled: Boolean): SyncxConfig {
        return SyncxConfig(
            enabled = enabled,
            provider = provider,
            webDav = webDav,
            s3 = s3,
        )
    }
}

internal sealed interface SyncxTestUiResult {
    data object Success : SyncxTestUiResult
    data class Failure(val error: CloudStoreError, val detail: String?) : SyncxTestUiResult
}

internal enum class SyncxUiError {
    SaveFailed,
}

// 把同一时刻的配置、全局同步状态和当前页面提供方打包，统一计算页面作用域。
private data class SyncxSettingsSnapshot(
    val config: SyncxConfig,
    val cloudStatus: CloudBackupStatus,
    val syncStatus: CloudSyncStatus,
    val provider: SyncxProvider,
)

// 表单草稿和已保存配置分开：正在同步时，修改字段不会立刻切换远端。
internal class SyncxSettingsViewModel(
    private val configStore: SyncxConfigStore,
    private val storeFactory: CloudStoreFactory,
    private val tracker: SyncxActiveProviderTracker,
    private val backupRepository: BackupRepository,
    private val passwordStore: SyncxBackupPasswordStore,
) : ViewModel() {

    val uiState = MutableStateFlow(SyncxSettingsUiState())

    private var lastPasswordErrorKey: Pair<CloudSyncTrigger, CloudSyncError>? = null

    init {
        // 先加载本地配置，再跟随上游同步状态判断当前生效提供方。
        launchScoped {
            val config = configStore.get()
            uiState.update {
                it.copy(
                    loading = false,
                    provider = config.provider,
                    webDav = config.webDav,
                    s3 = config.s3,
                    savedConfig = config,
                )
            }
        }

        launchScoped {
            combine(
                configStore.flow.filterNotNull(),
                backupRepository.observeCloudBackupStatus(),
                backupRepository.observeCloudSyncStatus(),
                uiState.map { it.provider }.distinctUntilChanged(),
            ) { config, cloudStatus, syncStatus, provider ->
                SyncxSettingsSnapshot(config, cloudStatus, syncStatus, provider)
            }.collect { snapshot ->
                val config = snapshot.config
                val cloudStatus = snapshot.cloudStatus
                val syncStatus = snapshot.syncStatus
                val provider = snapshot.provider

                val activeProvider = if (cloudStatus.active && config.enabled) {
                    config.providerFromAccount(cloudStatus.account)
                } else {
                    null
                }
                // 当前页面只认自己的提供方；另一个提供方生效时不借用它的状态和按钮。
                val pageActive = activeProvider == provider
                val scopedCloudStatus = cloudStatus.takeIf { pageActive }
                val scopedSyncStatus = syncStatus.takeIf { pageActive } ?: CloudSyncStatus.Default

                // 同一个密码错误只弹一次，用户关闭后不被状态流反复拉回弹窗。
                val passwordErrorKey = if (pageActive) {
                    (syncStatus as? CloudSyncStatus.Error)
                        ?.takeIf { it.error == CloudSyncError.DecryptNoPassword || it.error == CloudSyncError.DecryptWrongPassword }
                        ?.let { it.trigger to it.error }
                } else {
                    null
                }

                val showPasswordDialog = when {
                    passwordErrorKey == null -> {
                        lastPasswordErrorKey = null
                        false
                    }

                    passwordErrorKey != lastPasswordErrorKey -> {
                        lastPasswordErrorKey = passwordErrorKey
                        true
                    }

                    else -> false
                }

                uiState.update { state ->
                    state.copy(
                        savedConfig = config,
                        isActive = pageActive,
                        cloudStatus = scopedCloudStatus,
                        syncStatus = scopedSyncStatus,
                        showPasswordDialog = pageActive && (state.showPasswordDialog || showPasswordDialog),
                        passwordError = if (pageActive && showPasswordDialog.not()) state.passwordError else false,
                    )
                }
            }
        }
    }

    fun selectProvider(provider: SyncxProvider) {
        uiState.update {
            it.copy(
                provider = provider,
                testResult = null,
                validationError = null,
                showPasswordDialog = false,
                passwordError = false,
            )
        }
    }

    // 编辑 WebDAV 表单。地址显式写了 http(s):// 时以它为准，开关跟着地址走。
    fun updateWebDav(transform: (WebDavConfig) -> WebDavConfig) {
        uiState.update { state ->
            val next = transform(state.webDav)

            state.copy(
                webDav = next.copy(useHttps = SyncxValidator.schemeOf(next.serverUrl) ?: next.useHttps),
                testResult = null,
                validationError = null,
            )
        }
    }

    // 切换 HTTPS 开关时把 scheme 直接写进地址栏，显示的就是实际请求用的地址。
    fun toggleWebDavHttps(useHttps: Boolean) {
        updateWebDav {
            it.copy(
                serverUrl = SyncxValidator.withScheme(it.serverUrl, useHttps),
                useHttps = useHttps,
            )
        }
    }

    // 编辑 S3 表单，scheme 与开关的联动规则同 WebDAV。
    fun updateS3(transform: (S3Config) -> S3Config) {
        uiState.update { state ->
            val next = transform(state.s3)

            state.copy(
                s3 = next.copy(useHttps = SyncxValidator.schemeOf(next.endpoint) ?: next.useHttps),
                testResult = null,
                validationError = null,
            )
        }
    }

    // 与 WebDAV 同理：开关变化直接反映到地址栏的 scheme 上。
    fun toggleS3Https(useHttps: Boolean) {
        updateS3 {
            it.copy(
                endpoint = SyncxValidator.withScheme(it.endpoint, useHttps),
                useHttps = useHttps,
            )
        }
    }

    // 先落盘再测试：连接失败也保留这次填写的配置，重进页面不用重新输入。
    fun testConnection() {
        val selectedProvider = uiState.value.provider
        val draft = validatedConfig(uiState.value.toConfig(enabled = false)) ?: return
        val current = uiState.value.savedConfig
        // 测试只更新表单，不把当前生效提供方切到正在测试的页面，避免误改另一端的同步。
        val toSave = draft.copy(
            enabled = current?.enabled == true,
            provider = current?.provider ?: draft.provider,
        )

        launchScoped {
            uiState.update {
                it.copy(
                    testing = true,
                    testResult = null,
                    error = null,
                    webDav = toSave.webDav,
                    s3 = toSave.s3,
                )
            }

            val saved = try {
                configStore.save(toSave)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }

            if (saved.not()) {
                uiState.update {
                    it.copy(
                        testing = false,
                        error = SyncxUiError.SaveFailed,
                    )
                }
                return@launchScoped
            }

            uiState.update { it.copy(savedConfig = toSave) }

            val result = try {
                storeFactory.create(toSave, selectedProvider)?.test()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }

            uiState.update {
                it.copy(
                    testing = false,
                    testResult = when {
                        result == null -> SyncxTestUiResult.Failure(CloudStoreError.Configuration, null)
                        result.success -> SyncxTestUiResult.Success
                        else -> SyncxTestUiResult.Failure(result.error ?: CloudStoreError.Unknown, result.detail)
                    },
                )
            }
        }
    }

    fun requestEnable() {
        val normalized = validatedConfig(uiState.value.toConfig(enabled = true)) ?: return

        uiState.update {
            it.copy(
                showEnableConfirm = true,
                pendingAccountLabel = normalized.accountLabel(normalized.provider),
            )
        }
    }

    // 先保存并标记 account，再触发同步；顺序反了会被路由判成 Google Drive。
    fun enableSync() {
        val normalized = validatedConfig(uiState.value.toConfig(enabled = true)) ?: return

        launchScoped {
            uiState.update { it.copy(actionInProgress = true, showEnableConfirm = false, error = null) }

            try {
                configStore.save(normalized)
                backupRepository.setCloudSyncActive(normalized.accountLabel(normalized.provider))
                tracker.markActive(normalized.provider)
                // 使用扩展同步设置页预置的密码；它只属于 WebDAV/S3，不会读取 Google Drive 的密码。
                backupRepository.dispatchCloudSync(
                    CloudSyncTrigger.FirstConnect,
                    password = passwordStore.currentPassword(),
                )
                passwordStore.setPassword(null)

                uiState.update {
                    it.copy(
                        actionInProgress = false,
                        savedConfig = normalized,
                        webDav = normalized.webDav,
                        s3 = normalized.s3,
                        pendingAccountLabel = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState.update {
                    it.copy(
                        actionInProgress = false,
                        error = SyncxUiError.SaveFailed,
                    )
                }
            }
        }
    }

    fun requestDisable() {
        uiState.update { it.copy(showDisableConfirm = true) }
    }

    // 停用只清同步状态，不删除云端文件。
    fun disableSync() {
        val savedConfig = uiState.value.savedConfig ?: return
        if (uiState.value.isActive.not()) {
            return
        }

        launchScoped {
            uiState.update { it.copy(actionInProgress = true, showDisableConfirm = false, error = null) }

            try {
                configStore.save(savedConfig.copy(enabled = false))
                backupRepository.setCloudSyncNotConfigured()
                backupRepository.publishCloudSyncStatus(CloudSyncStatus.Default)
                passwordStore.setPassword(null)

                uiState.update {
                    it.copy(
                        actionInProgress = false,
                        savedConfig = savedConfig.copy(enabled = false),
                        showPasswordDialog = false,
                        passwordError = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState.update {
                    it.copy(
                        actionInProgress = false,
                        error = SyncxUiError.SaveFailed,
                    )
                }
            }
        }
    }

    // 从未成功同步过时按 FirstConnect 处理，否则按普通合并同步。
    fun syncNow() {
        val config = uiState.value.savedConfig ?: return
        if (config.enabled.not() || uiState.value.isActive.not()) {
            return
        }

        val trigger = if ((uiState.value.cloudStatus?.lastSyncMillis ?: 0L) == 0L) {
            CloudSyncTrigger.FirstConnect
        } else {
            CloudSyncTrigger.AppStart
        }

        backupRepository.dispatchCloudSync(trigger, password = null)
    }

    // 密码只用于解锁远端备份，不会作为 WebDAV/S3 登录凭据。
    fun submitPassword(password: String) {
        if (password.isBlank() || uiState.value.isActive.not()) {
            return
        }

        launchScoped {
            if (backupRepository.checkCloudBackupPassword(password)) {
                backupRepository.dispatchCloudSync(CloudSyncTrigger.EnterPassword, password)
                uiState.update {
                    it.copy(
                        showPasswordDialog = false,
                        passwordError = false,
                    )
                }
            } else {
                uiState.update {
                    it.copy(
                        showPasswordDialog = true,
                        passwordError = true,
                    )
                }
            }
        }
    }

    fun dismissPasswordDialog() {
        uiState.update {
            it.copy(
                showPasswordDialog = false,
                passwordError = false,
            )
        }
    }

    fun dismissEnableConfirm() {
        uiState.update { it.copy(showEnableConfirm = false, pendingAccountLabel = null) }
    }

    fun dismissDisableConfirm() {
        uiState.update { it.copy(showDisableConfirm = false) }
    }

    fun consumeError() {
        uiState.update { it.copy(error = null) }
    }

    // 校验表单并补全 URL 协议，返回 null 表示当前输入不能保存或测试。
    private fun validatedConfig(config: SyncxConfig): SyncxConfig? {
        val result = SyncxValidator.validate(config)
        if (result.error != null) {
            uiState.update { it.copy(validationError = result.error) }
            return null
        }

        uiState.update { it.copy(validationError = null) }
        return result.config
    }
}
