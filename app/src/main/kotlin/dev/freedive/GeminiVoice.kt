package dev.freedive

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.util.Base64
import androidx.core.content.edit
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
    ULTRA_CUTE("ultra_cute", "Leda", R.string.voice_style_ultra_cute, 1.28f, 1.12f),
    SWEET("sweet", "Aoede", R.string.voice_style_sweet, 1.16f, 1.10f),
    BUBBLY("bubbly", "Zephyr", R.string.voice_style_bubbly, 1.22f, 1.18f),
    GENTLE("gentle", "Kore", R.string.voice_style_gentle, 1.06f, 1.06f);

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

// Real Gemini TTS audio engine (24kHz 16-bit mono PCM / WAV via generateContent).
// Always dispatches UI callbacks and TTS fallbacks onto the main thread so a background
// thread can never crash with "Can't create handler inside thread that has not called Looper.prepare()".
internal object GeminiVoice {
    private val CANDIDATE_MODELS = listOf(
        "gemini-2.5-flash-preview-tts",
        "gemini-2.5-flash-tts",
        "gemini-2.5-pro-preview-tts"
    )
    private const val DEFAULT_SAMPLE_RATE = 24000
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val generation = AtomicLong(0L)
    @Volatile var activeVoiceName: String = CuteVoicePreset.ULTRA_CUTE.geminiName
    @Volatile var workingModel: String? = null
    @Volatile var lastStatus: String = ""
    @Volatile var lastError: String? = null
    @Volatile private var activeCall: Call? = null
    @Volatile private var activeTrack: AudioTrack? = null

    private data class DecodedAudio(val pcm: ByteArray, val sampleRate: Int)

    fun cleanApiKey(raw: String): String =
        raw.trim().trim('"', '\'').replace(Regex("""\s+"""), "")

    fun canUse(context: Context): Boolean {
        if (!context.useGeminiTts) return false
        val session = ModelSession.current ?: return false
        return session.config.provider == ModelProvider.GEMINI && cleanApiKey(session.config.token).isNotBlank()
    }

    fun statusSummary(context: Context): String {
        val preset = context.cuteVoicePreset
        if (!context.useGeminiTts) {
            return context.getString(R.string.voice_status_local_only)
        }
        val session = ModelSession.current
        if (session == null || session.config.provider != ModelProvider.GEMINI || cleanApiKey(session.config.token).isBlank()) {
            return context.getString(R.string.voice_status_no_key)
        }
        val err = lastError
        val model = workingModel ?: CANDIDATE_MODELS.first()
        return if (!err.isNullOrBlank()) {
            context.getString(R.string.voice_status_error, err)
        } else {
            context.getString(R.string.voice_status_ready, preset.geminiName, model)
        }
    }

