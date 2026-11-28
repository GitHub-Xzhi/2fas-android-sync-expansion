package com.twofasapp.feature.syncx.ui

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 扩展同步的备份密码只在当前进程内保存，与 Google Drive 的密码状态分开。
 * 首次连接、手动备份和切换提供方都会沿用它，只有用户显式移除密码时才清空。
 */
internal class SyncxBackupPasswordStore {
    private val passwordFlow = MutableStateFlow<String?>(null)

    fun setPassword(password: String?) {
        passwordFlow.value = password
    }

    fun currentPassword(): String? = passwordFlow.value

    fun observePassword(): Flow<String?> = passwordFlow
}
