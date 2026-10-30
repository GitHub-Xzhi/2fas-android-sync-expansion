package com.twofasapp.feature.syncx.data

import com.twofasapp.common.time.TimeProvider
import com.twofasapp.feature.syncx.data.s3.S3CloudFileStore
import com.twofasapp.feature.syncx.data.webdav.WebDavCloudFileStore
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineDispatcher

// 根据提供方创建具体远端存储；这里也是 URL 规范化的入口。
internal class CloudStoreFactory(
    private val httpClient: HttpClient,
    private val timeProvider: TimeProvider,
    private val io: CoroutineDispatcher,
) {
    fun create(config: SyncxConfig, provider: SyncxProvider = config.provider): CloudFileStore? {
        val normalized = SyncxValidator.validate(config, provider).config ?: return null

        return when (provider) {
            SyncxProvider.WEBDAV -> WebDavCloudFileStore(
                config = normalized.webDav,
                httpClient = httpClient,
                io = io,
            )

            SyncxProvider.S3 -> S3CloudFileStore(
                config = normalized.s3,
                httpClient = httpClient,
                timeProvider = timeProvider,
                io = io,
            )
        }
    }
}