    fun speak(
        context: Context,
        text: String,
        onStatus: ((String) -> Unit)? = null,
        fallback: () -> Unit
    ) {
        val app = context.applicationContext
        val session = ModelSession.current
        val apiKey = if (session?.config?.provider == ModelProvider.GEMINI) cleanApiKey(session.config.token) else ""

        fun postFallback(reason: String? = null) {
            main.post {
                if (!reason.isNullOrBlank()) onStatus?.invoke(reason)
                runCatching { fallback() }
            }
        }

        if (!app.useGeminiTts || apiKey.isBlank()) {
            val msg = if (!app.useGeminiTts) app.getString(R.string.voice_status_local_only)
            else app.getString(R.string.voice_status_no_key)
            lastStatus = msg
            postFallback(msg)
            return
        }

        val preset = app.cuteVoicePreset
        activeVoiceName = preset.geminiName
        val token = generation.incrementAndGet()
        cancelPlaybackOnly()

        val stylePrefix = when (preset) {
            CuteVoicePreset.ULTRA_CUTE -> "Speak warmly in an ultra-cute, sweet, cheerful, adorable youthful voice: "
            CuteVoicePreset.SWEET -> "Speak in a warm, sweet, affectionate voice: "
            CuteVoicePreset.BUBBLY -> "Speak in an energetic, bubbly, playful bright voice: "
            CuteVoicePreset.GENTLE -> "Speak in a soft, calm, gentle voice: "
        }

        val modelsToTry = buildList {
            workingModel?.let { add(it) }
            CANDIDATE_MODELS.forEach { if (it !in this) add(it) }
        }

        val payload = JSONObject()
            .put("contents", JSONArray().put(
                JSONObject()
                    .put("role", "user")
                    .put("parts", JSONArray().put(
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

        val mediaType = "application/json; charset=utf-8".toMediaType()
        worker.execute {
            if (generation.get() != token) return@execute
            try {
                var decoded: DecodedAudio? = null
                var usedModel: String? = null
                var firstError: String? = null

                for (model in modelsToTry) {
                    if (generation.get() != token) return@execute
                    val url = "https://${GeminiLive.HOST}/v1beta/models/$model:generateContent"
                    val request = Request.Builder()
                        .url(url)
                        .header("x-goog-api-key", apiKey)
                        .post(payload.toRequestBody(mediaType))
                        .build()

                    val call = client.newCall(request)
                    activeCall = call
                    try {
                        call.execute().use { response ->
                            val body = response.body.string()
                            if (!response.isSuccessful) {
                                val detail = extractErrorMessage(body)
                                val err = "HTTP ${response.code}" + if (detail.isNotBlank()) ": $detail" else ""
                                if (firstError == null) firstError = err
                                // Auth / quota errors will fail on every model, so stop early.
                                if (response.code == 400 && detail.contains("API key", ignoreCase = true) ||
                                    response.code == 401 || response.code == 403 || response.code == 429
                                ) {
                                    firstError = err
                                    decoded = null
                                    usedModel = null
                                    return@use
                                }
                                return@use
                            }
                            val parsed = extractAudio(body)
                            if (parsed != null && parsed.pcm.isNotEmpty()) {
                                decoded = parsed
                                usedModel = model
                            } else if (firstError == null) {
                                firstError = "No audio returned by $model"
                            }
                        }
                    } catch (e: Exception) {
                        if (generation.get() != token) return@execute
                        if (firstError == null) firstError = e.message?.take(100) ?: "Network error"
                    }

                    if (decoded != null) break
                    if (firstError?.startsWith("HTTP 401") == true ||
                        firstError?.startsWith("HTTP 403") == true ||
                        firstError?.startsWith("HTTP 429") == true ||
                        firstError?.contains("API key", ignoreCase = true) == true
                    ) {
                        break
                    }
                }

                if (generation.get() != token) return@execute

                val audio = decoded
                val model = usedModel
                if (audio == null || audio.pcm.isEmpty() || model == null) {
                    val errText = firstError ?: "Gemini TTS unavailable"
                    lastError = errText
                    lastStatus = errText
                    postFallback("Gemini voice fallback ($errText)")
                    return@execute
                }

                workingModel = model
                lastError = null
                val okMsg = "Gemini ${preset.geminiName} active ($model)"
                lastStatus = okMsg
                main.post { onStatus?.invoke(okMsg) }
                playPcm(audio.pcm, audio.sampleRate, token)
            } catch (t: Throwable) {
                if (generation.get() == token) {
                    val errText = t.message?.take(100) ?: t.javaClass.simpleName
                    lastError = errText
                    lastStatus = errText
                    postFallback("Gemini voice fallback ($errText)")
                }
            } finally {
                if (generation.get() == token) activeCall = null
            }
        }
    }

    private fun extractErrorMessage(jsonText: String): String {
        return try {
            val root = JSONObject(jsonText)
            root.optJSONObject("error")?.optString("message").orEmpty().replace('\n', ' ').trim().take(120)
        } catch (_: Exception) {
            ""
        }
    }

    private fun extractAudio(jsonText: String): DecodedAudio? {
        return try {
            val root = JSONObject(jsonText)
            val candidates = root.optJSONArray("candidates") ?: return null
            val parts = candidates.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts") ?: return null
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                val inline = part.optJSONObject("inlineData") ?: part.optJSONObject("inline_data") ?: continue
                val mime = inline.optString("mimeType").ifBlank { inline.optString("mime_type") }
                if (mime.startsWith("audio/") || mime.isBlank()) {
                    val data = inline.optString("data")
                    if (data.isNotBlank()) {
                        val raw = Base64.decode(data, Base64.DEFAULT)
                        val parsedRate = Regex("""rate=(\d+)""").find(mime)?.groupValues?.getOrNull(1)?.toIntOrNull()
                        return stripWavIfNeeded(raw, parsedRate ?: DEFAULT_SAMPLE_RATE)
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun stripWavIfNeeded(raw: ByteArray, fallbackRate: Int): DecodedAudio {
        if (raw.size > 44 &&
            raw[0] == 'R'.code.toByte() && raw[1] == 'I'.code.toByte() &&
            raw[2] == 'F'.code.toByte() && raw[3] == 'F'.code.toByte()
        ) {
            val rate = runCatching {
                ByteBuffer.wrap(raw, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int
            }.getOrNull()?.takeIf { it in 8000..48000 } ?: fallbackRate
            // Find "data" chunk dynamically in case header has extra chunks.
            var pos = 12
            while (pos + 8 <= raw.size) {
                val id = String(raw, pos, 4, Charsets.US_ASCII)
                val size = ByteBuffer.wrap(raw, pos + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (id == "data" && size > 0) {
                    val start = pos + 8
                    val end = minOf(raw.size, start + size)
                    val pcm = raw.copyOfRange(start, end)
                    val even = pcm.size and 1.inv()
                    return DecodedAudio(if (even == pcm.size) pcm else pcm.copyOf(even), rate)
                }
                if (size < 0) break
                pos += 8 + size + (size and 1)
            }
            val pcm = raw.copyOfRange(44, raw.size)
            val even = pcm.size and 1.inv()
            return DecodedAudio(if (even == pcm.size) pcm else pcm.copyOf(even), rate)
        }
        val even = raw.size and 1.inv()
        return DecodedAudio(if (even == raw.size) raw else raw.copyOf(even), fallbackRate.coerceIn(8000, 48000))
    }

    private fun playPcm(pcm: ByteArray, sampleRate: Int, token: Long) {
        if (pcm.isEmpty()) return
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)
        val bufferSize = minBuf.coerceAtLeast(pcm.size.coerceAtMost(48 * 1024))
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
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
            // Wait for the buffered audio to finish playing instead of cutting off at 1.5s.
            val totalFrames = (pcm.size / 2L).coerceAtLeast(1L)
            val maxWaitMs = ((totalFrames * 1000L) / sampleRate + 600L).coerceIn(500L, 45_000L)
            val started = System.currentTimeMillis()
            while (generation.get() == token && System.currentTimeMillis() - started < maxWaitMs) {
                val head = runCatching { track.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(totalFrames)
                if (head >= totalFrames - 128L) break
                try {
                    Thread.sleep(50L)
                } catch (_: InterruptedException) {
                    break
                }
            }
        } catch (_: Throwable) {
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
