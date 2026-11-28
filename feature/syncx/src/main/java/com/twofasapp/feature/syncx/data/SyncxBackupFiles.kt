package com.twofasapp.feature.syncx.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// 自动同步文件保持原名；手动备份只额外生成带时间戳的快照。
internal const val SyncxBackupFilePrefix = "2fas-backup-v4"
internal const val SyncxSnapshotPrefix = "${SyncxBackupFilePrefix}_"
internal const val SyncxJsonSuffix = ".json"

internal object SyncxBackupFiles {

    // 云端文件管理只关心这组文件，探针和其他对象不显示。
    fun isManaged(name: String): Boolean {
        return name == SyncxBackupFileName ||
            (name.startsWith(SyncxSnapshotPrefix) && name.endsWith(SyncxJsonSuffix))
    }

    fun isSnapshot(name: String): Boolean {
        return name.startsWith(SyncxSnapshotPrefix) && name.endsWith(SyncxJsonSuffix)
    }

    fun isActive(name: String): Boolean {
        return name == SyncxBackupFileName
    }

    // 时间戳使用设备本地时区，便于用户按自己的操作时间识别快照。
    fun snapshotName(timestampMillis: Long): String {
        val formatter = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).apply {
            timeZone = TimeZone.getDefault()
        }
        return "$SyncxSnapshotPrefix${formatter.format(Date(timestampMillis))}$SyncxJsonSuffix"
    }
}
