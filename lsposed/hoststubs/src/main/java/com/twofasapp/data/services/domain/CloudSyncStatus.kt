// 宿主类型桩（编译期）：与上游 6.1.0 同名同包同签名。
package com.twofasapp.data.services.domain

sealed interface CloudSyncStatus {
    data object Default : CloudSyncStatus

    data object Syncing : CloudSyncStatus

    data class Synced(val trigger: CloudSyncTrigger) : CloudSyncStatus

    data class Error(val trigger: CloudSyncTrigger, val error: CloudSyncError) : CloudSyncStatus
}
