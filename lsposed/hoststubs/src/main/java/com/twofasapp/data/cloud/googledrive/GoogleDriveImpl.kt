// 宿主类型桩（编译期）：与上游 6.1.0 同名同包同签名。
// 只在 CloudModule 替换模块的 singleOf(::GoogleDriveImpl) 里需要构造函数签名。
package com.twofasapp.data.cloud.googledrive

import android.app.Application
import com.twofasapp.common.coroutines.Dispatchers
import com.twofasapp.data.cloud.googleauth.GoogleAuth

// 桩类跨模块引用需要 public 可见性；运行时宿主进程命中官方 internal 实现，不受影响。
class GoogleDriveImpl(
    private val dispatchers: Dispatchers,
    private val context: Application,
    private val googleAuth: GoogleAuth,
) : GoogleDrive {

    override suspend fun getBackupFile(): GoogleDriveFileResult = error("hoststubs: GoogleDriveImpl is compile-only")

    override suspend fun updateBackupFile(backupContent: String): GoogleDriveResult =
        error("hoststubs: GoogleDriveImpl is compile-only")

    override suspend fun deleteBackupFiles(): GoogleDriveResult = error("hoststubs: GoogleDriveImpl is compile-only")
}
