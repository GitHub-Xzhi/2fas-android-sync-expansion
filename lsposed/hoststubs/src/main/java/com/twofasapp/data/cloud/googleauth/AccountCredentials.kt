// 宿主类型桩（编译期）：与上游 6.1.0 同名同包同签名。
package com.twofasapp.data.cloud.googleauth

import android.accounts.Account

data class AccountCredentials(
    val email: String,
    val account: Account,
)
