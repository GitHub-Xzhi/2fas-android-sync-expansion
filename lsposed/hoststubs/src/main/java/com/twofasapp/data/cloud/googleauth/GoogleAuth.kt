// 宿主类型桩（编译期）：与上游 6.1.0 同名同包同签名。
package com.twofasapp.data.cloud.googleauth

import android.content.Intent
import androidx.activity.result.ActivityResult

interface GoogleAuth {
    suspend fun createSignInIntent(): Intent
    suspend fun handleSignInResult(result: ActivityResult): SignInResult
    suspend fun signOut()
    suspend fun revokeAccess()
    fun accountCredentials(): AccountCredentials?
}
