package com.tiritibambix.sharesonic.data.api

import com.google.gson.GsonBuilder
import com.tiritibambix.sharesonic.data.VelvetSession
import okhttp3.Authenticator
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Hands out the Velvet API service. Every service shares one HTTP client, so calls
 * reuse the open connection instead of paying for a new TCP + TLS handshake each time.
 */
object VelvetClient {

    private const val TOKEN_HEADER = "x-access-token"

    private val gson = GsonBuilder().setLenient().create()

    /** One service per server URL and client flavour. */
    private val services = ConcurrentHashMap<String, VelvetApiService>()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            // OkHttp allows 5 simultaneous calls per host by default. Now that all calls
            // share this client, a few slow ones (Auto-DJ batch, folder scan) would make
            // the rest of the app wait.
            .dispatcher(Dispatcher().apply { maxRequestsPerHost = 16 })
            // Kept connections can die silently when the phone changes network: drop idle
            // ones quickly, and ping the HTTP/2 ones so a dead one is noticed.
            .connectionPool(ConnectionPool(5, 1, TimeUnit.MINUTES))
            .pingInterval(15, TimeUnit.SECONDS)
            // Mirror x-access-token as Authorization: Bearer for reverse-proxy compatibility
            .addInterceptor { chain ->
                val original = chain.request()
                val token = original.header(TOKEN_HEADER)
                val request = if (!token.isNullOrEmpty()) {
                    original.newBuilder()
                        .addHeader("Authorization", "Bearer $token")
                        .build()
                } else original
                chain.proceed(request)
            }
            .addInterceptor(HttpLoggingInterceptor().apply {
                level = HttpLoggingInterceptor.Level.BASIC
            })
            .authenticator(TokenAuthenticator)
            .build()
    }

    private val longTimeoutClient: OkHttpClient by lazy {
        client.newBuilder().readTimeout(300, TimeUnit.SECONDS).build()
    }

    /**
     * Used while other calls wait for a new token, so it needs its own dispatcher: on the
     * shared one those waiting calls could hold every slot and the login would never start.
     */
    private val signInClient: OkHttpClient by lazy {
        client.newBuilder()
            .authenticator(Authenticator.NONE)
            .dispatcher(Dispatcher())
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    /** @throws IllegalArgumentException when [serverUrl] is not a valid http(s) URL. */
    fun build(serverUrl: String): VelvetApiService =
        service("default", serverUrl) { client }

    /**
     * Longer read timeout for heavy whole-folder operations (recursive scan +
     * batch metadata on very large folders): the server walks its filesystem
     * for these, which can take well over the default 60 s on big libraries.
     * Keep normal calls on [build].
     */
    fun buildLongTimeout(serverUrl: String): VelvetApiService =
        service("long", serverUrl) { longTimeoutClient }

    /** For [VelvetSession] only: logs in without ever triggering another re-login. */
    fun buildForSignIn(serverUrl: String): VelvetApiService =
        service("sign-in", serverUrl) { signInClient }

    private fun service(flavour: String, serverUrl: String, http: () -> OkHttpClient): VelvetApiService {
        val baseUrl = serverUrl.trimEnd('/') + "/"
        return services.getOrPut("$flavour $baseUrl") {
            Retrofit.Builder()
                .baseUrl(baseUrl)
                .client(http())
                .addConverterFactory(GsonConverterFactory.create(gson))
                .build()
                .create(VelvetApiService::class.java)
        }
    }

    /** The server refused the token (401): get a valid one and replay the call, once. */
    private object TokenAuthenticator : Authenticator {
        override fun authenticate(route: Route?, response: Response): Request? {
            val request = response.request
            // No token on the call = a login or a pairing: a 401 there is the real answer.
            val refused = request.header(TOKEN_HEADER) ?: return null
            if (response.priorResponse?.code == 401) return null
            val token = VelvetSession.renewBlocking(request.url.toString(), refused) ?: return null
            return request.newBuilder()
                .header(TOKEN_HEADER, token)
                .header("Authorization", "Bearer $token")
                .build()
        }
    }
}
