package com.twofasapp.feature.syncx.data.webdav

import com.twofasapp.feature.syncx.data.CloudFileInfo
import com.twofasapp.feature.syncx.data.CloudFileStore
import com.twofasapp.feature.syncx.data.CloudListResult
import com.twofasapp.feature.syncx.data.CloudReadResult
import com.twofasapp.feature.syncx.data.CloudStoreError
import com.twofasapp.feature.syncx.data.CloudTestResult
import com.twofasapp.feature.syncx.data.CloudWriteResult
import com.twofasapp.feature.syncx.data.SyncxBackupFiles
import com.twofasapp.feature.syncx.data.WebDavConfig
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
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.URLDecoder
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64

// 标准 WebDAV 读写：GET/PUT/DELETE 维护备份文件，MKCOL 逐级创建目录。
internal class WebDavCloudFileStore(
    private val config: WebDavConfig,
    private val httpClient: HttpClient,
    private val io: CoroutineDispatcher,
) : CloudFileStore {

    private val baseUrl = config.serverUrl.trim().trimEnd('/')
    private val directory = config.directory.trim().trim('/')
    private val authorization = buildAuthorization()
    private val probePath = joinPath(directory, ProbeFileName)

    private fun filePath(fileName: String): String = joinPath(directory, fileName)

    override suspend fun read(fileName: String): CloudReadResult {
        return withContext(io) {
            try {
                val response = execute(method = HttpMethod.Get, url = urlFor(filePath(fileName)))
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

                    code == 404 -> CloudReadResult.NotFound
                    code == 401 || code == 403 -> CloudReadResult.Failure(CloudStoreError.AuthFailure, httpDetail(code))
                    else -> CloudReadResult.Failure(CloudStoreError.HttpApiFailure, httpDetail(code))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CloudReadResult.Failure(e.asCloudStoreError(), e.detail())
            }
        }
    }

    // 首次写入时目录可能还不存在，遇到 404/409 再补建一次。
    override suspend fun write(fileName: String, content: String): CloudWriteResult {
        return withContext(io) {
            try {
                ensureDirectory()?.let { return@withContext it }

                var response = put(filePath(fileName), content)
                var code = response.status.value
                response.bodyAsText()

                if (code == 404 || code == 409) {
                    ensureDirectory()?.let { return@withContext it }
                    response = put(filePath(fileName), content)
                    code = response.status.value
                    response.bodyAsText()
                }

                when {
                    code in 200..299 -> CloudWriteResult.Success
                    code == 401 || code == 403 -> CloudWriteResult.Failure(CloudStoreError.AuthFailure, httpDetail(code))
                    else -> CloudWriteResult.Failure(CloudStoreError.HttpApiFailure, httpDetail(code))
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
                val response = execute(method = HttpMethod.Delete, url = urlFor(filePath(fileName)))
                val code = response.status.value
                response.bodyAsText()

                when {
                    code in 200..299 || code == 404 -> CloudWriteResult.Success
                    code == 401 || code == 403 -> CloudWriteResult.Failure(CloudStoreError.AuthFailure, httpDetail(code))
                    else -> CloudWriteResult.Failure(CloudStoreError.HttpApiFailure, httpDetail(code))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CloudWriteResult.Failure(e.asCloudStoreError(), e.detail())
            }
        }
    }

    // PROPFIND Depth:1 拿目录下所有条目，再按备份文件前缀过滤；不依赖服务端排序。
    override suspend fun list(prefix: String): CloudListResult {
        return withContext(io) {
            try {
                val response = execute(
                    method = Propfind,
                    url = urlFor(directory),
                    body = PropfindBody.toByteArray(Charsets.UTF_8),
                    bodyContentType = ContentType.Application.Xml,
                    headers = mapOf("Depth" to "1"),
                )
                val code = response.status.value
                val body = response.bodyAsText()

                when {
                    code in 200..299 -> CloudListResult.Success(parseFiles(body, prefix))
                    code == 404 -> CloudListResult.Success(emptyList())
                    code == 401 || code == 403 -> CloudListResult.Failure(CloudStoreError.AuthFailure, httpDetail(code))
                    else -> CloudListResult.Failure(CloudStoreError.HttpApiFailure, httpDetail(code))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CloudListResult.Failure(e.asCloudStoreError(), e.detail())
            }
        }
    }

    // 探针文件会真实写入再删除，能同时验证目录创建、PUT 和 DELETE 权限。
    override suspend fun test(): CloudTestResult {
        return withContext(io) {
            try {
                ensureDirectory()?.let {
                    return@withContext CloudTestResult(success = false, error = it.error, detail = it.detail)
                }

                val probeUrl = urlFor(probePath)
                val putResponse = execute(
                    method = HttpMethod.Put,
                    url = probeUrl,
                    body = ProbeContent.toByteArray(Charsets.UTF_8),
                    bodyContentType = ContentType.Text.Plain,
                )
                val putCode = putResponse.status.value
                putResponse.bodyAsText()

                if (putCode !in 200..299) {
                    return@withContext CloudTestResult(
                        success = false,
                        error = if (putCode == 401 || putCode == 403) CloudStoreError.AuthFailure else CloudStoreError.HttpApiFailure,
                        detail = httpDetail(putCode),
                    )
                }

                val deleteResponse = execute(method = HttpMethod.Delete, url = probeUrl)
                val deleteCode = deleteResponse.status.value
                deleteResponse.bodyAsText()

                if (deleteCode in 200..299 || deleteCode == 404) {
                    CloudTestResult.Success
                } else {
                    CloudTestResult(
                        success = false,
                        error = if (deleteCode == 401 || deleteCode == 403) CloudStoreError.AuthFailure else CloudStoreError.HttpApiFailure,
                        detail = httpDetail(deleteCode),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CloudTestResult(success = false, error = e.asCloudStoreError(), detail = e.detail())
            }
        }
    }

    private suspend fun put(path: String, content: String): HttpResponse {
        return execute(
            method = HttpMethod.Put,
            url = urlFor(path),
            body = content.toByteArray(Charsets.UTF_8),
            bodyContentType = ContentType.Application.Json,
        )
    }

    private suspend fun execute(
        method: HttpMethod,
        url: Url,
        body: ByteArray? = null,
        bodyContentType: ContentType? = null,
        headers: Map<String, String> = emptyMap(),
    ): HttpResponse {
        return httpClient.request(url) {
            this.method = method
            authorization?.let { header(HttpHeaders.Authorization, it) }
            headers.forEach { (name, value) -> header(name, value) }

            if (body != null) {
                bodyContentType?.let { contentType(it) }
                setBody(body)
            }
        }
    }

    // 逐级 MKCOL。405 和重定向通常表示目录已经存在，不当失败处理。
    private suspend fun ensureDirectory(): CloudWriteResult.Failure? {
        if (directory.isBlank()) {
            return null
        }

        var current = ""
        for (segment in directory.split('/').filter { it.isNotBlank() }) {
            current = joinPath(current, segment)

            val response = execute(method = WebDavMkcol, url = urlFor(current))
            val code = response.status.value
            response.bodyAsText()

            when {
                code in 200..299 -> Unit
                code == 405 -> Unit
                code in RedirectCodes -> Unit
                code == 401 || code == 403 -> {
                    return CloudWriteResult.Failure(CloudStoreError.AuthFailure, httpDetail(code))
                }

                else -> {
                    return CloudWriteResult.Failure(CloudStoreError.HttpApiFailure, httpDetail(code))
                }
            }
        }

        return null
    }

    // 部分 WebDAV 服务允许匿名访问，所以用户名和密码可以都为空。
    private fun buildAuthorization(): String? {
        if (config.username.isEmpty() && config.password.isEmpty()) {
            return null
        }

        val credentials = "${config.username}:${config.password}".toByteArray(Charsets.UTF_8)
        return "Basic " + Base64.getEncoder().encodeToString(credentials)
    }

    // 路径段单独编码，空格和中文目录名不会被当成两个 segment。
    private fun urlFor(path: String): Url {
        val encodedPath = path.split('/')
            .filter { it.isNotBlank() }
            .joinToString("/") { it.encodeURLPathPart() }

        return Url("$baseUrl/$encodedPath")
    }

    private fun joinPath(vararg parts: String): String {
        return parts
            .flatMap { it.split('/') }
            .filter { it.isNotBlank() }
            .joinToString("/")
    }

    // 不同 WebDAV 服务返回的 XML 前缀不一致，这里只抽取 response/href，不依赖具体命名空间。
    private fun parseFiles(xml: String, prefix: String): List<CloudFileInfo> {
        return ResponseRegex.findAll(xml).mapNotNull { response ->
            val href = HrefRegex.find(response.groupValues[1])?.groupValues?.get(1) ?: return@mapNotNull null
            if (href.trimEnd().endsWith("/")) {
                return@mapNotNull null
            }

            val name = decodeName(href)
            if (SyncxBackupFiles.isManaged(name) && name.startsWith(prefix)) {
                CloudFileInfo(
                    name = name,
                    lastModifiedMillis = LastModifiedRegex.find(response.groupValues[1])
                        ?.groupValues
                        ?.get(1)
                        ?.let(::xmlUnescape)
                        ?.trim()
                        ?.let(::parseHttpDate),
                    sizeBytes = ContentLengthRegex.find(response.groupValues[1])
                        ?.groupValues
                        ?.get(1)
                        ?.trim()
                        ?.toLongOrNull(),
                )
            } else {
                null
            }
        }.distinctBy { it.name }.toList()
    }

    private fun parseHttpDate(value: String): Long? {
        return runCatching {
            ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME)
                .toInstant()
                .toEpochMilli()
        }.getOrNull()
    }

    private fun decodeName(href: String): String {
        val raw = xmlUnescape(href)
            .substringBefore('?')
            .trimEnd('/')
            .substringAfterLast('/')

        return runCatching {
            URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")
        }.getOrDefault(raw)
    }

    private fun xmlUnescape(value: String): String {
        return value
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&amp;", "&")
    }

    private fun httpDetail(code: Int): String = "HTTP $code"

    private fun Exception.asCloudStoreError(): CloudStoreError {
        val name = this::class.simpleName.orEmpty()
        return when {
            this is IOException -> CloudStoreError.NetworkUnavailable
            name.contains("Timeout", ignoreCase = true) -> CloudStoreError.NetworkUnavailable
            else -> CloudStoreError.Unknown
        }
    }

    private fun Exception.detail(): String = this::class.simpleName.orEmpty().ifBlank { "Error" }

    private companion object {
        val Propfind = HttpMethod("PROPFIND")
        val WebDavMkcol = HttpMethod("MKCOL")
        val RedirectCodes = setOf(301, 302, 303, 307, 308)
        const val ProbeFileName = "2fas-syncx-probe.txt"
        const val ProbeContent = "ok"
        const val MaxBackupChars = 100 * 1024 * 1024

        const val PropfindBody = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
            "<d:propfind xmlns:d=\"DAV:\"><d:prop><d:displayname/><d:getcontentlength/><d:getlastmodified/></d:prop></d:propfind>"

        val ResponseRegex = Regex(
            "<(?:[\\w.-]+:)?response\\b[^>]*>(.*?)</(?:[\\w.-]+:)?response>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        val HrefRegex = Regex(
            "<(?:[\\w.-]+:)?href\\b[^>]*>(.*?)</(?:[\\w.-]+:)?href>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        val LastModifiedRegex = Regex(
            "<(?:[\\w.-]+:)?getlastmodified\\b[^>]*>(.*?)</(?:[\\w.-]+:)?getlastmodified>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        val ContentLengthRegex = Regex(
            "<(?:[\\w.-]+:)?getcontentlength\\b[^>]*>(.*?)</(?:[\\w.-]+:)?getcontentlength>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
    }
}
