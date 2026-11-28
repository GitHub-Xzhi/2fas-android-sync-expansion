package com.twofasapp.feature.syncx.di

import com.twofasapp.common.coroutines.Dispatchers
import com.twofasapp.common.di.KoinModule
import com.twofasapp.data.cloud.googledrive.GoogleDrive
import com.twofasapp.feature.syncx.data.CloudStoreFactory
import com.twofasapp.feature.syncx.data.RoutedGoogleDrive
import com.twofasapp.feature.syncx.data.SyncxActiveProviderTracker
import com.twofasapp.feature.syncx.data.SyncxConfigStore
import com.twofasapp.feature.syncx.data.createSyncxHttpClient
import com.twofasapp.feature.syncx.ui.SyncxBackupPasswordStore
import com.twofasapp.feature.syncx.ui.SyncxBackupSettingsViewModel
import com.twofasapp.feature.syncx.ui.SyncxSettingsViewModel
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModelOf
import org.koin.core.qualifier.named
import org.koin.dsl.module

// SyncX 的 Koin 装配点。HTTP 客户端加限定符，避免覆盖上游 API 客户端。
class SyncxModule : KoinModule {
    override fun provide() = module {
        single(named(SyncxHttpClientQualifier)) { createSyncxHttpClient() }

        single { SyncxConfigStore(androidContext(), get<Dispatchers>().io) }
        single { SyncxActiveProviderTracker(androidContext(), get(), get(), get<Dispatchers>().io) }
        single { SyncxBackupPasswordStore() }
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
                fallback = get(named(GoogleDriveQualifier)),
            )
        }

        viewModelOf(::SyncxSettingsViewModel)
        viewModelOf(::SyncxBackupSettingsViewModel)
    }

    private companion object {
        const val SyncxHttpClientQualifier = "syncxHttpClient"
        const val GoogleDriveQualifier = "syncxGoogleDrive"
    }
}
