package dev.freedive

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import androidx.core.content.edit
import java.util.Locale

internal var Context.speakAloud: Boolean
    get() = pipOptions.getBoolean("speak_aloud", true)
    set(value) = pipOptions.edit { putBoolean("speak_aloud", value) }

// Cute voice engine: routes to real Gemini TTS (Leda/Aoede/Zephyr/Kore) when a Gemini API key is active,
// with instant ultra-cute high-pitch on-device TTS fallback strictly on the main thread.
internal object PipVoiceOutput {
    private const val MAX_SPOKEN_CHARS = 220
    private val devanagari = Regex("[\\u0900-\\u097F]")
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var engine: TextToSpeech? = null
    @Volatile private var initializing = false
    @Volatile private var ready = false
    @Volatile private var pendingText: String? = null
    @Volatile private var pendingPreset: CuteVoicePreset = CuteVoicePreset.ULTRA_CUTE
    @Volatile private var appContext: Context? = null

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runCatching(block)
        } else {
            main.post { runCatching(block) }
        }
    }

    fun ensure(context: Context) {
        val app = context.applicationContext
        appContext = app
        if (engine != null || initializing) return
        runOnMain {
            if (engine != null || initializing) return@runOnMain
            initializing = true
            try {
                engine = TextToSpeech(app) { status ->
                    runOnMain {
                        initializing = false
                        ready = status == TextToSpeech.SUCCESS
                        if (ready) {
                            val preset = app.cuteVoicePreset
                            applyPreset(preset)
                            val queued = pendingText
                            pendingText = null
                            if (!queued.isNullOrBlank()) speakLocalNow(queued, pendingPreset, flush = true)
                        }
                    }
                }
            } catch (_: Throwable) {
                initializing = false
                engine = null
                ready = false
            }
        }
    }

    private fun applyPreset(preset: CuteVoicePreset) {
        val tts = engine ?: return
        try {
            tts.setPitch(preset.pitch)
            tts.setSpeechRate(preset.rate)
        } catch (_: Throwable) {
        }
    }

    fun speak(
        context: Context,
        raw: String,
        flush: Boolean = true,
        forceLocal: Boolean = false,
        maxChars: Int = MAX_SPOKEN_CHARS,
        onStatus: ((String) -> Unit)? = null
    ) {
        val app = context.applicationContext
        if (!app.speakAloud) {
            onStatus?.let { cb -> runOnMain { cb(app.getString(R.string.voice_status_muted)) } }
            return
        }
        val text = raw.replace(Regex("\\s+"), " ").trim().take(maxChars)
        if (text.isEmpty()) return
        val preset = app.cuteVoicePreset
        if (!forceLocal && GeminiVoice.canUse(app)) {
            if (flush) stopLocal()
            GeminiVoice.speak(app, text, onStatus = onStatus) {
                speakLocal(app, text, preset, flush = true)
            }
            return
        }
        if (onStatus != null && !forceLocal) {
            val msg = if (!app.useGeminiTts) app.getString(R.string.voice_status_local_only)
            else app.getString(R.string.voice_status_no_key)
            runOnMain { onStatus(msg) }
        }
        speakLocal(app, text, preset, flush)
    }

    private fun speakLocal(context: Context, text: String, preset: CuteVoicePreset, flush: Boolean) {
        runOnMain {
            ensure(context)
            if (!ready) {
                pendingText = text
                pendingPreset = preset
                return@runOnMain
            }
            speakLocalNow(text, preset, flush)
        }
    }

    private fun speakLocalNow(text: String, preset: CuteVoicePreset, flush: Boolean) {
        val tts = engine ?: return
        try {
            val wantHindi = devanagari.containsMatchIn(text)
            val targetLocale = if (wantHindi) Locale("hi", "IN") else Locale.getDefault()
            val result = tts.isLanguageAvailable(targetLocale)
            val resolvedLocale = if (result >= TextToSpeech.LANG_AVAILABLE) targetLocale else Locale.US
            tts.language = resolvedLocale
            pickCuteVoice(tts, resolvedLocale)
            applyPreset(preset)
            val mode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            tts.speak(text, mode, null, "pip_${System.nanoTime()}")
        } catch (_: Throwable) {
        }
    }

    private fun pickCuteVoice(tts: TextToSpeech, locale: Locale) {
        try {
            val candidates = tts.voices?.filter {
                it.locale.language == locale.language && !it.isNetworkConnectionRequired
            } ?: return
            val best = candidates.maxByOrNull { voice ->
                var score = voice.quality
                val name = voice.name.lowercase(Locale.ROOT)
                if (name.contains("female") || name.contains("sfg") || name.contains("hid") ||
                    name.contains("hie") || name.contains("iob") || name.contains("tpf") ||
                    name.contains("gba") || name.contains("neural") || name.contains("natural")
                ) score += 100
                if (voice.locale.country.equals(locale.country, true)) score += 20
                score
            }
            if (best != null) tts.voice = best
        } catch (_: Throwable) {
        }
    }

    private fun stopLocal() {
        pendingText = null
        runOnMain {
            try {
                engine?.stop()
            } catch (_: Throwable) {
            }
        }
    }

    fun stop() {
        GeminiVoice.stop()
        stopLocal()
    }

    fun shutdown() {
        stop()
        runOnMain {
            try {
                engine?.shutdown()
            } catch (_: Throwable) {
            }
            engine = null
            initializing = false
            ready = false
        }
    }
}
