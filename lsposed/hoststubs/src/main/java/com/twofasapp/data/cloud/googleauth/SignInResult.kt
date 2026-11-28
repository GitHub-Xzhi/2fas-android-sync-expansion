// 宿主类型桩（编译期）：与上游 6.1.0 同名同包同签名。
package com.twofasapp.data.cloud.googleauth

sealed class SignInResult {
    data class Success(
        val email: String = "",
    ) : SignInResult()

    data class Canceled(
        val reason: CancelReason = CancelReason.Canceled,
    ) : SignInResult()

    data class Failure(
        val reason: Throwable,
    ) : SignInResult()

    enum class CancelReason {
        Canceled,
        PermissionNotGranted,
        NetworkError,
    }
}
