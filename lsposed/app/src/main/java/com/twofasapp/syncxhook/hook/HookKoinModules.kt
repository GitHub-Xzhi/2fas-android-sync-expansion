package com.twofasapp.syncxhook.hook

import com.twofasapp.common.coroutines.Dispatchers
import com.twofasapp.data.cloud.googleauth.GoogleAuth
import com.twofasapp.data.cloud.googleauth.GoogleAuthImpl
import com.twofasapp.data.cloud.googledrive.GoogleDrive
import com.twofasapp.data.cloud.googledrive.GoogleDriveImpl
import com.twofasapp.feature.syncx.data.CloudStoreFactory
import com.twofasapp.feature.syncx.data.RoutedGoogleDrive
import com.twofasapp.feature.syncx.data.SyncxActiveProviderTracker
import com.twofasapp.feature.syncx.data.SyncxConfigStoreLike
import com.twofasapp.feature.syncx.data.createSyncxHttpClient
import com.twofasapp.syncxhook.HostState
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.core.module.dsl.bind
import org.koin.core.module.dsl.singleOf
import org.koin.core.qualifier.named
import org.koin.dsl.module

// 宿主 Koin 装配：提供 CloudModule 的替换模块与 SyncX 追加模块。
// 限定符名与变体 feature/syncx 保持一致，官方 WipeGoogleDriveWork 的替换 Hook 也按名取真实实现。
object HookKoinModules {

    const val SyncxGoogleDriveQualifier = "syncxGoogleDrive"
    const val SyncxHttpClientQualifier = "syncxHttpClient"

    // 替换 CloudModule.provide() 的返回值：
    // GoogleAuth 绑定保持官方行为；GoogleDrive 改用限定符绑定真实实现，
    // 未限定的 GoogleDrive 由 syncxModules() 里的 RoutedGoogleDrive 提供。
    fun replacementCloudModules(): List<Module> = listOf(
        module {
            singleOf(::GoogleAuthImpl) { bind<GoogleAuth>() }
            single<GoogleDrive>(named(SyncxGoogleDriveQualifier)) { GoogleDriveImpl(get(), get(), get()) }
        },
    )

    // 追加到 Modules.provide() 返回值尾部：与变体 SyncxModule 等价的装配。
    fun syncxModules(): List<Module> = listOf(
        module {
            single(named(SyncxHttpClientQualifier)) { createSyncxHttpClient() }

            // 配置来源指向宿主进程的 ContentResolver 桥接实现。
            single<SyncxConfigStoreLike> { HostState.hookConfigStore!! }

            single { SyncxActiveProviderTracker(androidContext(), get(), get(), get<Dispatchers>().io) }

            single {
                CloudStoreFactory(
                    httpClient = get(named(SyncxHttpClientQualifier)),
                    timeProvider = get(),
                    io = get<Dispatchers>().io,
                )
            }

            single<GoogleDrive> {
                RoutedGoogleDrive(
                    configStore = get(),
                    backupLocalSource = get(),
                    storeFactory = get(),
                    timeProvider = get(),
                    fallback = get(named(SyncxGoogleDriveQualifier)),
                )
            }
        },
    )
}
