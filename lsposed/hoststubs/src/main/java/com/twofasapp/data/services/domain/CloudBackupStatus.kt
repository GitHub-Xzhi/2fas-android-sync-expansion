// 宿主类型桩（编译期）：与上游 6.1.0 同名同包同签名。
// observeCloudBackupStatus 的包装 Hook 会在宿主进程中构造该类，参数顺序必须一致。
package com.twofasapp.data.services.domain

data class CloudBackupStatus(
    val active: Boolean,
    val account: String? = null,
    val lastSyncMillis: Long = 0L,
    val reference: String? = null,
) {
    val encrypted: Boolean
        get() = reference.isNullOrBlank().not()
}
