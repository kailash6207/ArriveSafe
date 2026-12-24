package com.example.myapplication

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

enum class LiveConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR
}

/**
 * Full-duplex Gemini Live API WebSocket client for ArriveSafe.
 * Streams 16 kHz mono PCM microphone audio up, plays 24 kHz mono PCM speaker audio down,
 * handles barge-in interruptions, and executes ArriveSafe tools mid-conversation.
 */
class GeminiLiveClient(
    private val onStateChanged: (LiveConnectionState, String?) -> Unit,
    private val onTranscript: (isUser: Boolean, text: String) -> Unit,
    private val onExecuteTool: suspend (name: String, args: JSONObject) -> JSONObject
) {
    companion object {
        private const val TAG = "GeminiLiveClient"
        private const val INPUT_SAMPLE_RATE = 16000
        private const val OUTPUT_SAMPLE_RATE = 24000
        private const val CHUNK_BYTES = 2048 // 1024 samples * 2 bytes = 64ms at 16 kHz
    }

    private val client = LiveBackend.webSocketClient()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var webSocket: WebSocket? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var micJob: Job? = null
    private var playbackJob: Job? = null
    private var toolSession: Job? = null
    private var audioOutQueue: Channel<ByteArray>? = null
    private val connectionId = AtomicInteger()

    @Volatile
    private var isClosing = false

    @Volatile
    var isMuted: Boolean = false

    fun connect(sessionToken: String) {
        disconnect()
        val id = connectionId.incrementAndGet()
        toolSession = SupervisorJob(scope.coroutineContext[Job])
        isClosing = false
        onStateChanged(LiveConnectionState.CONNECTING, "Connecting to Gemini Live...")

        webSocket = client.newWebSocket(LiveBackend.liveRequest(sessionToken), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (connectionId.get() == id) handleServerJson(webSocket, bytes.utf8())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (connectionId.get() == id) handleServerJson(webSocket, text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
                if (connectionId.get() == id && !isClosing) {
                    toolSession?.cancel()
                    stopAudio()
                    onStateChanged(
                        if (code == 1000) LiveConnectionState.DISCONNECTED else LiveConnectionState.ERROR,
                        if (code == 1008) "Live access expired or was denied. Sign in again." else "Live connection closed."
                    )
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.e(TAG, "WebSocket connection failed")
                if (connectionId.get() == id && !isClosing) {
                    toolSession?.cancel()
                    stopAudio()
                    val message = when (response?.code) {
                        401 -> "Session expired. Sign in again."
                        403 -> "Live voice is not enabled for this account."
                        429 -> "Live voice is busy. Try again shortly."
                        else -> "Could not connect to the Live voice server."
                    }
                    onStateChanged(LiveConnectionState.ERROR, message)
                }
            }
        })
    }

    fun disconnect() {
        connectionId.incrementAndGet()
        isClosing = true
        toolSession?.cancel()
        toolSession = null
        stopAudio()
        try {
            webSocket?.close(1000, "User stopped")
        } catch (_: Exception) {}
        webSocket = null
        onStateChanged(LiveConnectionState.DISCONNECTED, null)
    }

    fun sendTextTurn(text: String) {
        val ws = webSocket ?: return
        val payload = JSONObject().apply {
            put(
                "clientContent",
                JSONObject().apply {
                    put(
                        "turns",
                        JSONArray().put(
                            JSONObject().apply {
                                put("role", "user")
                                put("parts", JSONArray().put(JSONObject().put("text", text)))
                            }
                        )
                    )
                    put("turnComplete", true)
                }
            )
        }
        ws.send(payload.toString())
    }

    private fun handleServerJson(socket: WebSocket, raw: String) {
        try {
            val json = JSONObject(raw)

            if (json.has("setupComplete")) {
                Log.d(TAG, "Gemini Live setupComplete -> starting audio I/O")
                startAudioPipeline()
                onStateChanged(LiveConnectionState.CONNECTED, "Live — speak anytime")
                return
            }

            json.optJSONObject("error")?.let {
                onStateChanged(LiveConnectionState.ERROR, "Live voice is temporarily unavailable.")
                return
            }

            json.optJSONObject("toolCall")?.let { toolCall ->
                val calls = toolCall.optJSONArray("functionCalls")
                if (calls != null && calls.length() > 0) {
                    handleToolCalls(socket, calls)
                }
            }

            json.optJSONObject("serverContent")?.let { sc ->
                if (sc.optBoolean("interrupted", false)) {
                    flushSpeakerPlayback()
                }

                sc.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotBlank() }?.let { txt ->
                    onTranscript(true, txt.trim())
                }

                sc.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotBlank() }?.let { txt ->
                    onTranscript(false, txt.trim())
                }

                val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts")
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        val part = parts.optJSONObject(i) ?: continue
                        val inlineData = part.optJSONObject("inlineData")
                        if (inlineData != null) {
                            val mime = inlineData.optString("mimeType", "")
                            val b64 = inlineData.optString("data", "")
                            if (mime.startsWith("audio/pcm") && b64.isNotEmpty()) {
                                val pcmBytes = Base64.decode(b64, Base64.DEFAULT)
                                audioOutQueue?.trySend(pcmBytes)
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to handle Live voice frame")
        }
    }

    private fun handleToolCalls(socket: WebSocket, calls: JSONArray) {
        val session = toolSession ?: return
        scope.launch(session) {
            val responses = JSONArray()
            for (i in 0 until calls.length()) {
                val call = calls.optJSONObject(i) ?: continue
                val id = call.optString("id")
                val name = call.optString("name")
                val args = call.optJSONObject("args") ?: JSONObject()
                val result = try {
                    onExecuteTool(name, args)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    JSONObject().put("error", "Tool execution failed")
                }
                responses.put(
                    JSONObject().apply {
                        if (id.isNotEmpty()) put("id", id)
                        put("name", name)
                        put("response", JSONObject().put("result", result))
                    }
                )
            }
            val payload = JSONObject().put(
                "toolResponse",
                JSONObject().put("functionResponses", responses)
            )
            if (isActive) socket.send(payload.toString())
        }
    }

    @SuppressLint("MissingPermission")
    private fun startAudioPipeline() {
        stopAudio()

        val outBufSize = maxOf(
            AudioTrack.getMinBufferSize(
                OUTPUT_SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ),
            8192
        )
        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(OUTPUT_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(outBufSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
            .apply { play() }

        val queue = Channel<ByteArray>(capacity = Channel.UNLIMITED)
        audioOutQueue = queue
        playbackJob = scope.launch {
            for (chunk in queue) {
                if (!isActive || isClosing) break
                try {
                    audioTrack?.write(chunk, 0, chunk.size)
                } catch (_: Exception) {}
            }
        }

        val minInBuf = AudioRecord.getMinBufferSize(
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(CHUNK_BYTES * 2)

        audioRecord = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minInBuf
        )
        if (audioRecord?.state != AudioRecord.STATE_INITIALIZED) {
            onStateChanged(LiveConnectionState.ERROR, "Microphone initialization failed")
            stopAudio()
            return
        }
        audioRecord?.startRecording()

        micJob = scope.launch {
            val buffer = ByteArray(CHUNK_BYTES)
            while (isActive && !isClosing) {
                val read = audioRecord?.read(buffer, 0, buffer.size) ?: break
                if (read > 0 && !isMuted) {
                    val b64 = Base64.encodeToString(buffer, 0, read, Base64.NO_WRAP)
                    val msg = JSONObject().put(
                        "realtimeInput",
                        JSONObject().put(
                            "audio",
                            JSONObject()
                                .put("mimeType", "audio/pcm;rate=$INPUT_SAMPLE_RATE")
                                .put("data", b64)
                        )
                    )
                    webSocket?.send(msg.toString())
                }
            }
        }
    }

    private fun flushSpeakerPlayback() {
        try {
            while (audioOutQueue?.tryReceive()?.isSuccess == true) {
                // Drain queued audio chunks on barge-in
            }
            audioTrack?.apply {
                pause()
                flush()
                play()
            }
        } catch (_: Exception) {}
    }

    private fun stopAudio() {
        micJob?.cancel()
        micJob = null
        playbackJob?.cancel()
        playbackJob = null
        audioOutQueue?.close()
        audioOutQueue = null
        try {
            audioRecord?.stop()
            audioRecord?.release()
        } catch (_: Exception) {}
        audioRecord = null
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.release()
        } catch (_: Exception) {}
        audioTrack = null
    }

}
