package space.mtlglabs.pocketops.data.remote

import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit

object RelayClientFactory {

    val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = true
    }

    fun buildOkHttpClient(tokenProvider: () -> String): OkHttpClient {
        return OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val token = tokenProvider().trim()
                val req = if (token.isNotEmpty()) {
                    chain.request().newBuilder()
                        .header("Authorization", "Bearer $token")
                        .build()
                } else {
                    chain.request()
                }
                chain.proceed(req)
            }
            .build()
    }

    fun createApi(baseUrl: String, client: OkHttpClient): RelayApi {
        val normalized = baseUrl.trim().trimEnd('/') + "/"
        return Retrofit.Builder()
            .baseUrl(normalized)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(RelayApi::class.java)
    }
}

class SseStreamClient(
    private val baseClient: OkHttpClient
) {
    private val sseClient: OkHttpClient = baseClient.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    fun connect(
        baseUrl: String,
        onEvent: (eventType: String) -> Unit,
        onStateChange: (connected: Boolean) -> Unit,
        onDisconnected: () -> Unit = {}
    ): EventSource? {
        val url = baseUrl.trim().trimEnd('/') + "/api/events/stream"
        val request = runCatching {
            Request.Builder()
                .url(url)
                .header("Accept", "text/event-stream")
                .build()
        }.getOrNull() ?: run {
            onStateChange(false)
            return null
        }

        return EventSources.createFactory(sseClient).newEventSource(
            request,
            object : EventSourceListener() {
                override fun onOpen(eventSource: EventSource, response: Response) {
                    onStateChange(true)
                }

                override fun onEvent(
                    eventSource: EventSource,
                    id: String?,
                    type: String?,
                    data: String
                ) {
                    if (type == "approval_created" || type == "approval_decided" || type == "callback_updated") {
                        onEvent(type)
                    }
                }

                override fun onClosed(eventSource: EventSource) {
                    onStateChange(false)
                    onDisconnected()
                }

                override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                    onStateChange(false)
                    onDisconnected()
                }
            }
        )
    }
}
