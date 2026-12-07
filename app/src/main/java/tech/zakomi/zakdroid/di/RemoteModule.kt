package tech.zakomi.zakdroid.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import tech.zakomi.zakdroid.BuildConfig
import tech.zakomi.zakdroid.remote.android.RemoteConfig
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object RemoteModule {
    /** Both devices must run the same versionCode; Remote Control can be switched off at build time. */
    @Provides
    @Singleton
    fun remoteConfig() = RemoteConfig(appVersionCode = BuildConfig.VERSION_CODE, enabled = BuildConfig.REMOTE_CONTROL)
}
