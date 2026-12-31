package dev.freedive

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.provider.Settings
import java.net.URLEncoder

// Lightning-fast direct executor for everyday Hindi/Hinglish/English commands.
// Runs in ~50-150ms without waiting for an LLM round trip, working smoothly on both non-root and rooted phones.
internal object SystemActions {
    private val cameraWord = Regex("""\b(camera|selfie|photo|pic|picture|snap|click)\b|कैमरा|सेल्फी|फोटो|फ़ोटो|तस्वीर""", RegexOption.IGNORE_CASE)
    private val clickWord = Regex("""\b(click|take|capture|snap|shoot|selfie|kheech|khicho|lo|lelo)\b|खींच|क्लिक|ले\s*लो|लो|बनाओ""", RegexOption.IGNORE_CASE)
    private val frontWord = Regex("""\b(front|selfie|samne)\b|फ्रंट|सेल्फी|सामने""", RegexOption.IGNORE_CASE)
    private val backWord = Regex("""\b(back|rear|peeche|piche)\b|बैक|पीछे|रियर""", RegexOption.IGNORE_CASE)

    private val whatsappWord = Regex("""\b(whatsapp|whats\s?app|wa)\b|व्हाट्सएप|व्हाट्सऐप|वॉट्सऐप""", RegexOption.IGNORE_CASE)
    private val sendWord = Regex("""\b(send|bhejo|bhej|message|msg|text)\b|भेज|मैसेज|संदेश""", RegexOption.IGNORE_CASE)

    private val torchWord = Regex("""\b(torch|flashlight|flash\s*light)\b|टॉर्च|फ्लैशलाइट""", RegexOption.IGNORE_CASE)
    private val turnOnWord = Regex("""\b(on|enable|start|chalu|jalao|kholo)\b|ऑन|चालू|जलाओ|खोलो""", RegexOption.IGNORE_CASE)
    private val turnOffWord = Regex("""\b(off|disable|stop|band|bujhao)\b|ऑफ|ऑफ़|बंद|बुझाओ""", RegexOption.IGNORE_CASE)

    private val volumeWord = Regex("""\b(volume|sound|awaz|awaaz)\b|वॉल्यूम|आवाज़|आवाज""", RegexOption.IGNORE_CASE)
    private val upWord = Regex("""\b(up|increase|badhao|raise|higher|max|full|zyada)\b|बढ़ाओ|ज़्यादा|ज्यादा|फुल""", RegexOption.IGNORE_CASE)
    private val downWord = Regex("""\b(down|decrease|kam|lower|reduce|quiet)\b|कम|नीचे""", RegexOption.IGNORE_CASE)
    private val muteWord = Regex("""\b(mute|silent|chup)\b|म्यूट|साइलेंट""", RegexOption.IGNORE_CASE)

    private val wifiWord = Regex("""\b(wi-?fi|wifi)\b|वाईफाई|वाई-फाई""", RegexOption.IGNORE_CASE)
    private val btWord = Regex("""\b(bluetooth)\b|ब्लूटूथ""", RegexOption.IGNORE_CASE)
    private val setupVideoWord = Regex("""\b(setup\s*video|tutorial\s*video|how\s*to\s*setup)\b|सेटअप\s*वीडियो""", RegexOption.IGNORE_CASE)

