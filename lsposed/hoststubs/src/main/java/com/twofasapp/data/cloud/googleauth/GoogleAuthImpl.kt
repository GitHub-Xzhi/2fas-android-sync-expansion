// 宿主类型桩（编译期）：与上游 6.1.0 同名同包同签名。
// 只在 CloudModule 替换模块的 singleOf(::GoogleAuthImpl) 里需要构造函数签名。
package com.twofasapp.data.cloud.googleauth

import android.app.Application
import android.content.Intent
import androidx.activity.result.ActivityResult
import com.twofasapp.common.coroutines.Dispatchers

// 桩类跨模块引用需要 public 可见性；运行时宿主进程命中官方 internal 实现，不受影响。
class GoogleAuthImpl(
    private val dispatchers: Dispatchers,
    private val context: Application,
) : GoogleAuth {

    override suspend fun createSignInIntent(): Intent = error("hoststubs: GoogleAuthImpl is compile-only")

    override suspend fun handleSignInResult(result: ActivityResult): SignInResult =
        error("hoststubs: GoogleAuthImpl is compile-only")

    override suspend fun signOut(): Unit = error("hoststubs: GoogleAuthImpl is compile-only")

    override suspend fun revokeAccess(): Unit = error("hoststubs: GoogleAuthImpl is compile-only")

    override fun accountCredentials(): AccountCredentials? = error("hoststubs: GoogleAuthImpl is compile-only")
}
