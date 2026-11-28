// 宿主类型桩（编译期）：与上游 6.1.0 同名同包同签名。
package com.twofasapp.data.cloud.googledrive

sealed interface GoogleDriveResult {
    data object Success : GoogleDriveResult

    data class Failure(
        val error: GoogleDriveError,
        val throwable: Throwable? = null,
    ) : GoogleDriveResult
}
