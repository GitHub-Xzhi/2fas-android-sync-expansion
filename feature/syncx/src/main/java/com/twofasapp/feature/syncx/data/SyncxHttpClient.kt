package com.twofasapp.feature.syncx.data

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders

// 扩展同步使用独立客户端，避免继承上游 API 的默认域名、重试和 success 策略。
internal fun createSyncxHttpClient(): HttpClient {
    return HttpClient(OkHttp) {
        expectSuccess = false
        followRedirects = false

        // 备份文件很小，超时给足一点，避免慢速 NAS 上频繁失败。
        install(HttpTimeout) {
            requestTimeoutMillis = RequestTimeoutMillis
            connectTimeoutMillis = ConnectTimeoutMillis
            socketTimeoutMillis = RequestTimeoutMillis
        }

        defaultRequest {
            header(HttpHeaders.UserAgent, "2FAS-SyncX/1.0")
        }
    }
}

private const val RequestTimeoutMillis = 60_000L
private const val ConnectTimeoutMillis = 30_000L
