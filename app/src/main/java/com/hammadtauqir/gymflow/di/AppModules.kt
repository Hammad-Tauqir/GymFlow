package com.hammadtauqir.gymflow.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import com.hammadtauqir.gymflow.BuildConfig
import com.hammadtauqir.gymflow.core.database.GymFlowDatabase
import com.hammadtauqir.gymflow.core.database.MemberDao
import com.hammadtauqir.gymflow.core.database.PendingEventDao
import com.hammadtauqir.gymflow.core.database.SyncStateDao
import com.hammadtauqir.gymflow.core.device.DeviceIdentity
import com.hammadtauqir.gymflow.core.network.AuthApi
import com.hammadtauqir.gymflow.core.network.AuthInterceptor
import com.hammadtauqir.gymflow.core.network.GymFlowApi
import com.hammadtauqir.gymflow.core.network.SessionExpiryListener
import com.hammadtauqir.gymflow.core.network.SessionSignals
import com.hammadtauqir.gymflow.core.network.TokenAuthenticator
import com.hammadtauqir.gymflow.core.security.EncryptedTokenStore
import com.hammadtauqir.gymflow.core.security.KeystoreTokenCipher
import com.hammadtauqir.gymflow.core.security.TokenCipher
import com.hammadtauqir.gymflow.core.security.TokenStore
import com.hammadtauqir.gymflow.core.sync.EventUploader
import com.hammadtauqir.gymflow.core.sync.NoOpEventUploader
import com.hammadtauqir.gymflow.data.auth.AuthRepository
import com.hammadtauqir.gymflow.data.auth.DefaultAuthRepository
import com.hammadtauqir.gymflow.data.members.DefaultMemberRepository
import com.hammadtauqir.gymflow.data.members.MemberRepository
import com.hammadtauqir.gymflow.data.members.MembersApi
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Named
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object CoreModule {

    @Provides @Singleton
    fun json(): Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = false
    }

    @Provides @Singleton @Named(EncryptedTokenStore.SECURE_PREFS)
    fun securePrefs(@ApplicationContext context: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("secure_prefs") }

    @Provides @Singleton @Named(DeviceIdentity.APP_PREFS)
    fun appPrefs(@ApplicationContext context: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("app_prefs") }

    @Provides @Singleton
    fun database(@ApplicationContext context: Context): GymFlowDatabase =
        Room.databaseBuilder(context, GymFlowDatabase::class.java, GymFlowDatabase.NAME).build()

    @Provides fun memberDao(db: GymFlowDatabase): MemberDao = db.memberDao()
    @Provides fun pendingEventDao(db: GymFlowDatabase): PendingEventDao = db.pendingEventDao()
    @Provides fun syncStateDao(db: GymFlowDatabase): SyncStateDao = db.syncStateDao()
}

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides @Named("baseUrl")
    fun baseUrl(): String = BuildConfig.API_BASE_URL

    @Provides @Singleton
    fun logging(): HttpLoggingInterceptor = HttpLoggingInterceptor().apply {
        // Headers/bodies may contain tokens and passwords: never log them, even in debug.
        level = if (BuildConfig.DEBUG) HttpLoggingInterceptor.Level.BASIC else HttpLoggingInterceptor.Level.NONE
        redactHeader("Authorization")
    }

    @Provides @Singleton @Named("plain")
    fun plainClient(logging: HttpLoggingInterceptor): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .addInterceptor(logging)
        .build()

    @Provides @Singleton @Named("authed")
    fun authedClient(
        @Named("plain") plain: OkHttpClient,
        authInterceptor: AuthInterceptor,
        authenticator: TokenAuthenticator,
    ): OkHttpClient = plain.newBuilder()
        .addInterceptor(authInterceptor)
        .authenticator(authenticator)
        .build()

    @Provides @Singleton
    fun authApi(@Named("plain") client: OkHttpClient, json: Json, @Named("baseUrl") baseUrl: String): AuthApi =
        retrofit(client, json, baseUrl).create(AuthApi::class.java)

    @Provides @Singleton
    fun gymFlowApi(@Named("authed") client: OkHttpClient, json: Json, @Named("baseUrl") baseUrl: String): GymFlowApi =
        retrofit(client, json, baseUrl).create(GymFlowApi::class.java)

    @Provides @Singleton
    fun membersApi(@Named("authed") client: OkHttpClient, json: Json, @Named("baseUrl") baseUrl: String): MembersApi =
        retrofit(client, json, baseUrl).create(MembersApi::class.java)

    private fun retrofit(client: OkHttpClient, json: Json, baseUrl: String): Retrofit = Retrofit.Builder()
        .baseUrl(baseUrl)
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BindingsModule {
    @Binds abstract fun tokenCipher(impl: KeystoreTokenCipher): TokenCipher
    @Binds abstract fun tokenStore(impl: EncryptedTokenStore): TokenStore
    @Binds abstract fun eventUploader(impl: NoOpEventUploader): EventUploader
    @Binds abstract fun authRepository(impl: DefaultAuthRepository): AuthRepository
    @Binds abstract fun memberRepository(impl: DefaultMemberRepository): MemberRepository
    @Binds abstract fun sessionExpiryListener(impl: SessionSignals): SessionExpiryListener
}
