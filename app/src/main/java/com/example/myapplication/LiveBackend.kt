package com.example.myapplication

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CertificatePinner
import okhttp3.ConnectionSpec
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal object LiveBackend {
    data class Session(val token: String, val liveVoiceAllowed: Boolean, val chatAllowed: Boolean)

    class RequestFailed(val status: Int) : IOException()

    val isConfigured = BuildConfig.LIVE_BACKEND_URL.isNotBlank()
    private val origin by lazy { BuildConfig.LIVE_BACKEND_URL.toHttpUrl() }
    private val client by lazy {
        OkHttpClient.Builder()
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
            .followRedirects(false)
            .followSslRedirects(false)
            .callTimeout(10, TimeUnit.SECONDS)
            .apply {
                val pins = BuildConfig.LIVE_BACKEND_PINS
                if (pins.isNotEmpty()) {
                    certificatePinner(CertificatePinner.Builder().add(origin.host, *pins.split(",").toTypedArray()).build())
                }
            }
            .build()
    }

    fun webSocketClient(): OkHttpClient = client.newBuilder()
        .callTimeout(0, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    fun liveRequest(token: String): Request = authorized("live", token).build()

    suspend fun signIn(username: String, password: String): Session {
        val credentials = JSONObject().put("username", username).put("password", password)
        val body = credentials.toString().toRequestBody("application/json".toMediaType())
        val response = execute(Request.Builder().url(endpoint("session")).post(body).build())
        val permissions = response.getJSONObject("permissions")
        return Session(response.getString("token"), permissions.getBoolean("liveVoice"), permissions.optBoolean("chat"))
    }

    suspend fun canUseLive(token: String): Boolean =
        execute(authorized("session", token).build()).getJSONObject("permissions").getBoolean("liveVoice")

    suspend fun signOut(token: String) {
        execute(authorized("session", token).delete().build())
    }

    suspend fun askAssistant(token: String, messages: List<AssistantMessage>): String {
        val payload = JSONObject().put("messages", AssistantHistory.contextForCloud(messages))
        val request = authorized("chat", token)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return execute(request).getString("reply").trim()
    }

    private fun endpoint(name: String) = origin.newBuilder().addPathSegment("v1").addPathSegment(name).build()

    private fun authorized(name: String, token: String): Request.Builder =
        Request.Builder().url(endpoint(name)).header("Authorization", "Bearer $token")

    private suspend fun execute(request: Request): JSONObject = withContext(Dispatchers.IO) {
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw RequestFailed(response.code)
            if (response.code == 204) JSONObject() else JSONObject(response.body?.string().orEmpty())
        }
    }
}
