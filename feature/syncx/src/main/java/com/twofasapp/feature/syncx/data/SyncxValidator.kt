package com.twofasapp.feature.syncx.data

import io.ktor.http.Url

internal enum class SyncxValidationError {
    WebDavUrl,
    WebDavHttpDisabled,
    S3Endpoint,
    S3HttpDisabled,
    S3Region,
    S3Bucket,
    S3AccessKey,
    S3SecretKey,
}

internal data class SyncxValidationResult(
    val config: SyncxConfig?,
    val error: SyncxValidationError?,
)

internal object SyncxValidator {

    // 地址里显式写了 scheme 时返回它对应的 HTTPS 开关值，没写则返回 null。
    fun schemeOf(raw: String): Boolean? {
        val value = raw.trim()

        return when {
            value.startsWith("https://", ignoreCase = true) -> true
            value.startsWith("http://", ignoreCase = true) -> false
            else -> null
        }
    }

    // 切换 HTTPS 开关时把 scheme 显式写进地址；空地址保持空白，不留光秃秃的 https://。
    fun withScheme(raw: String, useHttps: Boolean): String {
        val value = raw.trim()
        if (value.isEmpty()) {
            return raw
        }

        val current = schemeOf(value)
        val prefix = if (useHttps) "https://" else "http://"

        return when {
            current == null -> prefix + value
            current == useHttps -> raw
            else -> prefix + value.drop(if (current) 8 else 7)
        }
    }

    // 校验并补全地址协议。用户只填 host/path 时，根据 HTTPS 开关自动补 scheme。
    fun validate(config: SyncxConfig, provider: SyncxProvider = config.provider): SyncxValidationResult {
        return when (provider) {
            SyncxProvider.WEBDAV -> validateWebDav(config)
            SyncxProvider.S3 -> validateS3(config)
        }
    }

    private fun validateWebDav(config: SyncxConfig): SyncxValidationResult {
        val normalized = normalizeScheme(config.webDav.serverUrl, config.webDav.useHttps)
            ?: return SyncxValidationResult(null, validationError(config.webDav.serverUrl, config.webDav.useHttps, SyncxValidationError.WebDavHttpDisabled, SyncxValidationError.WebDavUrl))

        if (!isUsableUrl(normalized)) {
            return SyncxValidationResult(null, SyncxValidationError.WebDavUrl)
        }

        val normalizedConfig = config.copy(
            webDav = config.webDav.copy(serverUrl = normalized),
        )

        return SyncxValidationResult(normalizedConfig, null)
    }

    private fun validateS3(config: SyncxConfig): SyncxValidationResult {
        val normalized = normalizeScheme(config.s3.endpoint, config.s3.useHttps)
            ?: return SyncxValidationResult(null, validationError(config.s3.endpoint, config.s3.useHttps, SyncxValidationError.S3HttpDisabled, SyncxValidationError.S3Endpoint))

        if (!isUsableUrl(normalized)) {
            return SyncxValidationResult(null, SyncxValidationError.S3Endpoint)
        }
        if (config.s3.region.isBlank()) {
            return SyncxValidationResult(null, SyncxValidationError.S3Region)
        }
        if (config.s3.bucket.isBlank() || config.s3.bucket.contains('/')) {
            return SyncxValidationResult(null, SyncxValidationError.S3Bucket)
        }
        if (config.s3.accessKey.isBlank()) {
            return SyncxValidationResult(null, SyncxValidationError.S3AccessKey)
        }
        if (config.s3.secretKey.isBlank()) {
            return SyncxValidationResult(null, SyncxValidationError.S3SecretKey)
        }

        val normalizedConfig = config.copy(
            s3 = config.s3.copy(endpoint = normalized),
        )

        return SyncxValidationResult(normalizedConfig, null)
    }

    private fun normalizeScheme(raw: String, useHttps: Boolean): String? {
        val value = raw.trim().trimEnd('/')
        if (value.isEmpty()) {
            return null
        }

        return when {
            value.startsWith("https://", ignoreCase = true) -> value.lowercaseScheme()
            value.startsWith("http://", ignoreCase = true) -> if (useHttps) null else value.lowercaseScheme()
            value.contains("://") -> null
            else -> (if (useHttps) "https://" else "http://") + value
        }
    }

    private fun String.lowercaseScheme(): String {
        val separator = indexOf("://")
        return take(separator).lowercase() + drop(separator)
    }

    private fun validationError(raw: String, useHttps: Boolean, httpError: SyncxValidationError, genericError: SyncxValidationError): SyncxValidationError {
        val explicitHttp = raw.trim().startsWith("http://", ignoreCase = true)
        return if (explicitHttp && useHttps) httpError else genericError
    }

    private fun isUsableUrl(value: String): Boolean {
        val url = runCatching { Url(value) }.getOrNull() ?: return false
        return url.host.isNotBlank() && url.parameters.isEmpty() && url.fragment.isEmpty()
    }
}
