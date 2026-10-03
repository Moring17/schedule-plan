package com.scheduleplan.di

import com.scheduleplan.BuildConfig
import com.scheduleplan.data.prefs.SecureBackendKeyStore
import com.scheduleplan.data.remote.FocusApiService
import com.scheduleplan.data.sync.focus.*
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object FocusSyncModule {
    @Provides @Singleton fun outcomeSynchronizer(store: RoomFocusPlanOutcomeStore,
        api: com.scheduleplan.data.remote.FocusPlanOutcomeApi, keyStore: SecureBackendKeyStore) =
        FocusPlanOutcomeSynchronizer(store, HttpFocusPlanOutcomeTransport(api, { !keyStore.read().isNullOrBlank() }),
            BuildConfig.BACKEND_ENABLED && BuildConfig.FOCUS_SYNC_ENABLED && BuildConfig.FOCUS_PLAN_OUTCOME_ENABLED,
            BuildConfig.API_BASE_URL)
    @Provides @Singleton fun captureReadiness(database: com.scheduleplan.data.local.AppDatabase) = FocusCaptureReadiness(database)
    @Provides @Singleton fun queue(coordinator: FocusSessionSyncCoordinator): FocusSessionSyncQueue = coordinator
    @Provides @Singleton fun synchronizer(store: RoomFocusSyncStore, api: FocusApiService,
        keyStore: SecureBackendKeyStore): FocusSynchronizer = FocusSynchronizer(store,
            HttpFocusSyncTransport(api, { !keyStore.read().isNullOrBlank() }),
            BuildConfig.BACKEND_ENABLED && BuildConfig.FOCUS_SYNC_ENABLED,
            BuildConfig.FOCUS_RAW_SYNC_ENABLED, BuildConfig.API_BASE_URL)
}
