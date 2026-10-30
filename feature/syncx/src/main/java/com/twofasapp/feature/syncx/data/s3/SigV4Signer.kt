package com.twofasapp.feature.syncx.data.s3

import io.ktor.http.HttpHeaders
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal data class S3Credentials(
    val accessKey: String,
    val secretKey: String,
    val sessionToken: String = "",
)

internal data class S3SignTarget(
    val hostHeader: String,
    val canonicalUri: String,
    val canonicalQuery: String = "",
)

internal data class S3SignedRequest(
    val headers: Map<String, String>,
    val canonicalRequest: String,
    val stringToSign: String,
    val signature: String,
)

// AWS Signature V4 的最小实现，只覆盖 S3 对象读写需要的头部。
internal class SigV4Signer {

    // canonical header 必须排序、小写，并和实际发出的 header 值保持一致。
    fun sign(
        method: String,
        target: S3SignTarget,
        payloadHash: String,
        credentials: S3Credentials,
        region: String,
        now: Instant,
        extraSignedHeaders: Map<String, String> = emptyMap(),
    ): S3SignedRequest {
        val amzDate = AmzDateFormatter.format(now)
        val dateStamp = DateStampFormatter.format(now)

        val canonicalHeadersMap = sortedMapOf<String, String>()
        canonicalHeadersMap["host"] = target.hostHeader
        canonicalHeadersMap["x-amz-content-sha256"] = payloadHash
        canonicalHeadersMap["x-amz-date"] = amzDate

        if (credentials.sessionToken.isNotBlank()) {
            canonicalHeadersMap["x-amz-security-token"] = credentials.sessionToken
        }

        extraSignedHeaders.forEach { (name, value) ->
            canonicalHeadersMap[name.lowercase()] = value
        }

        val canonicalHeaders = canonicalHeadersMap.entries.joinToString(separator = "") { (name, value) ->
            "$name:${normalizeHeaderValue(value)}\n"
        }
        val signedHeaders = canonicalHeadersMap.keys.joinToString(separator = ";")

        val canonicalRequest = listOf(
            method.uppercase(),
            target.canonicalUri,
            target.canonicalQuery,
            canonicalHeaders,
            signedHeaders,
            payloadHash,
        ).joinToString(separator = "\n")

        val scope = "$dateStamp/$region/s3/aws4_request"
        val stringToSign = listOf(
            "AWS4-HMAC-SHA256",
            amzDate,
            scope,
            sha256Hex(canonicalRequest.toByteArray(Charsets.UTF_8)),
        ).joinToString(separator = "\n")

        val signingKey = deriveSigningKey(
            secretKey = credentials.secretKey,
            dateStamp = dateStamp,
            region = region,
        )
        val signature = hmacSha256(signingKey, stringToSign.toByteArray(Charsets.UTF_8)).toHex()

        val authorization = "AWS4-HMAC-SHA256 " +
            "Credential=${credentials.accessKey}/$scope, " +
            "SignedHeaders=$signedHeaders, " +
            "Signature=$signature"

        val headers = linkedMapOf(
            HttpHeaders.Host to target.hostHeader,
            "x-amz-content-sha256" to payloadHash,
            "x-amz-date" to amzDate,
            HttpHeaders.Authorization to authorization,
        )

        if (credentials.sessionToken.isNotBlank()) {
            headers["x-amz-security-token"] = credentials.sessionToken
        }

        extraSignedHeaders.forEach { (name, value) ->
            headers[name] = value
        }

        return S3SignedRequest(
            headers = headers,
            canonicalRequest = canonicalRequest,
            stringToSign = stringToSign,
            signature = signature,
        )
    }

    fun sha256Hex(data: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
        return digest.toHex()
    }

    // 派生链固定为 date -> region -> service -> aws4_request。
    private fun deriveSigningKey(
        secretKey: String,
        dateStamp: String,
        region: String,
    ): ByteArray {
        val dateKey = hmacSha256("AWS4$secretKey".toByteArray(Charsets.UTF_8), dateStamp.toByteArray(Charsets.UTF_8))
        val regionKey = hmacSha256(dateKey, region.toByteArray(Charsets.UTF_8))
        val serviceKey = hmacSha256(regionKey, "s3".toByteArray(Charsets.UTF_8))
        return hmacSha256(serviceKey, "aws4_request".toByteArray(Charsets.UTF_8))
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun normalizeHeaderValue(value: String): String {
        return value.trim().replace(WhitespaceRegex, " ")
    }

    private fun ByteArray.toHex(): String {
        return joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xFF) }
    }

    private companion object {
        val AmzDateFormatter: DateTimeFormatter = DateTimeFormatter
            .ofPattern("yyyyMMdd'T'HHmmss'Z'")
            .withZone(ZoneOffset.UTC)

        val DateStampFormatter: DateTimeFormatter = DateTimeFormatter
            .ofPattern("yyyyMMdd")
            .withZone(ZoneOffset.UTC)

        val WhitespaceRegex = Regex("\\s+")
    }
}
