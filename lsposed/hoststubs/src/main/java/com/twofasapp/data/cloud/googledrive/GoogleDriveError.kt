// 宿主类型桩（编译期）：与上游 6.1.0 同名同包同签名。
package com.twofasapp.data.cloud.googledrive

enum class GoogleDriveError {
    NetworkUnavailable,
    UserPermissionDenied,
    PlayServicesUnavailable,
    AuthFailure,
    HttpApiFailure,
    FileNotFound,
    CredentialsNotFound,
    Unknown,
}
