package com.musicplayer.android.core.network

import android.content.Context
import android.content.pm.ApplicationInfo
import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import kotlinx.serialization.json.Json
import okhttp3.Cache
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import java.io.File
import java.util.concurrent.TimeUnit

class AuthInterceptor(
    private val baseUrlProvider: () -> String? = { null }
) : Interceptor {
    @Volatile
    var authToken: String? = null

    @Volatile
    var onUnauthorizedListener: (() -> Unit)? = null

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val builder = original.newBuilder()

        val token = authToken
        val configuredBase = baseUrlProvider()?.trim()?.toHttpUrlOrNull()
        val isBackendHost = configuredBase != null &&
            configuredBase.host.equals(original.url.host, ignoreCase = true) &&
            configuredBase.port == original.url.port
        if (!token.isNullOrBlank() && isBackendHost) {
            builder.header("Authorization", "Bearer $token")
        }

        return chain.proceed(builder.build())
    }
}

object NetworkClient {
    val DEFAULT_BASE_URL: String
        get() = ServerConfig.DEFAULT_LOCAL_BASE_URL

    @Volatile
    private var currentBaseUrl: String = DEFAULT_BASE_URL

    val authInterceptor = AuthInterceptor(baseUrlProvider = { currentBaseUrl })

    @Volatile
    private var sessionStore: com.musicplayer.android.core.session.SessionManager? = null

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    private val tokenStoreBridge = object : AuthTokenStore {
        override fun getAccessToken(): String? =
            authInterceptor.authToken?.takeIf { it.isNotBlank() } ?: sessionStore?.getToken()

        override fun getRefreshToken(): String? = sessionStore?.getRefreshToken()

        override fun saveTokens(accessToken: String, refreshToken: String?) {
            authInterceptor.authToken = accessToken
            sessionStore?.updateTokens(accessToken, refreshToken)
        }

        override fun onRefreshRejected() {
            authInterceptor.onUnauthorizedListener?.invoke()
        }
    }

    @Volatile
    private var okHttpClient: OkHttpClient? = null

    @Volatile
    private var externalOkHttpClient: OkHttpClient? = null

    /**
     * Dedicated OkHttpClient for third-party CDNs & lyrics services (googlevideo.com, lrclib.net, etc.).
     * Never attaches backend JWT Authorization headers or triggers token refresh/logout.
     */
    fun getExternalOkHttpClient(@Suppress("UNUSED_PARAMETER") context: Context? = null): OkHttpClient {
        return externalOkHttpClient ?: synchronized(this) {
            externalOkHttpClient ?: OkHttpClient.Builder()
                .connectionPool(okhttp3.ConnectionPool(5, 5, TimeUnit.MINUTES))
                .retryOnConnectionFailure(true)
                .followRedirects(true)
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .build()
                .also { externalOkHttpClient = it }
        }
    }

    fun bindSessionManager(sessionManager: com.musicplayer.android.core.session.SessionManager) {
        sessionStore = sessionManager
        val savedToken = sessionManager.getToken()
        if (!savedToken.isNullOrBlank()) {
            authInterceptor.authToken = savedToken
        }
        currentBaseUrl = sessionManager.getBaseUrl()
    }

    fun getOkHttpClient(context: Context? = null): OkHttpClient {
        return okHttpClient ?: synchronized(this) {
            okHttpClient ?: run {
                val isDebug = try {
                    context != null && (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
                } catch (e: Exception) {
                    false
                }

                // Core Optimization: Level.BASIC avoids massive JSON String allocations that flood Logcat and trigger GC stutters
                val loggingLevel = if (isDebug) {
                    HttpLoggingInterceptor.Level.BASIC
                } else {
                    HttpLoggingInterceptor.Level.NONE
                }

                val refreshClient = OkHttpClient.Builder()
                    .connectTimeout(15, TimeUnit.SECONDS)
                    .readTimeout(15, TimeUnit.SECONDS)
                    .build()

                val authenticator = TokenRefreshAuthenticator(
                    tokenStore = tokenStoreBridge,
                    baseUrlProvider = { currentBaseUrl },
                    json = json,
                    refreshClient = refreshClient
                )

                val builder = OkHttpClient.Builder()
                    .connectionPool(okhttp3.ConnectionPool(5, 5, TimeUnit.MINUTES))
                    .retryOnConnectionFailure(true)
                    .addInterceptor(authInterceptor)
                    .authenticator(authenticator)
                    .addInterceptor(HttpLoggingInterceptor().apply {
                        level = loggingLevel
                    })
                    .connectTimeout(15, TimeUnit.SECONDS)
                    .readTimeout(15, TimeUnit.SECONDS)

                if (context != null) {
                    try {
                        val cacheDir = File(context.cacheDir, "http_cache")
                        val cacheSize = 10L * 1024 * 1024 // 10 MB
                        builder.cache(Cache(cacheDir, cacheSize))
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }

                builder.build().also { okHttpClient = it }
            }
        }
    }

    fun createService(baseUrl: String = DEFAULT_BASE_URL, context: Context? = null): MusicApiService {
        val contentType = "application/json".toMediaType()
        val client = getOkHttpClient(context)
        val validBaseUrl = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
        currentBaseUrl = validBaseUrl
        return Retrofit.Builder()
            .baseUrl(validBaseUrl)
            .client(client)
            .addConverterFactory(json.asConverterFactory(contentType))
            .build()
            .create(MusicApiService::class.java)
    }
}
