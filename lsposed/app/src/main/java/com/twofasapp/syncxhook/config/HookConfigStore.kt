package com.twofasapp.syncxhook.config

import android.content.Context
import android.util.Log
import com.twofasapp.feature.syncx.data.SyncxConfig
import com.twofasapp.feature.syncx.data.SyncxConfigStoreLike
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

// 宿主进程内的配置存储：直接读写官方 App 自己的 files 目录。
// Android 11+ 的包可见性会拦掉「宿主访问模块 App 的 ContentProvider / package context」，
// 因此配置不再跨进程，而是落在宿主私有目录里，由注入界面直接读写。
class HookConfigStore(context: Context) : SyncxConfigStoreLike {

    private val file = File(context.applicationContext.filesDir, FileName)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val configFlow = MutableStateFlow<SyncxConfig?>(null)

    override val flow: StateFlow<SyncxConfig?> = configFlow.asStateFlow()

    override suspend fun get(): SyncxConfig {
        configFlow.value?.let { return it }
        return refresh()
    }

    override suspend fun save(config: SyncxConfig) {
        val normalized = config.normalized()

        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(json.encodeToString(normalized))
        }.onFailure { Log.w(Tag, "save config failed", it) }

        configFlow.value = normalized
    }

    fun refresh(): SyncxConfig {
        val loaded = runCatching {
            if (file.isFile) {
                json.decodeFromString<SyncxConfig>(file.readText()).normalized()
            } else {
                SyncxConfig()
            }
        }.getOrElse { SyncxConfig() }

        configFlow.value = loaded
        return loaded
    }

    private companion object {
        const val Tag = "SyncxHook"
        const val FileName = "syncx_config.json"
    }
}
