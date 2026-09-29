package com.scheduleplan.di

import com.scheduleplan.data.ble.AndroidFocusPhysiologyController
import com.scheduleplan.data.ble.AndroidCaptureServiceLauncher
import com.scheduleplan.data.ble.CaptureServiceLauncher
import com.scheduleplan.data.local.RoomFocusPhysiologyAnalysisStore
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyAnalysisStore
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyController
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class FocusPhysiologyModule {
    @Binds abstract fun controller(implementation: AndroidFocusPhysiologyController): FocusPhysiologyController
    @Binds abstract fun launcher(implementation: AndroidCaptureServiceLauncher): CaptureServiceLauncher
    @Binds
    abstract fun analysisStore(
        implementation: RoomFocusPhysiologyAnalysisStore
    ): FocusPhysiologyAnalysisStore
}
