package com.stillcent.di

import com.stillcent.pipeline.HomeSyncDelegate
import com.stillcent.ui.home.HomeSyncDelegateImpl
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class HomeSyncModule {

    @Binds
    @Singleton
    abstract fun bindHomeSyncDelegate(impl: HomeSyncDelegateImpl): HomeSyncDelegate
}
