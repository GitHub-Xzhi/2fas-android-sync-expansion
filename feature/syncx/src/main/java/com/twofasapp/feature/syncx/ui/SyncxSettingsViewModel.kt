package com.twofasapp.feature.syncx.ui

import androidx.lifecycle.ViewModel
import com.twofasapp.common.ktx.launchScoped
import com.twofasapp.common.time.TimeProvider
import com.twofasapp.data.services.BackupRepository
import com.twofasapp.data.services.GroupsRepository
import com.twofasapp.data.services.ServicesRepository
import com.twofasapp.data.services.domain.BackupContent
import com.twofasapp.data.services.domain.CloudBackupStatus
import com.twofasapp.data.services.domain.CloudSyncError
import com.twofasapp.data.services.domain.CloudSyncAccounts
import com.twofasapp.data.services.domain.CloudSyncStatus
import com.twofasapp.data.services.domain.CloudSyncTrigger
import com.twofasapp.data.services.exceptions.DecryptWrongPassword
import com.twofasapp.data.services.local.model.isSet
import com.twofasapp.feature.syncx.data.CloudFileInfo
import com.twofasapp.feature.syncx.data.CloudListResult
import com.twofasapp.feature.syncx.data.CloudReadResult
import com.twofasapp.feature.syncx.data.CloudStoreError
import com.twofasapp.feature.syncx.data.CloudStoreFactory
import com.twofasapp.feature.syncx.data.CloudWriteResult
import com.twofasapp.feature.syncx.data.S3Config
import com.twofasapp.feature.syncx.data.SyncxActiveProviderTracker
import com.twofasapp.feature.syncx.data.SyncxBackupFilePrefix
import com.twofasapp.feature.syncx.data.SyncxBackupFileName
import com.twofasapp.feature.syncx.data.SyncxBackupFiles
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
import kotlinx.serialization.json.Json

internal data class SyncxSettingsUiState(
    val loading: Boolean = true,
    val provider: SyncxProvider = SyncxProvider.WEBDAV,
    val webDav: WebDavConfig = WebDavConfig(),
    val s3: S3Config = S3Config(),
    val savedConfig: SyncxConfig? = null,
    val isActive: Boolean = false,
    val providerLastSyncMillis: Long = 0L,
    val rawCloudStatus: CloudBackupStatus? = null,
    val cloudStatus: CloudBackupStatus? = null,
    val syncStatus: CloudSyncStatus = CloudSyncStatus.Default,
    val testing: Boolean = false,
    val actionInProgress: Boolean = false,
    val testResult: SyncxTestUiResult? = null,
    val testResultVersion: Int = 0,
    val validationError: SyncxValidationError? = null,
    val error: SyncxUiError? = null,
    val showEnableConfirm: Boolean = false,
    val showDisableConfirm: Boolean = false,
    val showConfigDialog: Boolean = false,
    val pendingAccountLabel: String? = null,
    val showPasswordDialog: Boolean = false,
    val passwordError: Boolean = false,
    val backupInProgress: Boolean = false,
    val cloudFilesVisible: Boolean = false,
    val cloudFilesLoading: Boolean = false,
    val cloudFiles: List<CloudFileInfo> = emptyList(),
    val cloudFilesError: CloudStoreError? = null,
    val cloudFilesErrorDetail: String? = null,
    val fileActionInProgress: Boolean = false,
    val deleteCandidate: String? = null,
    val showDeleteConfirm: Boolean = false,
    val restoreCandidate: String? = null,
    val showRestoreConfirm: Boolean = false,
    val restorePasswordFile: String? = null,
    val showRestorePasswordDialog: Boolean = false,
    val restorePasswordError: Boolean = false,
    val operationMessage: SyncxOperationMessage? = null,
) {
    fun draftConfig(): SyncxConfig {
        val saved = savedConfig ?: SyncxConfig()
        return saved.copy(
            provider = provider,
            webDav = webDav,
            s3 = s3,
        )
    }
}

