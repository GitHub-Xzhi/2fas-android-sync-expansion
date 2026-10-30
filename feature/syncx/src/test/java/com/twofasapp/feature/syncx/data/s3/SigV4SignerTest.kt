package com.twofasapp.feature.syncx.data.s3

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class SigV4SignerTest {

    private val signer = SigV4Signer()

    /**
     * AWS S3 文档里的 GET Object 示例，用来确认 SigV4 基础计算没有跑偏。
     */
    @Test
    fun matchesAwsGetObjectExample() {
        val emptyPayloadHash = signer.sha256Hex(ByteArray(0))
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            emptyPayloadHash,
        )

        val signed = signer.sign(
            method = "GET",
            target = S3SignTarget(
                hostHeader = "examplebucket.s3.amazonaws.com",
                canonicalUri = "/test.txt",
            ),
            payloadHash = emptyPayloadHash,
            credentials = S3Credentials(
                accessKey = "AKIAIOSFODNN7EXAMPLE",
                secretKey = "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY",
            ),
            region = "us-east-1",
            now = Instant.parse("2013-05-24T00:00:00Z"),
            extraSignedHeaders = mapOf("range" to "bytes=0-9"),
        )

        assertEquals(
            "f0e8bdb87c964420e857bd35b5d6ed310bd44f0170aba48dd91039c6036bdb41",
            signed.signature,
        )
        assertEquals(
            """
            GET
            /test.txt

            host:examplebucket.s3.amazonaws.com
            range:bytes=0-9
            x-amz-content-sha256:e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855
            x-amz-date:20130524T000000Z

            host;range;x-amz-content-sha256;x-amz-date
            e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855
            """.trimIndent(),
            signed.canonicalRequest,
        )
    }

    @Test
    fun includesSessionTokenInSignedHeaders() {
        val signed = signer.sign(
            method = "PUT",
            target = S3SignTarget(
                hostHeader = "bucket.s3.us-east-1.amazonaws.com",
                canonicalUri = "/2fas/2fas-backup-v4.json",
            ),
            payloadHash = signer.sha256Hex("{}".toByteArray()),
            credentials = S3Credentials(
                accessKey = "access",
                secretKey = "secret",
                sessionToken = "token",
            ),
            region = "us-east-1",
            now = Instant.parse("2026-01-01T00:00:00Z"),
        )

        assertEquals(
            "token",
            signed.headers["x-amz-security-token"],
        )
    }
}
