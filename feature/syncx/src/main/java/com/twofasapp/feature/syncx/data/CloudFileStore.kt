package com.twofasapp.feature.syncx.data

// 扩展同步只关心远端备份文件的读写，不碰上游的备份内容和加密逻辑。

// detail 只放状态码或异常类型，避免把凭据写进日志。
internal enum class CloudStoreError {
    AuthFailure,
    NotFound,
    NetworkUnavailable,
    HttpApiFailure,
    Configuration,
    Unknown,
}

// 读结果单独区分 NotFound，上游同步逻辑靠它决定是首次上传还是合并。
internal sealed interface CloudReadResult {
    data class Found(
        val content: String,
    ) : CloudReadResult

    data object NotFound : CloudReadResult

    data class Failure(
        val error: CloudStoreError,
        val detail: String? = null,
    ) : CloudReadResult
}

// 云端文件管理展示文件名、修改时间和大小；缺失的元信息用 null 表示。
internal data class CloudFileInfo(
    val name: String,
    val lastModifiedMillis: Long? = null,
    val sizeBytes: Long? = null,
)

internal sealed interface CloudListResult {
    data class Success(
        val files: List<CloudFileInfo>,
    ) : CloudListResult

    data class Failure(
        val error: CloudStoreError,
        val detail: String? = null,
    ) : CloudListResult
}

internal sealed interface CloudWriteResult {
    data object Success : CloudWriteResult

    data class Failure(
        val error: CloudStoreError,
        val detail: String? = null,
    ) : CloudWriteResult
}

// test 会写入并删除探针文件，用来确认真实读写权限。
internal data class CloudTestResult(
    val success: Boolean,
    val error: CloudStoreError? = null,
    val detail: String? = null,
) {
    companion object {
        val Success = CloudTestResult(success = true)
    }
}

// WebDAV 和 S3 只需要实现同一套远端文件操作。
// 无参 read/write/delete 仍指向自动同步文件，带 fileName 的方法服务于快照和云端文件管理。
internal interface CloudFileStore {
    suspend fun read(): CloudReadResult = read(SyncxBackupFileName)

    suspend fun read(fileName: String): CloudReadResult

    suspend fun write(content: String): CloudWriteResult = write(SyncxBackupFileName, content)

    suspend fun write(fileName: String, content: String): CloudWriteResult

    suspend fun delete(): CloudWriteResult = delete(SyncxBackupFileName)

    suspend fun delete(fileName: String): CloudWriteResult

    suspend fun list(prefix: String): CloudListResult

    suspend fun test(): CloudTestResult
}
