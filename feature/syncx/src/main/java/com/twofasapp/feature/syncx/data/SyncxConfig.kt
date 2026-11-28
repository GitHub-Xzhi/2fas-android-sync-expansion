package com.twofasapp.feature.syncx.data

import com.twofasapp.data.services.domain.CloudSyncAccounts
import kotlinx.serialization.Serializable

// 与上游 Google Drive 实现保持一致，扩展同步也使用同一个备份文件名。
internal const val SyncxBackupFileName = "2fas-backup-v4.json"

// 账号字段带有此前缀时，才把当前同步路由到对应扩展提供方。
private const val WebDavAccountPrefix = CloudSyncAccounts.WEBDAV_PREFIX
private const val S3AccountPrefix = CloudSyncAccounts.S3_PREFIX

@Serializable
internal enum class SyncxProvider {
    WEBDAV,
    S3,
}

// WebDAV 表单配置。serverUrl 保存时会补全协议，避免用户每次手写。
@Serializable
internal data class WebDavConfig(
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
    val directory: String = "2fas",
    val useHttps: Boolean = true,
)

// S3 兼容存储配置。endpoint 不包含 bucket，pathStyle 用于 MinIO、R2 等服务。
@Serializable
internal data class S3Config(
    val endpoint: String = "",
    val region: String = "us-east-1",
    val bucket: String = "",
    val prefix: String = "2fas",
    val accessKey: String = "",
    val secretKey: String = "",
    val sessionToken: String = "",
    val pathStyle: Boolean = true,
    val useHttps: Boolean = true,
)

// 用户保存的扩展同步配置。enabled 只表示是否允许接管同步请求。
@Serializable
internal data class SyncxConfig(
    val enabled: Boolean = false,
    val provider: SyncxProvider = SyncxProvider.WEBDAV,
    val webDav: WebDavConfig = WebDavConfig(),
    val s3: S3Config = S3Config(),
) {
    // 上游把 account 原样显示在同步设置页，这里同时把它当作提供方标记。
    fun accountLabel(provider: SyncxProvider = this.provider): String {
        return when (provider) {
            SyncxProvider.WEBDAV -> {
                val hostAndPath = webDav.serverUrl
                    .trim()
                    .removePrefix("https://")
                    .removePrefix("http://")
                    .trimEnd('/')
                val directory = webDav.directory.trim().trim('/')
                val path = listOf(hostAndPath, directory, SyncxBackupFileName)
                    .filter { it.isNotBlank() }
                    .joinToString("/")
                WebDavAccountPrefix + path
            }

            SyncxProvider.S3 -> {
                val bucket = s3.bucket.trim().trim('/')
                val prefix = s3.prefix.trim().trim('/')
                val path = listOf(bucket, prefix, SyncxBackupFileName)
                    .filter { it.isNotBlank() }
                    .joinToString("/")
                S3AccountPrefix + path
            }
        }
    }

    // 从上游 account 反解提供方，避免用户改草稿时误切换正在同步的远端。
    fun providerFromAccount(account: String?): SyncxProvider? {
        return when {
            account?.startsWith(WebDavAccountPrefix) == true -> SyncxProvider.WEBDAV
            account?.startsWith(S3AccountPrefix) == true -> SyncxProvider.S3
            else -> null
        }
    }
}

