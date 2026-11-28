package com.twofasapp.syncxhook.config

import android.content.Context
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.twofasapp.feature.syncx.data.SyncxConfig
import com.twofasapp.feature.syncx.data.SyncxConfigStoreLike
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

// 宿主进程的配置桥接实现：配置本体存于模块 App 的加密偏好，
// 这里经 ContentResolver.call() 读写，并监听 URI 变更自动重载。
class HookConfigStore(
    context: Context,
) : SyncxConfigStoreLike {

    private val appContext = context.applicationContext

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val configFlow = MutableStateFlow<SyncxConfig?>(null)

    override val flow: StateFlow<SyncxConfig?> = configFlow.asStateFlow()

    init {
        // 模块 App 保存配置后 notifyChange，这里在宿主进程内重载。
        // 只监听配置 URI 本身，不跟随快照 URI（notifyForDescendants=false）。
        appContext.contentResolver.registerContentObserver(
            ConfigContracts.CONTENT_URI,
            false,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    GlobalScope.launch { refresh() }
                }
            },
        )
    }

    override suspend fun get(): SyncxConfig {
        configFlow.value?.let { return it }
        return refresh()
    }

    // 宿主侧写入（RoutedGoogleDrive 更新 lastSync 时）回写模块 App 的加密偏好。
    override suspend fun save(config: SyncxConfig) {
        val normalized = config.normalized()
        val payload = Bundle().apply {
            putString(ConfigContracts.KEY_CONFIG, json.encodeToString(normalized))
        }

        appContext.contentResolver.call(
            ConfigContracts.CONTENT_URI,
            ConfigContracts.METHOD_SET_CONFIG,
            null,
            payload,
        )

        // 本地流立即生效；模块 App 的 notifyChange 之后观察者会再刷新一次，结果一致。
        configFlow.value = normalized
    }

    suspend fun refresh(): SyncxConfig {
        val loaded = runCatching {
            appContext.contentResolver
                .call(ConfigContracts.CONTENT_URI, ConfigContracts.METHOD_GET_CONFIG, null, null)
                ?.getString(ConfigContracts.KEY_CONFIG)
                ?.let { raw -> json.decodeFromString<SyncxConfig>(raw).normalized() }
        }.getOrNull() ?: SyncxConfig()

        configFlow.value = loaded
        return loaded
    }
}
