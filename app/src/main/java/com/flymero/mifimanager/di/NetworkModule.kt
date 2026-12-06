package com.flymero.mifimanager.di

import com.flymero.mifimanager.data.api.DigestAuthInterceptor
import com.flymero.mifimanager.data.api.MiFiApi
import com.flymero.mifimanager.data.api.RouterResponseInterceptor
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    private const val BASE_URL = "http://192.168.1.1/"

    @Provides
    @Singleton
    fun provideDigestAuthInterceptor(): DigestAuthInterceptor = DigestAuthInterceptor()

    @Provides
    @Singleton
    fun provideOkHttpClient(digestAuthInterceptor: DigestAuthInterceptor): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor(RouterResponseInterceptor(digestAuthInterceptor))
            .addInterceptor(digestAuthInterceptor)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    @Provides
    @Singleton
    fun provideRetrofit(okHttpClient: OkHttpClient): Retrofit {
        return Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }

    @Provides
    @Singleton
    fun provideMiFiApi(retrofit: Retrofit): MiFiApi {
        return retrofit.create(MiFiApi::class.java)
    }
}
