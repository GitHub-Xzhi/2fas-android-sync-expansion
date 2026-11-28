package com.twofasapp.syncxhook.config

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import com.twofasapp.feature.syncx.data.SyncxConfig
import com.twofasapp.feature.syncx.data.SyncxConfigStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json

// 配置共享 Provider：在模块 App 进程内运行，读写 EncryptedSharedPreferences。
// 宿主进程的 HookConfigStore 经 ContentResolver.call() 访问。
class SyncxConfigProvider : ContentProvider() {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private var configStore: SyncxConfigStore? = null

    override fun onCreate(): Boolean {
        val appContext = context ?: return false

        configStore = runCatching {
            SyncxConfigStore(appContext, Dispatchers.IO)
        }.getOrNull()

        return configStore != null
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val store = configStore ?: return null

        return when (method) {
            ConfigContracts.METHOD_GET_CONFIG -> {
                val config = runBlocking { store.get() }
                Bundle().apply {
                    putString(ConfigContracts.KEY_CONFIG, json.encodeToString(config))
                }
            }

            ConfigContracts.METHOD_SET_CONFIG -> {
                val raw = extras?.getString(ConfigContracts.KEY_CONFIG) ?: return null
                val config = runCatching { json.decodeFromString<SyncxConfig>(raw) }.getOrNull()
                    ?: return null

                runBlocking { store.save(config) }
                context?.contentResolver?.notifyChange(ConfigContracts.CONTENT_URI, null)
                Bundle.EMPTY
            }

            // 宿主进程推送的云同步状态快照：写普通偏好并通知同步设置页刷新。
            ConfigContracts.METHOD_PUT_SNAPSHOT -> {
                val appContext = context ?: return null
                val snapshotPrefs = appContext.getSharedPreferences(SnapshotPrefsFile, Context.MODE_PRIVATE)

                snapshotPrefs.edit().apply {
                    putString(ConfigContracts.KEY_ACCOUNT, extras?.getString(ConfigContracts.KEY_ACCOUNT))
                    putString(ConfigContracts.KEY_STATE, extras?.getString(ConfigContracts.KEY_STATE))
                    putLong(ConfigContracts.KEY_LAST_SYNC, extras?.getLong(ConfigContracts.KEY_LAST_SYNC) ?: 0L)
                    putString(ConfigContracts.KEY_REFERENCE, extras?.getString(ConfigContracts.KEY_REFERENCE))
                    putString(ConfigContracts.KEY_SYNC_STATUS, extras?.getString(ConfigContracts.KEY_SYNC_STATUS))
                }.commit()

                appContext.contentResolver.notifyChange(ConfigContracts.SNAPSHOT_URI, null)
                Bundle.EMPTY
            }

            else -> null
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    private companion object {
        const val SnapshotPrefsFile = "2fas-syncx-snapshot"
    }
}
