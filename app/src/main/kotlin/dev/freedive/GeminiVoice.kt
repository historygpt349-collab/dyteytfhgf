package dev.freedive

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Base64
import androidx.core.content.edit
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

internal enum class CuteVoicePreset(
    val id: String,
    val geminiName: String,
    val titleRes: Int,
    val pitch: Float,
    val rate: Float
) {
    ULTRA_CUTE("ultra_cute", "Leda", R.string.voice_style_ultra_cute, 1.30f, 1.15f),
    SWEET("sweet", "Aoede", R.string.voice_style_sweet, 1.18f, 1.12f),
    BUBBLY("bubbly", "Zephyr", R.string.voice_style_bubbly, 1.24f, 1.20f),
    GENTLE("gentle", "Kore", R.string.voice_style_gentle, 1.06f, 1.08f);

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: ULTRA_CUTE
    }
}

internal var Context.cuteVoicePreset: CuteVoicePreset
    get() = CuteVoicePreset.fromId(pipOptions.getString("cute_voice_preset", CuteVoicePreset.ULTRA_CUTE.id))
    set(value) = pipOptions.edit { putString("cute_voice_preset", value.id) }

internal var Context.useGeminiTts: Boolean
    get() = pipOptions.getBoolean("use_gemini_tts", true)
    set(value) = pipOptions.edit { putBoolean("use_gemini_tts", value) }

// Real Gemini TTS audio engine using gemini-2.5-flash-preview-tts (24kHz 16-bit mono PCM).
// Falls back cleanly to ultra-cute on-device PipVoiceOutput when offline or without a Gemini key.
internal object GeminiVoice {
    private const val MODEL = "gemini-2.5-flash-preview-tts"
    private const val SAMPLE_RATE = 24000
    private val worker = Executors.newSingleThreadExecutor()
    private val client = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(18, TimeUnit.SECONDS)
        .build()

    private val generation = AtomicLong(0L)
    @Volatile var activeVoiceName: String = CuteVoicePreset.ULTRA_CUTE.geminiName
    @Volatile private var activeCall: Call? = null
    @Volatile private var activeTrack: AudioTrack? = null

    fun canUse(context: Context): Boolean {
        if (!context.useGeminiTts) return false
        val session = ModelSession.current ?: return false
        return session.config.provider == ModelProvider.GEMINI && session.config.token.isNotBlank()
    }

    fun speak(context: Context, text: String, fallback: () -> Unit) {
        val session = ModelSession.current
        if (!context.useGeminiTts || session == null ||
            session.config.provider != ModelProvider.GEMINI || session.config.token.isBlank()
        ) {
            fallback()
            return
        }
        val apiKey = session.config.token
        val preset = context.cuteVoicePreset
        val token = generation.incrementAndGet()
        cancelPlaybackOnly()

        val stylePrefix = when (preset) {
            CuteVoicePreset.ULTRA_CUTE -> "Speak in an ultra-cute, sweet, cheerful, affectionate voice: "
            CuteVoicePreset.SWEET -> "Speak in a warm, sweet, friendly voice: "
            CuteVoicePreset.BUBBLY -> "Speak in an energetic, bubbly, playful fast voice: "
            CuteVoicePreset.GENTLE -> "Speak in a soft, calm, gentle voice: "
        }

        val url = "https://${GeminiLive.HOST}/v1beta/models/$MODEL:generateContent"
        val payload = JSONObject()
            .put("contents", JSONArray().put(
                JSONObject().put("parts", JSONArray().put(
                    JSONObject().put("text", stylePrefix + text)
                ))
            ))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject()
                    .put("voiceConfig", JSONObject()
                        .put("prebuiltVoiceConfig", JSONObject()
                            .put("voiceName", preset.geminiName)
                        )
                    )
                )
            )
            .toString()

        val request = Request.Builder()
            .url(url)
            .header("x-goog-api-key", apiKey)
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()

        worker.execute {
            if (generation.get() != token) return@execute
            try {
                val call = client.newCall(request)
                activeCall = call
                val pcmBytes = call.execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val body = response.body.string()
                    extractPcmAudio(body)
                }
                if (generation.get() != token) return@execute
                if (pcmBytes == null || pcmBytes.isEmpty()) {
                    fallback()
                    return@execute
                }
                playPcm(pcmBytes, token)
            } catch (_: Exception) {
                if (generation.get() == token) fallback()
            } finally {
                if (generation.get() == token) activeCall = null
            }
        }
    }

    private fun extractPcmAudio(jsonText: String): ByteArray? {
        return try {
            val root = JSONObject(jsonText)
            val candidates = root.optJSONArray("candidates") ?: return null
            val parts = candidates.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts") ?: return null
            for (i in 0 until parts.length()) {
                val inline = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
                val mime = inline.optString("mimeType")
                if (mime.startsWith("audio/") || mime.isBlank()) {
                    val data = inline.optString("data")
                    if (data.isNotBlank()) return Base64.decode(data, Base64.DEFAULT)
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun playPcm(pcm: ByteArray, token: Long) {
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)
        val bufferSize = minBuf.coerceAtLeast(pcm.size.coerceAtMost(32768))
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        activeTrack = track
        try {
            track.play()
            var offset = 0
            val chunk = 4096
            while (offset < pcm.size && generation.get() == token) {
                val toWrite = minOf(chunk, pcm.size - offset)
                val written = track.write(pcm, offset, toWrite)
                if (written <= 0) break
                offset += written
            }
            if (generation.get() == token) {
                val remainingMs = ((pcm.size / 2L) * 1000L / SAMPLE_RATE).coerceIn(100L, 6000L)
                Thread.sleep(minOf(remainingMs, 1500L))
            }
        } catch (_: Exception) {
        } finally {
            try {
                track.stop()
                track.release()
            } catch (_: RuntimeException) {
            }
            if (activeTrack === track) activeTrack = null
        }
    }

    private fun cancelPlaybackOnly() {
        try {
            activeCall?.cancel()
        } catch (_: RuntimeException) {
        }
        activeCall = null
        activeTrack?.let { track ->
            try {
                track.pause()
                track.flush()
                track.stop()
                track.release()
            } catch (_: RuntimeException) {
            }
        }
        activeTrack = null
    }

    fun stop() {
        generation.incrementAndGet()
        cancelPlaybackOnly()
    }
}
