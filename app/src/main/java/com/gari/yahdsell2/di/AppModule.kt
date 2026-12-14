package com.gari.yahdsell2.di

import com.gari.yahdsell2.BuildConfig
import com.gari.yahdsell2.data.Prefs
import com.gari.yahdsell2.shared.api.YahdApi
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.ktor.client.engine.okhttp.OkHttp
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides
    @Singleton
    fun provideApi(prefs: Prefs): YahdApi = YahdApi(BuildConfig.API_BASE_URL, OkHttp.create(), prefs)
}
