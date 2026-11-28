package com.twofasapp.feature.syncx.ui

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 扩展同步的备份密码只在当前进程内保存，与 Google Drive 的密码状态分开。
 * 它仅用于启用 WebDAV/S3 时的首次连接，不会影响 Google Drive 的同步。
 */
internal class SyncxBackupPasswordStore {
    private val passwordFlow = MutableStateFlow<String?>(null)

    fun setPassword(password: String?) {
        passwordFlow.value = password
    }

    fun currentPassword(): String? = passwordFlow.value

    fun observePassword(): Flow<String?> = passwordFlow
}
