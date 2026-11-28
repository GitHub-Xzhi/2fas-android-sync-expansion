package com.twofasapp.feature.syncx.ui

import androidx.lifecycle.ViewModel
import com.twofasapp.common.ktx.launchScoped
import com.twofasapp.data.services.BackupRepository
import com.twofasapp.data.services.domain.CloudSyncStatus
import com.twofasapp.data.services.domain.CloudSyncTrigger
import com.twofasapp.feature.syncx.data.SyncxConfigStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update

internal data class SyncxBackupSettingsUiState(
    val syncActive: Boolean = false,
    val account: String = "",
    val encrypted: Boolean = false,
    val lastSyncMillis: Long = 0,
    val syncStatus: CloudSyncStatus = CloudSyncStatus.Default,
    val pass: String? = null,
    val showSetPasswordDialog: Boolean = false,
    val showRemovePasswordDialog: Boolean = false,
    val passwordError: Boolean = false,
)

// WebDAV/S3 专用设置页，只读取扩展同步自己的状态，不展示 Google Drive 的账号与同步进度。
internal class SyncxBackupSettingsViewModel(
    private val backupRepository: BackupRepository,
    private val configStore: SyncxConfigStore,
    private val passwordStore: SyncxBackupPasswordStore,
) : ViewModel() {

    val uiState = MutableStateFlow(SyncxBackupSettingsUiState())

    init {
        // 先预热配置，combine 才能拿到非空配置判断当前生效提供方。
        launchScoped { configStore.get() }

        launchScoped {
            combine(
                configStore.flow.filterNotNull(),
                backupRepository.observeCloudBackupStatus(),
                backupRepository.observeCloudSyncStatus(),
            ) { config, cloudStatus, syncStatus -> Triple(config, cloudStatus, syncStatus) }
                .collect { (config, cloudStatus, syncStatus) ->
                    val provider = config.providerFromAccount(cloudStatus.account)
                    val scopedActive = cloudStatus.active && config.enabled && provider != null

                    uiState.update {
                        it.copy(
                            syncActive = scopedActive,
                            account = if (scopedActive) cloudStatus.account.orEmpty() else "",
                            encrypted = scopedActive && cloudStatus.encrypted,
                            lastSyncMillis = if (scopedActive) cloudStatus.lastSyncMillis else 0L,
                            syncStatus = if (scopedActive) syncStatus else CloudSyncStatus.Default,
                        )
                    }
                }
        }

        launchScoped {
            passwordStore.observePassword().collect { pass ->
                uiState.update { it.copy(pass = pass) }
            }
        }
    }

    fun requestSetPassword() {
        uiState.update { it.copy(showSetPasswordDialog = true, passwordError = false) }
    }

    fun requestRemovePassword() {
        uiState.update { it.copy(showRemovePasswordDialog = true, passwordError = false) }
    }

    fun setPassword(password: String) {
        if (uiState.value.syncActive) {
            backupRepository.dispatchCloudSync(CloudSyncTrigger.SetPassword, password)
            passwordStore.setPassword(null)
        } else {
            passwordStore.setPassword(password)
        }

        uiState.update { it.copy(showSetPasswordDialog = false) }
    }

    fun removePassword(password: String) {
        launchScoped {
            if (uiState.value.syncActive.not()) {
                if (password == passwordStore.currentPassword()) {
                    passwordStore.setPassword(null)
                    uiState.update { it.copy(showRemovePasswordDialog = false, passwordError = false) }
                } else {
                    uiState.update { it.copy(passwordError = true) }
                }
                return@launchScoped
            }

            if (backupRepository.checkCloudBackupPassword(password)) {
                backupRepository.dispatchCloudSync(CloudSyncTrigger.RemovePassword, password)
                passwordStore.setPassword(null)
                uiState.update { it.copy(showRemovePasswordDialog = false, passwordError = false) }
            } else {
                uiState.update { it.copy(passwordError = true) }
            }
        }
    }

    fun dismissSetPassword() {
        uiState.update { it.copy(showSetPasswordDialog = false, passwordError = false) }
    }

    fun dismissRemovePassword() {
        uiState.update { it.copy(showRemovePasswordDialog = false, passwordError = false) }
    }
}
