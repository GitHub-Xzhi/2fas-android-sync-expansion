package com.twofasapp.feature.syncx.data.s3

import com.twofasapp.common.time.TimeProvider
import com.twofasapp.feature.syncx.data.CloudFileInfo
import com.twofasapp.feature.syncx.data.CloudFileStore
import com.twofasapp.feature.syncx.data.CloudListResult
import com.twofasapp.feature.syncx.data.CloudReadResult
import com.twofasapp.feature.syncx.data.CloudStoreError
import com.twofasapp.feature.syncx.data.CloudTestResult
import com.twofasapp.feature.syncx.data.CloudWriteResult
import com.twofasapp.feature.syncx.data.S3Config
import com.twofasapp.feature.syncx.data.SyncxBackupFiles
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.Url
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant

// S3 兼容对象存储。用 SigV4 直连 HTTP，避免引入完整 AWS SDK。
internal class S3CloudFileStore(
    private val config: S3Config,
    private val httpClient: HttpClient,
    private val timeProvider: TimeProvider,
    private val io: CoroutineDispatcher,
) : CloudFileStore {

    private val signer = SigV4Signer()
    private val credentials = S3Credentials(
        accessKey = config.accessKey.trim(),
        secretKey = config.secretKey,
        sessionToken = config.sessionToken.trim(),
    )
    private val region = config.region.trim().ifBlank { "us-east-1" }
    private val probeKey = joinKey(config.prefix, ProbeFileName)

    private fun fileKey(fileName: String): String = joinKey(config.prefix, fileName)

    override suspend fun read(fileName: String): CloudReadResult {
        return withContext(io) {
            try {
                val response = execute(method = HttpMethod.Get, target = target(fileKey(fileName)))
                val code = response.status.value
                val body = response.bodyAsText()

                when {
                    code in 200..299 -> {
                        if (body.length > MaxBackupChars) {
                            CloudReadResult.Failure(CloudStoreError.HttpApiFailure, "File too large")
                        } else {
                            CloudReadResult.Found(body)
                        }
                    }

                    else -> CloudReadResult.Failure(
                        error = response.asStoreError(body),
                        detail = response.detail(code, body),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CloudReadResult.Failure(e.asCloudStoreError(), e.detail())
            }
        }
    }

    override suspend fun write(fileName: String, content: String): CloudWriteResult {
        return withContext(io) {
            try {
                val response = execute(
                    method = HttpMethod.Put,
                    target = target(fileKey(fileName)),
                    payload = content.toByteArray(Charsets.UTF_8),
                    bodyContentType = ContentType.Application.Json,
                )
                val code = response.status.value
                val body = response.bodyAsText()

                when {
                    code in 200..299 -> CloudWriteResult.Success
                    else -> CloudWriteResult.Failure(
                        error = response.asStoreError(body),
                        detail = response.detail(code, body),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CloudWriteResult.Failure(e.asCloudStoreError(), e.detail())
            }
        }
    }

    override suspend fun delete(fileName: String): CloudWriteResult {
        return withContext(io) {
            try {
                val response = execute(method = HttpMethod.Delete, target = target(fileKey(fileName)))
                val code = response.status.value
                val body = response.bodyAsText()

                when {
                    code in 200..299 || code == 404 -> CloudWriteResult.Success
                    else -> CloudWriteResult.Failure(
                        error = response.asStoreError(body),
                        detail = response.detail(code, body),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CloudWriteResult.Failure(e.asCloudStoreError(), e.detail())
            }
        }
    }

    // ListObjectsV2 分页列出前缀下的对象，只保留备份文件名前缀匹配的条目。
    override suspend fun list(prefix: String): CloudListResult {
        return withContext(io) {
            try {
                val basePrefix = joinKey(config.prefix, prefix)
                val files = mutableListOf<CloudFileInfo>()
                var continuationToken: String? = null

                do {
                    val query = linkedMapOf(
                        "list-type" to "2",
                        "prefix" to basePrefix,
                    )
                    continuationToken?.let { query["continuation-token"] = it }

                    val response = execute(method = HttpMethod.Get, target = bucketTarget(query))
                    val code = response.status.value
                    val body = response.bodyAsText()

                    if (code !in 200..299) {
                        return@withContext CloudListResult.Failure(
                            error = response.asStoreError(body),
                            detail = response.detail(code, body),
                        )
                    }

                    val page = parseListPage(body)
                    page.objects.forEach { cloudObject ->
                        val name = cloudObject.key.substringAfterLast('/')
                        if (SyncxBackupFiles.isManaged(name) && name.startsWith(prefix)) {
                            files += CloudFileInfo(
                                name = name,
                                lastModifiedMillis = cloudObject.lastModifiedMillis,
                                sizeBytes = cloudObject.sizeBytes,
                            )
                        }
                    }

                    continuationToken = if (page.isTruncated) page.nextToken else null
                } while (continuationToken != null)

                CloudListResult.Success(files.distinctBy { it.name })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CloudListResult.Failure(e.asCloudStoreError(), e.detail())
            }
        }
    }

    override suspend fun test(): CloudTestResult {
        return withContext(io) {
            try {
                val probeTarget = target(probeKey)
                val putResponse = execute(
                    method = HttpMethod.Put,
                    target = probeTarget,
                    payload = ProbeContent.toByteArray(Charsets.UTF_8),
                    bodyContentType = ContentType.Text.Plain,
                )
                val putCode = putResponse.status.value
                val putBody = putResponse.bodyAsText()

                if (putCode !in 200..299) {
                    return@withContext CloudTestResult(
                        success = false,
                        error = putResponse.asStoreError(putBody),
                        detail = putResponse.detail(putCode, putBody),
                    )
                }

                val deleteResponse = execute(method = HttpMethod.Delete, target = probeTarget)
                val deleteCode = deleteResponse.status.value
                val deleteBody = deleteResponse.bodyAsText()

                if (deleteCode in 200..299 || deleteCode == 404) {
                    CloudTestResult.Success
                } else {
                    CloudTestResult(
                        success = false,
                        error = deleteResponse.asStoreError(deleteBody),
                        detail = deleteResponse.detail(deleteCode, deleteBody),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CloudTestResult(success = false, error = e.asCloudStoreError(), detail = e.detail())
            }
        }
    }

    // 每个请求都重新签名，时间戳使用校时结果，避免设备时间偏差导致 SignatureDoesNotMatch。
    private suspend fun execute(
        method: HttpMethod,
        target: Target,
        payload: ByteArray = ByteArray(0),
        bodyContentType: ContentType? = null,
    ): HttpResponse {
        val payloadHash = signer.sha256Hex(payload)
        val signedRequest = signer.sign(
            method = method.value,
            target = target.signTarget,
            payloadHash = payloadHash,
            credentials = credentials,
            region = region,
            now = Instant.ofEpochMilli(timeProvider.realCurrentTime()),
        )

        return httpClient.request(target.url) {
            this.method = method
            signedRequest.headers.forEach { (name, value) -> header(name, value) }

            if (method == HttpMethod.Put) {
                bodyContentType?.let { contentType(it) }
                setBody(payload)
            }
        }
    }

    // pathStyle 决定 bucket 放在路径里还是域名里；签名 host 必须和实际请求 host 一致。
    private fun target(key: String): Target = targetParts(encodedKey = encodeKey(key), query = emptyMap())

    // 列出对象时请求 bucket 根路径并携带 ListObjectsV2 查询参数。
    private fun bucketTarget(query: Map<String, String>): Target = targetParts(encodedKey = "", query = query)

    private fun targetParts(encodedKey: String, query: Map<String, String>): Target {
        val endpoint = Url(config.endpoint.trim().trimEnd('/'))
        val scheme = endpoint.protocol.name
        val host = endpoint.host
        val port = endpoint.port
        val defaultPort = if (scheme == "https") 443 else 80
        val endpointAuthority = authority(host = host, port = port, defaultPort = defaultPort)
        val basePath = endpoint.encodedPath.trimEnd('/')
        val encodedBucket = encodeRfc3986(config.bucket.trim())
        val canonicalQuery = canonicalQuery(query)

        val canonicalUri: String
        val url: String
        val signingHost: String

        if (config.pathStyle) {
            canonicalUri = canonicalUri(
                listOf(basePath, encodedBucket, encodedKey),
            )
            url = "$scheme://$endpointAuthority$canonicalUri"
            signingHost = endpointAuthority
        } else {
            canonicalUri = canonicalUri(
                listOf(basePath, encodedKey),
            )
            signingHost = authority(
                host = "${config.bucket.trim()}.$host",
                port = port,
                defaultPort = defaultPort,
            )
            url = "$scheme://$signingHost$canonicalUri"
        }

        val urlWithQuery = if (canonicalQuery.isEmpty()) url else "$url?$canonicalQuery"

        return Target(
            url = Url(urlWithQuery),
            signTarget = S3SignTarget(
                hostHeader = signingHost,
                canonicalUri = canonicalUri,
                canonicalQuery = canonicalQuery,
            ),
        )
    }

    // SigV4 的 canonical query 必须按参数名排序，并对名和值分别做 RFC3986 编码。
    private fun canonicalQuery(query: Map<String, String>): String {
        return query.entries
            .sortedBy { it.key }
            .joinToString(separator = "&") { (name, value) ->
                "${encodeRfc3986(name)}=${encodeRfc3986(value)}"
            }
    }

    private fun canonicalUri(parts: List<String>): String {
        val path = parts
            .filter { it.isNotEmpty() }
            .joinToString(separator = "/")
            .trim('/')

        return if (path.isEmpty()) "/" else "/$path"
    }

    private fun authority(host: String, port: Int, defaultPort: Int): String {
        val hostForUrl = if (host.contains(":") && host.startsWith("[").not()) "[$host]" else host
        return if (port == defaultPort || port <= 0) hostForUrl else "$hostForUrl:$port"
    }

    private fun encodeKey(key: String): String {
        return key.split('/')
            .filter { it.isNotBlank() }
            .joinToString(separator = "/") { encodeRfc3986(it) }
    }

    // SigV4 要求按未编码的 segment 做 RFC3986 转义，不能直接复用 URL 查询编码。
    private fun encodeRfc3986(value: String): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        return buildString(bytes.size) {
            bytes.forEach { byte ->
                val unsigned = byte.toInt() and 0xFF
                val char = unsigned.toChar()

                if (
                    char in 'A'..'Z' ||
                    char in 'a'..'z' ||
                    char in '0'..'9' ||
                    char == '-' ||
                    char == '_' ||
                    char == '.' ||
                    char == '~'
                ) {
                    append(char)
                } else {
                    append('%')
                    append(HexDigits[unsigned shr 4])
                    append(HexDigits[unsigned and 0x0F])
                }
            }
        }
    }

    private fun joinKey(prefix: String, fileName: String): String {
        return listOf(prefix.trim().trim('/'), fileName)
            .filter { it.isNotBlank() }
            .joinToString(separator = "/")
    }

    // S3 兼容服务常把真实原因放 XML Code 里，状态码本身可能都是 403。
    private fun HttpResponse.asStoreError(body: String): CloudStoreError {
        val code = status.value
        val s3Code = parseS3Code(body)

        return when {
            code == 401 || code == 403 -> CloudStoreError.AuthFailure
            code == 404 -> CloudStoreError.NotFound
            code == 301 || code == 307 || code == 308 -> CloudStoreError.HttpApiFailure
            s3Code != null && s3Code in AuthErrorCodes -> CloudStoreError.AuthFailure
            s3Code != null && s3Code in NotFoundErrorCodes -> CloudStoreError.NotFound
            else -> CloudStoreError.HttpApiFailure
        }
    }

    private fun HttpResponse.detail(code: Int, body: String): String {
        val details = listOfNotNull(
            "HTTP $code",
            parseS3Code(body),
            headers["x-amz-bucket-region"]?.let { "region=$it" },
            Regex("<Region>([^<]{1,64})</Region>").find(body)?.groupValues?.get(1)?.trim()?.let { "region=$it" },
        ).distinct()

        return details.joinToString(separator = ", ")
    }

    private fun parseListPage(body: String): ListPage {
        val objects = ContentsRegex.findAll(body).mapNotNull { contents ->
            val key = KeyRegex.find(contents.groupValues[1])
                ?.groupValues
                ?.get(1)
                ?.let(::xmlUnescape)
                ?.trim()
                ?.ifBlank { null }
                ?: return@mapNotNull null

            CloudListObject(
                key = key,
                lastModifiedMillis = LastModifiedRegex.find(contents.groupValues[1])
                    ?.groupValues
                    ?.get(1)
                    ?.trim()
                    ?.let { value -> runCatching { Instant.parse(value).toEpochMilli() }.getOrNull() },
                sizeBytes = SizeRegex.find(contents.groupValues[1])
                    ?.groupValues
                    ?.get(1)
                    ?.trim()
                    ?.toLongOrNull(),
            )
        }.toList()

        val isTruncated = TruncatedRegex.find(body)
            ?.groupValues
            ?.get(1)
            ?.trim()
            ?.equals("true", ignoreCase = true)
            ?: false

        val nextToken = NextTokenRegex.find(body)
            ?.groupValues
            ?.get(1)
            ?.let(::xmlUnescape)
            ?.trim()
            ?.ifBlank { null }

        return ListPage(objects = objects, isTruncated = isTruncated, nextToken = nextToken)
    }

    private fun xmlUnescape(value: String): String {
        return value
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&amp;", "&")
    }

    private fun parseS3Code(body: String): String? {
        return Regex("<Code>([^<]{1,100})</Code>")
            .find(body)
            ?.groupValues
            ?.get(1)
            ?.trim()
            ?.ifBlank { null }
    }

    private fun Exception.asCloudStoreError(): CloudStoreError {
        val name = this::class.simpleName.orEmpty()
        return when {
            this is IOException -> CloudStoreError.NetworkUnavailable
            name.contains("Timeout", ignoreCase = true) -> CloudStoreError.NetworkUnavailable
            else -> CloudStoreError.Unknown
        }
    }

    private fun Exception.detail(): String = this::class.simpleName.orEmpty().ifBlank { "Error" }

    private data class Target(
        val url: Url,
        val signTarget: S3SignTarget,
    )

    private data class ListPage(
        val objects: List<CloudListObject>,
        val isTruncated: Boolean,
        val nextToken: String?,
    )

    private data class CloudListObject(
        val key: String,
        val lastModifiedMillis: Long?,
        val sizeBytes: Long?,
    )

    private companion object {
        const val ProbeFileName = "2fas-syncx-probe.txt"
        const val ProbeContent = "ok"
        const val MaxBackupChars = 100 * 1024 * 1024

        val HexDigits = "0123456789ABCDEF".toCharArray()
        val ContentsRegex = Regex(
            "<(?:[\\w.-]+:)?Contents\\b[^>]*>(.*?)</(?:[\\w.-]+:)?Contents>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        val KeyRegex = Regex(
            "<(?:[\\w.-]+:)?Key\\b[^>]*>(.*?)</(?:[\\w.-]+:)?Key>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        val LastModifiedRegex = Regex(
            "<(?:[\\w.-]+:)?LastModified\\b[^>]*>(.*?)</(?:[\\w.-]+:)?LastModified>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        val SizeRegex = Regex(
            "<(?:[\\w.-]+:)?Size\\b[^>]*>(.*?)</(?:[\\w.-]+:)?Size>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        val TruncatedRegex = Regex(
            "<(?:[\\w.-]+:)?IsTruncated\\b[^>]*>(.*?)</(?:[\\w.-]+:)?IsTruncated>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        val NextTokenRegex = Regex(
            "<(?:[\\w.-]+:)?NextContinuationToken\\b[^>]*>(.*?)</(?:[\\w.-]+:)?NextContinuationToken>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        val AuthErrorCodes = setOf(
            "AccessDenied",
            "InvalidAccessKeyId",
            "SignatureDoesNotMatch",
            "AuthorizationHeaderMalformed",
            "InvalidToken",
            "ExpiredToken",
        )
        val NotFoundErrorCodes = setOf(
            "NoSuchBucket",
            "NoSuchKey",
        )
    }
}
