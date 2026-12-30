package dev.freedive

import android.content.Context
import androidx.core.content.edit
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal var Context.rootModeEnabled: Boolean
    get() = pipOptions.getBoolean("root_mode_enabled", false)
    set(value) = pipOptions.edit { putBoolean("root_mode_enabled", value) }

internal data class ShellResult(val ok: Boolean, val output: String = "")

// Real root + non-root hybrid bridge.
// Never fakes root: checks actual `su -c id` output for uid=0.
// When non-root or root mode is off, all features automatically use standard Android APIs & Accessibility.
internal object RootBridge {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var cachedRoot: Boolean? = null

    val isRootKnown: Boolean get() = cachedRoot == true

    fun hasSuBinary(): Boolean {
        val paths = arrayOf(
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/su/bin/su",
            "/data/adb/magisk/su",
            "/data/adb/ksu/su",
            "/data/adb/ap/su"
        )
        return paths.any { runCatching { File(it).exists() }.getOrDefault(false) }
    }

    fun checkRoot(onResult: (Boolean) -> Unit) {
        worker.execute {
            val result = execRaw("id", timeoutMs = 4500L)
            val granted = result.ok && result.output.contains("uid=0")
            cachedRoot = granted
            onResult(granted)
        }
    }

    fun canUseRoot(context: Context): Boolean = context.rootModeEnabled && cachedRoot == true

    fun exec(context: Context, command: String, timeoutMs: Long = 3500L): ShellResult {
        if (!canUseRoot(context)) return ShellResult(false)
        return execRaw(command, timeoutMs)
    }

    private fun execRaw(command: String, timeoutMs: Long): ShellResult {
        return try {
            val process = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                return ShellResult(false, "timeout")
            }
            val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
            ShellResult(process.exitValue() == 0, output)
        } catch (_: Exception) {
            ShellResult(false)
        }
    }

    fun tap(context: Context, x: Int, y: Int): Boolean =
        exec(context, "input tap $x $y").ok

    fun swipe(context: Context, x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int = 180): Boolean =
        exec(context, "input swipe $x1 $y1 $x2 $y2 $durationMs").ok

    fun keyEvent(context: Context, keyCode: Int): Boolean =
        exec(context, "input keyevent $keyCode").ok

    fun setWifi(context: Context, enable: Boolean): Boolean =
        exec(context, "svc wifi ${if (enable) "enable" else "disable"}").ok

    fun setBluetooth(context: Context, enable: Boolean): Boolean =
        exec(context, "cmd bluetooth_manager ${if (enable) "enable" else "disable"}").ok

    fun setMobileData(context: Context, enable: Boolean): Boolean =
        exec(context, "svc data ${if (enable) "enable" else "disable"}").ok

    fun setBrightness(context: Context, level0to255: Int): Boolean {
        val safe = level0to255.coerceIn(10, 255)
        return exec(context, "settings put system screen_brightness $safe").ok
    }

    fun modeLabel(context: Context): String = when {
        canUseRoot(context) -> context.getString(R.string.access_mode_root_active)
        cachedRoot == true -> context.getString(R.string.access_mode_root_available)
        else -> context.getString(R.string.access_mode_non_root)
    }
}