internal enum class SyncxOperationKind {
    BackupSuccess,
    BackupFailed,
    RestoreSuccess,
    RestoreFailed,
    DeleteSuccess,
    DeleteFailed,
}

internal data class SyncxOperationMessage(
    val kind: SyncxOperationKind,
    val fileName: String? = null,
    val error: CloudStoreError? = null,
    val detail: String? = null,
)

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
    private val servicesRepository: ServicesRepository,
    private val groupsRepository: GroupsRepository,
    private val timeProvider: TimeProvider,
    private val passwordStore: SyncxBackupPasswordStore,
) : ViewModel() {

    val uiState = MutableStateFlow(SyncxSettingsUiState())

    private val backupJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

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

                val activeProvider = if (cloudStatus.active) {
                    config.providerFromAccount(cloudStatus.account)
                } else {
                    null
                }
                // 当前页面是否启用只看自己的开关；两个扩展提供方可以同时生效。
                val pageActive = config.isEnabled(provider)
                val statusOwnedByPage = pageActive && activeProvider == provider
                val scopedCloudStatus = cloudStatus.takeIf { statusOwnedByPage }
                val scopedSyncStatus = syncStatus.takeIf { pageActive } ?: CloudSyncStatus.Default
                // 多提供方共用一次同步，但每个提供方有自己的写入时间，页面不能借用对方的。
                val providerLastSync = when (provider) {
                    SyncxProvider.WEBDAV -> config.webDavLastSyncMillis
                    SyncxProvider.S3 -> config.s3LastSyncMillis
                }

                // 同一个密码错误只弹一次，用户关闭后不被状态流反复拉回弹窗。
                val passwordErrorKey = if (statusOwnedByPage) {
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
                        providerLastSyncMillis = providerLastSync,
                        rawCloudStatus = cloudStatus,
                        cloudStatus = scopedCloudStatus,
                        syncStatus = scopedSyncStatus,
                        showPasswordDialog = statusOwnedByPage && (state.showPasswordDialog || showPasswordDialog),
                        passwordError = if (statusOwnedByPage && showPasswordDialog.not()) state.passwordError else false,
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

    // 打开配置弹窗时从已保存配置重新载入，避免上一次未保存的草稿残留。
    fun openConfigDialog() {
        uiState.update { state ->
            val saved = state.savedConfig
            state.copy(
                showConfigDialog = true,
                webDav = saved?.webDav ?: state.webDav,
                s3 = saved?.s3 ?: state.s3,
                testResult = null,
                validationError = null,
            )
        }
    }

    fun dismissConfigDialog() {
        uiState.update { state ->
            val saved = state.savedConfig
            state.copy(
                showConfigDialog = false,
                webDav = saved?.webDav ?: state.webDav,
                s3 = saved?.s3 ?: state.s3,
                testResult = null,
                validationError = null,
            )
        }
    }

    // 测试只验证当前草稿，不落盘；保存按钮负责持久化。
    fun testConnection() {
        val selectedProvider = uiState.value.provider
        val draft = validatedConfig(uiState.value.draftConfig()) ?: return

        launchScoped {
            uiState.update {
                it.copy(
                    testing = true,
                    testResult = null,
                    error = null,
                    webDav = draft.webDav,
                    s3 = draft.s3,
                )
            }

            val result = try {
                storeFactory.create(draft, selectedProvider)?.test()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }

            uiState.update {
                it.copy(
                    testing = false,
                    testResultVersion = it.testResultVersion + 1,
                    testResult = when {
                        result == null -> SyncxTestUiResult.Failure(CloudStoreError.Configuration, null)
                        result.success -> SyncxTestUiResult.Success
                        else -> SyncxTestUiResult.Failure(result.error ?: CloudStoreError.Unknown, result.detail)
                    },
                )
            }
        }
    }

    // 保存仅落盘配置，不触发同步；配置页原有的“保存并测试连接”拆成两个动作。
    fun saveConfig() {
        val current = uiState.value.savedConfig
        val draft = validatedConfig(
            uiState.value.draftConfig()
                .copy(provider = current?.provider ?: uiState.value.provider),
        ) ?: return

        launchScoped {
            uiState.update { it.copy(actionInProgress = true, error = null) }

            try {
                configStore.save(draft)
                uiState.update {
                    it.copy(
                        actionInProgress = false,
                        savedConfig = draft,
                        webDav = draft.webDav,
                        s3 = draft.s3,
                        showConfigDialog = false,
                        testResult = null,
                        validationError = null,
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

    fun requestEnable() {
        val targetProvider = uiState.value.provider
        val normalized = validatedConfig(
            uiState.value.draftConfig().withEnabled(targetProvider, true),
        ) ?: return

        uiState.update {
            it.copy(
                showEnableConfirm = true,
                pendingAccountLabel = normalized.accountLabel(targetProvider),
            )
        }
    }

    // 启用一个提供方不会关掉另一个；已有同步在跑时保持原 account，避免重置远端密钥。
    fun enableSync() {
        val targetProvider = uiState.value.provider
        val normalized = validatedConfig(
            uiState.value.draftConfig().withEnabled(targetProvider, true),
        ) ?: return

        launchScoped {
            uiState.update { it.copy(actionInProgress = true, showEnableConfirm = false, error = null) }

            try {
                val anotherSyncActive = uiState.value.rawCloudStatus?.active == true
                configStore.save(normalized)
                if (anotherSyncActive.not()) {
                    backupRepository.setCloudSyncActive(normalized.accountLabel(targetProvider))
                }
                tracker.markActive(targetProvider)
                // 使用扩展同步设置页预置的密码；它只属于 WebDAV/S3，不会读取 Google Drive 的密码。
                backupRepository.dispatchCloudSync(
                    trigger = if (anotherSyncActive) {
                        CloudSyncTrigger.AppStart
                    } else {
                        CloudSyncTrigger.FirstConnect
                    },
                    password = passwordStore.currentPassword(),
                )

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

    // 停用只关闭当前提供方的开关，不删除云端文件，也不影响另一个扩展提供方或 Google Drive。
    fun disableSync() {
        val savedConfig = uiState.value.savedConfig ?: return
        if (uiState.value.isActive.not()) {
            return
        }

        val targetProvider = uiState.value.provider
        val nextConfig = savedConfig.withEnabled(targetProvider, false)

        launchScoped {
            uiState.update { it.copy(actionInProgress = true, showDisableConfirm = false, error = null) }

            try {
                configStore.save(nextConfig)
                val rawStatus = uiState.value.rawCloudStatus
                val googleActive = rawStatus?.active == true && rawStatus.account?.let {
                    CloudSyncAccounts.isSyncx(it).not()
                } == true

                if (nextConfig.enabledProviders().isEmpty() && googleActive.not()) {
                    backupRepository.setCloudSyncNotConfigured()
                    backupRepository.publishCloudSyncStatus(CloudSyncStatus.Default)
                }

                uiState.update {
                    it.copy(
                        actionInProgress = false,
                        savedConfig = nextConfig,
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

        val trigger = if ((uiState.value.rawCloudStatus?.lastSyncMillis ?: 0L) == 0L) {
            CloudSyncTrigger.FirstConnect
        } else {
            CloudSyncTrigger.AppStart
        }

        backupRepository.dispatchCloudSync(trigger, password = passwordStore.currentPassword())
    }

    // 手动备份只额外写一份带时间戳的快照，自动同步仍使用原文件名。
    fun backupNow() {
        if (uiState.value.backupInProgress) {
            return
        }

        val config = pageConfig() ?: run {
            showOperation(SyncxOperationKind.BackupFailed, error = CloudStoreError.Configuration)
            return
        }

        launchScoped {
            uiState.update { it.copy(backupInProgress = true, operationMessage = null) }

            try {
                val remoteKey = backupRepository.getRemoteBackupKey()
                val password = passwordStore.currentPassword()
                // 远端已知是密文却没有密码或密钥时，宁可报错也不能写出一份明文快照。
                if (password == null && remoteKey.keyEncoded.isBlank() && uiState.value.rawCloudStatus?.encrypted == true) {
                    showOperation(SyncxOperationKind.BackupFailed, error = CloudStoreError.Configuration)
                    return@launchScoped
                }
                val content = backupRepository.createBackupContentSerialized(
                    password = password,
                    keyEncoded = remoteKey.keyEncoded.ifBlank { null },
                    saltEncoded = remoteKey.saltEncoded.ifBlank { null },
                    account = config.accountLabel(config.provider),
                )
                val store = storeFactory.create(config, config.provider)
                if (store == null) {
                    showOperation(SyncxOperationKind.BackupFailed, error = CloudStoreError.Configuration)
                    return@launchScoped
                }

                val fileName = SyncxBackupFiles.snapshotName(timeProvider.systemCurrentTime())
                when (val result = store.write(fileName, content)) {
                    is CloudWriteResult.Success -> {
                        showOperation(SyncxOperationKind.BackupSuccess, fileName = fileName)
                        refreshCloudFilesIfVisible()
                    }

                    is CloudWriteResult.Failure -> {
                        showOperation(SyncxOperationKind.BackupFailed, error = result.error, detail = result.detail)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showOperation(SyncxOperationKind.BackupFailed, error = CloudStoreError.Unknown, detail = e.detail())
            } finally {
                uiState.update { it.copy(backupInProgress = false) }
            }
        }
    }

    // 云端文件管理每次打开都重新拉列表，避免展示上一次会话的旧文件。
    fun openCloudFiles() {
        uiState.update {
            it.copy(
                cloudFilesVisible = true,
                cloudFilesError = null,
                cloudFilesErrorDetail = null,
            )
        }
        refreshCloudFiles()
    }

    fun closeCloudFiles() {
        uiState.update {
            it.copy(
                cloudFilesVisible = false,
                cloudFilesLoading = false,
                deleteCandidate = null,
                showDeleteConfirm = false,
            )
        }
    }

    fun refreshCloudFiles() {
        val config = pageConfig() ?: run {
            uiState.update {
                it.copy(
                    cloudFilesLoading = false,
                    cloudFilesError = CloudStoreError.Configuration,
                    cloudFilesErrorDetail = null,
                )
            }
            return
        }

        launchScoped {
            uiState.update { it.copy(cloudFilesLoading = true, cloudFilesError = null, cloudFilesErrorDetail = null) }

            try {
                val store = storeFactory.create(config, config.provider)
                if (store == null) {
                    uiState.update {
                        it.copy(
                            cloudFilesLoading = false,
                            cloudFilesError = CloudStoreError.Configuration,
                        )
                    }
                    return@launchScoped
                }

                when (val result = store.list(SyncxBackupFilePrefix)) {
                    is CloudListResult.Success -> {
                        uiState.update {
                            it.copy(
                                cloudFilesLoading = false,
                                cloudFiles = result.files.sortedWith(
                                    compareBy<CloudFileInfo> { file ->
                                        if (SyncxBackupFiles.isActive(file.name)) 0 else 1
                                    }.thenByDescending { file -> file.name },
                                ),
                            )
                        }
                    }

                    is CloudListResult.Failure -> {
                        uiState.update {
                            it.copy(
                                cloudFilesLoading = false,
                                cloudFilesError = result.error,
                                cloudFilesErrorDetail = result.detail,
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState.update {
                    it.copy(
                        cloudFilesLoading = false,
                        cloudFilesError = CloudStoreError.Unknown,
                        cloudFilesErrorDetail = e.detail(),
                    )
                }
            }
        }
    }

    fun requestDeleteCloudFile(fileName: String) {
        // 当前自动同步文件是恢复和自动同步的基准，不允许从文件管理里删除。
        if (SyncxBackupFiles.isActive(fileName)) {
            return
        }

        uiState.update {
            it.copy(
                deleteCandidate = fileName,
                showDeleteConfirm = true,
            )
        }
    }

    fun dismissDeleteCloudFile() {
        uiState.update { it.copy(deleteCandidate = null, showDeleteConfirm = false) }
    }

    fun confirmDeleteCloudFile() {
        val fileName = uiState.value.deleteCandidate ?: return
        val config = pageConfig() ?: run {
            showOperation(SyncxOperationKind.DeleteFailed, fileName = fileName, error = CloudStoreError.Configuration)
            return
        }

        launchScoped {
            uiState.update {
                it.copy(
                    showDeleteConfirm = false,
                    deleteCandidate = null,
                    fileActionInProgress = true,
                    operationMessage = null,
                )
            }

            try {
                val store = storeFactory.create(config, config.provider)
                if (store == null) {
                    showOperation(SyncxOperationKind.DeleteFailed, fileName = fileName, error = CloudStoreError.Configuration)
                    return@launchScoped
                }

                when (val result = store.delete(fileName)) {
                    is CloudWriteResult.Success -> {
                        uiState.update { state ->
                            state.copy(cloudFiles = state.cloudFiles.filterNot { it.name == fileName })
                        }
                        showOperation(SyncxOperationKind.DeleteSuccess, fileName = fileName)
                    }

                    is CloudWriteResult.Failure -> {
                        showOperation(SyncxOperationKind.DeleteFailed, fileName = fileName, error = result.error, detail = result.detail)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showOperation(SyncxOperationKind.DeleteFailed, fileName = fileName, error = CloudStoreError.Unknown, detail = e.detail())
            } finally {
                uiState.update { it.copy(fileActionInProgress = false) }
            }
        }
    }

    fun requestRestoreCloudFile(fileName: String) {
        uiState.update {
            it.copy(
                restoreCandidate = fileName,
                showRestoreConfirm = true,
                operationMessage = null,
            )
        }
    }

    fun dismissRestoreCloudFile() {
        uiState.update { it.copy(restoreCandidate = null, showRestoreConfirm = false) }
    }

    fun confirmRestoreCloudFile() {
        val fileName = uiState.value.restoreCandidate ?: return
        uiState.update { it.copy(restoreCandidate = null, showRestoreConfirm = false) }
        restoreSnapshot(fileName = fileName, password = null)
    }

    fun submitRestorePassword(password: String) {
        val fileName = uiState.value.restorePasswordFile ?: return
        if (password.isBlank()) {
            return
        }

        uiState.update {
            it.copy(
                showRestorePasswordDialog = false,
                restorePasswordError = false,
            )
        }
        restoreSnapshot(fileName = fileName, password = password)
    }

    fun dismissRestorePassword() {
        uiState.update {
            it.copy(
                showRestorePasswordDialog = false,
                restorePasswordError = false,
                restorePasswordFile = null,
            )
        }
    }

    // 恢复先解密校验，再覆盖当前同步文件，最后清空本地并按快照导入。
    private fun restoreSnapshot(fileName: String, password: String?) {
        val config = pageConfig() ?: run {
            showOperation(SyncxOperationKind.RestoreFailed, fileName = fileName, error = CloudStoreError.Configuration)
            return
        }

        launchScoped {
            uiState.update {
                it.copy(
                    fileActionInProgress = true,
                    restorePasswordFile = fileName,
                    restorePasswordError = false,
                    operationMessage = null,
                )
            }

            try {
                val store = storeFactory.create(config, config.provider)
                if (store == null) {
                    showOperation(SyncxOperationKind.RestoreFailed, fileName = fileName, error = CloudStoreError.Configuration)
                    return@launchScoped
                }

                val readResult = store.read(fileName)
                if (readResult !is CloudReadResult.Found) {
                    val error = (readResult as? CloudReadResult.Failure)?.error ?: CloudStoreError.NotFound
                    showOperation(
                        SyncxOperationKind.RestoreFailed,
                        fileName = fileName,
                        error = error,
                        detail = (readResult as? CloudReadResult.Failure)?.detail,
                    )
                    return@launchScoped
                }

                val backupContent = try {
                    backupJson.decodeFromString<BackupContent>(readResult.content)
                } catch (e: Exception) {
                    showOperation(SyncxOperationKind.RestoreFailed, fileName = fileName, error = CloudStoreError.HttpApiFailure, detail = "Invalid backup")
                    return@launchScoped
                }

                val remoteKey = backupRepository.getRemoteBackupKey()
                val decrypted = if (backupContent.isEncrypted) {
                    if (password.isNullOrEmpty() && remoteKey.isSet().not()) {
                        uiState.update {
                            it.copy(
                                fileActionInProgress = false,
                                showRestorePasswordDialog = true,
                                restorePasswordFile = fileName,
                            )
                        }
                        return@launchScoped
                    }

                    try {
                        backupRepository.decryptBackupContent(
                            backupContent = backupContent,
                            password = password,
                            keyEncoded = remoteKey.keyEncoded.ifBlank { null },
                        )
                    } catch (e: DecryptWrongPassword) {
                        uiState.update {
                            it.copy(
                                fileActionInProgress = false,
                                showRestorePasswordDialog = true,
                                restorePasswordFile = fileName,
                                restorePasswordError = true,
                            )
                        }
                        return@launchScoped
                    }
                } else {
                    backupContent
                }

                // 先把快照写回自动同步文件，再改本地，避免同步任务读到旧远端后把刚恢复的令牌清掉。
                when (val writeResult = store.write(SyncxBackupFileName, readResult.content)) {
                    is CloudWriteResult.Failure -> {
                        showOperation(
                            SyncxOperationKind.RestoreFailed,
                            fileName = fileName,
                            error = writeResult.error,
                            detail = writeResult.detail,
                        )
                        return@launchScoped
                    }

                    is CloudWriteResult.Success -> Unit
                }

                // 完全按快照覆盖：本地多出来的令牌直接永久删除，不进入回收站。
                servicesRepository.deleteServices(
                    ids = servicesRepository.getServices().map { it.id },
                )
                groupsRepository.getGroups().mapNotNull { it.id }.forEach { groupId ->
                    groupsRepository.deleteGroup(groupId)
                }
                backupRepository.import(decrypted)

                uiState.update {
                    it.copy(
                        restorePasswordFile = null,
                        showRestorePasswordDialog = false,
                        restorePasswordError = false,
                    )
                }
                showOperation(SyncxOperationKind.RestoreSuccess, fileName = fileName)
                refreshCloudFilesIfVisible()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showOperation(SyncxOperationKind.RestoreFailed, fileName = fileName, error = CloudStoreError.Unknown, detail = e.detail())
            } finally {
                uiState.update { it.copy(fileActionInProgress = false) }
            }
        }
    }

    fun consumeOperationMessage() {
        uiState.update { it.copy(operationMessage = null) }
    }

    private fun refreshCloudFilesIfVisible() {
        if (uiState.value.cloudFilesVisible) {
            refreshCloudFiles()
        }
    }

    private fun showOperation(
        kind: SyncxOperationKind,
        fileName: String? = null,
        error: CloudStoreError? = null,
        detail: String? = null,
    ) {
        uiState.update {
            it.copy(
                cloudFilesVisible = false,
                cloudFilesLoading = false,
                operationMessage = SyncxOperationMessage(
                    kind = kind,
                    fileName = fileName,
                    error = error,
                    detail = detail,
                ),
            )
        }
    }

    // 备份和文件管理使用已保存的配置，不要求当前已启用或测试通过。
    private fun pageConfig(): SyncxConfig? {
        val saved = uiState.value.savedConfig ?: return null
        val result = SyncxValidator.validate(saved.copy(provider = uiState.value.provider), uiState.value.provider)
        if (result.error != null) {
            uiState.update { it.copy(validationError = result.error) }
            return null
        }

        uiState.update { it.copy(validationError = null) }
        return result.config
    }

    private fun Exception.detail(): String = this::class.simpleName.orEmpty().ifBlank { "Error" }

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
