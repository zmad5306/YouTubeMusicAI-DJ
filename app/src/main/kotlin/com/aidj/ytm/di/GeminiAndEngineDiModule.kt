package com.aidj.ytm.di

import com.aidj.ytm.data.gemini.GeminiDirectorClient
import com.aidj.ytm.data.gemini.GeminiDirectorClientImpl
import com.aidj.ytm.data.gemini.GeminiTtsClient
import com.aidj.ytm.data.gemini.GeminiTtsClientImpl
import com.aidj.ytm.engine.dj.MoodTracker
import com.aidj.ytm.engine.dj.SessionMoodTracker
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Named
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object GeminiNetworkModule {
    @Provides
    @Singleton
    @Named("geminiHttpClient")
    fun provideGeminiHttpClient(): HttpClient = HttpClient(OkHttp) {
        engine {
            preconfigured = OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(45, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build()
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class GeminiAndEngineBindingsModule {
    @Binds
    @Singleton
    abstract fun bindGeminiDirectorClient(impl: GeminiDirectorClientImpl): GeminiDirectorClient

    @Binds
    @Singleton
    abstract fun bindGeminiTtsClient(impl: GeminiTtsClientImpl): GeminiTtsClient

    @Binds
    @Singleton
    abstract fun bindMoodTracker(impl: SessionMoodTracker): MoodTracker
}
