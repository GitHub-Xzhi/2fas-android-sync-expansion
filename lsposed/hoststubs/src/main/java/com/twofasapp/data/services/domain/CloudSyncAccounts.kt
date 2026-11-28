// 宿主类型桩（编译期）：与上游 6.1.0 同名同包同签名。
// 两个前缀为 const，会被编译期内联；isSyncx 为运行时方法，宿主进程命中官方实现。
package com.twofasapp.data.services.domain

object CloudSyncAccounts {
    const val WEBDAV_PREFIX = "WebDAV · "
    const val S3_PREFIX = "S3 · "

    fun isSyncx(account: String?): Boolean {
        val value = account.orEmpty()
        return value.startsWith(WEBDAV_PREFIX) || value.startsWith(S3_PREFIX)
    }
}
