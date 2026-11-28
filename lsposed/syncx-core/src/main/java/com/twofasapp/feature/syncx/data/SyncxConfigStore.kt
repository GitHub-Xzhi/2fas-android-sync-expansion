package com.twofasapp.feature.syncx.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.security.KeyStore

// 配置里包含账号密码和 Secret Key，所以单独放加密偏好文件，不进入上游 DataStore 日志链路。
// 模块 App 进程使用；宿主进程由 HookConfigStore 经 ContentResolver 桥接同一份配置。
@Suppress("DEPRECATION")
class SyncxConfigStore(
    context: Context,
    private val io: CoroutineDispatcher,
) : SyncxConfigStoreLike {
    private val appContext = context.applicationContext
    private val mutex = Mutex()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val configFlow = MutableStateFlow<SyncxConfig?>(null)
    private var preferences: SharedPreferences? = null

    override val flow: StateFlow<SyncxConfig?> = configFlow.asStateFlow()

    // 首次读取放到 IO 线程，避免 AndroidKeyStore 初始化卡住 App 启动。
    override suspend fun get(): SyncxConfig {
        return mutex.withLock {
            configFlow.value ?: withContext(io) { readConfig() }.also { configFlow.value = it }
        }
    }

    // 保存用 commit，确保启用同步前配置已经落盘。
    override suspend fun save(config: SyncxConfig) {
        val normalized = config.normalized()
        mutex.withLock {
            withContext(io) {
                val saved = openPreferences()
                    .edit()
                    .putString(ConfigKey, json.encodeToString(normalized))
                    .commit()

                if (saved.not()) {
                    error("Unable to persist SyncX configuration")
                }
            }

            configFlow.value = normalized
        }
    }

    private fun readConfig(): SyncxConfig {
        return try {
            val serialized = openPreferences().getString(ConfigKey, null)
                ?: return SyncxConfig()

            runCatching { json.decodeFromString<SyncxConfig>(serialized).normalized() }
                .getOrElse {
                    Timber.w("SyncX configuration is unreadable (%s)", it::class.simpleName)
                    SyncxConfig()
                }
        } catch (e: Exception) {
            Timber.w("SyncX configuration is unavailable (%s)", e::class.simpleName)
            SyncxConfig()
        }
    }

    private fun openPreferences(): SharedPreferences {
        preferences?.let { return it }

        return synchronized(this) {
            preferences ?: createPreferences().also { preferences = it }
        }
    }

    private fun createPreferences(): SharedPreferences {
        return try {
            createEncryptedPreferences()
        } catch (first: Exception) {
            Timber.w("Recreating SyncX encrypted preferences (%s)", first::class.simpleName)
            recoverPreferences()
        }
    }

    // Keystore 条目失效时重建文件和密钥；这会丢本地扩展配置，但能避免 App 一直启动失败。
    private fun recoverPreferences(): SharedPreferences {
        appContext.deleteSharedPreferences(PreferencesFile)

        runCatching {
            KeyStore.getInstance(AndroidKeyStore).apply { load(null) }.let { keyStore ->
                if (keyStore.containsAlias(KeyAlias)) {
                    keyStore.deleteEntry(KeyAlias)
                }
            }
        }.onFailure {
            Timber.w("Unable to reset SyncX master key (%s)", it::class.simpleName)
        }

        return createEncryptedPreferences()
    }

    private fun createEncryptedPreferences(): SharedPreferences {
        val masterKey = MasterKey.Builder(appContext, KeyAlias)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        return EncryptedSharedPreferences.create(
            appContext,
            PreferencesFile,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    private companion object {
        const val PreferencesFile = "2fas-syncx-config"
        const val KeyAlias = "2fas-syncx-master-key"
        const val ConfigKey = "config"
        const val AndroidKeyStore = "AndroidKeyStore"
    }
}