    fun tryExecuteFast(context: Context, rawGoal: String): String? {
        val goal = rawGoal.trim()
        if (goal.isEmpty()) return null

        // 1. Setup Video shortcut
        if (setupVideoWord.containsMatchIn(goal)) {
            startActivitySafe(context, Intent(context, SetupVideoActivity::class.java))
            val msg = context.getString(R.string.setup_video_opening)
            PipVoiceOutput.speak(context, msg)
            return msg
        }

        // 2. Front / Back Camera Selfie or Photo Click
        if (cameraWord.containsMatchIn(goal) && (clickWord.containsMatchIn(goal) || frontWord.containsMatchIn(goal))) {
            val useFront = when {
                backWord.containsMatchIn(goal) && !frontWord.containsMatchIn(goal) -> false
                else -> true
            }
            val intent = Intent(context, SelfieCaptureActivity::class.java)
                .putExtra(SelfieCaptureActivity.EXTRA_LENS_FRONT, useFront)
                .putExtra(SelfieCaptureActivity.EXTRA_AUTO_CAPTURE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivitySafe(context, intent)
            val msg = context.getString(
                if (useFront) R.string.fast_selfie_opening else R.string.fast_back_photo_opening
            )
            PipVoiceOutput.speak(context, msg)
            return msg
        }

        // 3. Direct WhatsApp Message
        if (whatsappWord.containsMatchIn(goal) && sendWord.containsMatchIn(goal)) {
            val parsed = parseWhatsAppMessage(goal)
            if (openWhatsApp(context, parsed.phone, parsed.message)) {
                val msg = if (parsed.message.isNotBlank()) {
                    context.getString(R.string.fast_whatsapp_ready, parsed.message.take(40))
                } else {
                    context.getString(R.string.fast_whatsapp_opened)
                }
                PipVoiceOutput.speak(context, msg)
                return msg
            }
            val err = context.getString(R.string.fast_whatsapp_missing)
            PipVoiceOutput.speak(context, err)
            return err
        }

        // 4. Flashlight / Torch (instant hardware API)
        if (torchWord.containsMatchIn(goal) && (turnOnWord.containsMatchIn(goal) || turnOffWord.containsMatchIn(goal))) {
            val on = turnOnWord.containsMatchIn(goal) && !turnOffWord.containsMatchIn(goal)
            if (setTorch(context, on)) {
                val msg = context.getString(if (on) R.string.fast_torch_on else R.string.fast_torch_off)
                PipVoiceOutput.speak(context, msg)
                return msg
            }
        }

        // 5. Volume Up / Down / Mute (instant AudioManager)
        if (volumeWord.containsMatchIn(goal) || muteWord.containsMatchIn(goal)) {
            val audio = context.getSystemService(AudioManager::class.java)
            if (audio != null) {
                when {
                    muteWord.containsMatchIn(goal) -> {
                        runCatching { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI) }
                        val msg = context.getString(R.string.fast_volume_muted)
                        PipVoiceOutput.speak(context, msg)
                        return msg
                    }
                    upWord.containsMatchIn(goal) -> {
                        runCatching { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI) }
                        val msg = context.getString(R.string.fast_volume_up)
                        PipVoiceOutput.speak(context, msg)
                        return msg
                    }
                    downWord.containsMatchIn(goal) -> {
                        runCatching { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI) }
                        val msg = context.getString(R.string.fast_volume_down)
                        PipVoiceOutput.speak(context, msg)
                        return msg
                    }
                }
            }
        }

        // 6. Wi-Fi & Bluetooth (Root instant toggle OR Non-Root Settings Panel)
        if (wifiWord.containsMatchIn(goal) && (turnOnWord.containsMatchIn(goal) || turnOffWord.containsMatchIn(goal))) {
            val on = turnOnWord.containsMatchIn(goal) && !turnOffWord.containsMatchIn(goal)
            if (RootBridge.setWifi(context, on)) {
                val msg = context.getString(if (on) R.string.fast_wifi_on else R.string.fast_wifi_off)
                PipVoiceOutput.speak(context, msg)
                return msg
            }
            val panelAction = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                Settings.Panel.ACTION_INTERNET_CONNECTIVITY
            } else {
                Settings.ACTION_WIFI_SETTINGS
            }
            val panel = Intent(panelAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivitySafe(context, panel)
            val msg = context.getString(R.string.fast_wifi_panel)
            PipVoiceOutput.speak(context, msg)
            return msg
        }

        if (btWord.containsMatchIn(goal) && (turnOnWord.containsMatchIn(goal) || turnOffWord.containsMatchIn(goal))) {
            val on = turnOnWord.containsMatchIn(goal) && !turnOffWord.containsMatchIn(goal)
            if (RootBridge.setBluetooth(context, on)) {
                val msg = context.getString(if (on) R.string.fast_bt_on else R.string.fast_bt_off)
                PipVoiceOutput.speak(context, msg)
                return msg
            }
            startActivitySafe(context, Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val msg = context.getString(R.string.fast_bt_panel)
            PipVoiceOutput.speak(context, msg)
            return msg
        }

        return null
    }

    private data class WhatsAppRequest(val phone: String?, val message: String)

    private fun parseWhatsAppMessage(goal: String): WhatsAppRequest {
        val phoneMatch = Regex("""\+?\d[\d\s\-]{8,14}\d""").find(goal)
        val phone = phoneMatch?.value?.replace(Regex("""[^\d]"""), "")
        val quoted = Regex("""["“”']([^"“”']+)["“”']""").find(goal)?.groupValues?.getOrNull(1)
        val msg = quoted ?: goal
            .replace(Regex("""\+?\d[\d\s\-]{8,14}\d"""), " ")
            .replace(Regex("""\b(open|on|whatsapp|whats\s?app|wa|send|message|msg|text|bhejo|bhej\s*do|ko|par|pe|per|this|yah|yeh|ek|a|to|likho|karo|please)\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""(व्हाट्सएप|व्हाट्सऐप|वॉट्सऐप|पर|को|यह|मैसेज|संदेश|भेज\s*दो|भेजो|लिखो)"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return WhatsAppRequest(phone, msg)
    }

    private fun openWhatsApp(context: Context, phone: String?, message: String): Boolean {
        val pm = context.packageManager
        val waPkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { pkg ->
            try {
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkg, 0)
                }
                true
            } catch (_: Exception) {
                false
            }
        }
        return try {
            if (!phone.isNullOrBlank()) {
                val encoded = URLEncoder.encode(message, "UTF-8")
                val uri = Uri.parse("https://api.whatsapp.com/send?phone=$phone&text=$encoded")
                val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                    if (waPkg != null) setPackage(waPkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            } else if (message.isNotBlank()) {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, message)
                    if (waPkg != null) setPackage(waPkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(send)
                true
            } else if (waPkg != null) {
                val launch = pm.getLaunchIntentForPackage(waPkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return false
                context.startActivity(launch)
                true
            } else false
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun setTorch(context: Context, on: Boolean): Boolean {
        return try {
            val manager = context.getSystemService(CameraManager::class.java) ?: return false
            val id = manager.cameraIdList.firstOrNull {
                val chars = manager.getCameraCharacteristics(it)
                chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: return false
            manager.setTorchMode(id, on)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun startActivitySafe(context: Context, intent: Intent) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }
}
