package com.twofasapp.syncxhook.config

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// 云同步状态快照：由宿主进程写入 Provider 的普通偏好，模块 App 读取。
// 字段用基础类型传输，避免模块 App 依赖宿主类。
data class SyncxSnapshot(
    val account: String? = null,
    val state: String? = null,
    val lastSyncMillis: Long = 0L,
    val reference: String? = null,
    val syncStatus: String? = null,
) {
    val isActive: Boolean get() = state == "ACTIVE"
    val isSyncx: Boolean
        get() = account?.startsWith("WebDAV · ") == true || account?.startsWith("S3 · ") == true
    val encrypted: Boolean get() = reference.isNullOrBlank().not()

    val isSyncing: Boolean get() = syncStatus == "Syncing"
    val hasSyncError: Boolean get() = syncStatus == "Error"
}

// 同步设置页的快照读取与监听。
class SyncxSnapshotRepo(context: Context) {

    private val appContext = context.applicationContext

    private val snapshotFlow = MutableStateFlow<SyncxSnapshot?>(null)

    val flow: StateFlow<SyncxSnapshot?> = snapshotFlow.asStateFlow()

    init {
        appContext.contentResolver.registerContentObserver(
            ConfigContracts.SNAPSHOT_URI,
            false,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    reload()
                }
            },
        )
    }

    fun reload(): SyncxSnapshot {
        val prefs = appContext.getSharedPreferences(SnapshotPrefsFile, Context.MODE_PRIVATE)

        val snapshot = SyncxSnapshot(
            account = prefs.getString(ConfigContracts.KEY_ACCOUNT, null),
            state = prefs.getString(ConfigContracts.KEY_STATE, null),
            lastSyncMillis = prefs.getLong(ConfigContracts.KEY_LAST_SYNC, 0L),
            reference = prefs.getString(ConfigContracts.KEY_REFERENCE, null),
            syncStatus = prefs.getString(ConfigContracts.KEY_SYNC_STATUS, null),
        )

        snapshotFlow.value = snapshot
        return snapshot
    }

    private companion object {
        const val SnapshotPrefsFile = "2fas-syncx-snapshot"
    }
}
