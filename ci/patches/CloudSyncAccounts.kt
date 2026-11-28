package com.twofasapp.data.services.domain

/**
 * SyncX 扩展同步把提供方编码在 account 前缀里，Google Drive 账号不带这些前缀。
 * 两个同步设置页都通过这里判断状态归属，避免互相读取对方的账号。
 */
object CloudSyncAccounts {
    const val WEBDAV_PREFIX = "WebDAV · "
    const val S3_PREFIX = "S3 · "

    fun isSyncx(account: String?): Boolean {
        val value = account.orEmpty()
        return value.startsWith(WEBDAV_PREFIX) || value.startsWith(S3_PREFIX)
    }
}
