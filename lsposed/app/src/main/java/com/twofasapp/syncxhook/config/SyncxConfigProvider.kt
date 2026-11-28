package com.twofasapp.syncxhook.config

import android.content.ContentProvider
import android.content.ContentValues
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
}
