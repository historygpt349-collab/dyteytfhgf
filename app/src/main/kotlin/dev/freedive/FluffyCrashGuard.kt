package dev.freedive

import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.core.content.edit
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class FluffyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        FluffyCrashGuard.install(this)
    }
}

// Records the last unexpected uncaught crash locally (no network, no telemetry)
// so any device-specific crash can be inspected and copied right inside Settings.
internal object FluffyCrashGuard {
    private const val PREFS = "freedive.crash"
    private const val KEY_REPORT = "last_report"
    private const val KEY_SUMMARY = "last_summary"
    private const val KEY_TIME = "last_time"
    private val installed = AtomicBoolean(false)

    fun install(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                saveReport(app, thread.name, throwable)
            } catch (_: Throwable) {
            } finally {
                previous?.uncaughtException(thread, throwable)
            }
        }
    }

    private fun saveReport(context: Context, threadName: String, error: Throwable) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val sw = StringWriter()
        error.printStackTrace(PrintWriter(sw))
        val stack = sw.toString().take(3000)
        val summary = "${error.javaClass.simpleName}: ${error.message.orEmpty().take(120)}"
        val report = buildString {
            appendLine("Fluffy Pilot v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Time: $stamp")
            appendLine("Thread: $threadName")
            appendLine("Android API: ${android.os.Build.VERSION.SDK_INT} (${android.os.Build.MODEL})")
            appendLine()
            append(stack)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit(commit = true) {
            putString(KEY_TIME, stamp)
            putString(KEY_SUMMARY, summary)
            putString(KEY_REPORT, report)
        }
    }

    fun hasReport(context: Context): Boolean =
        !context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_REPORT, null).isNullOrBlank()

    fun summary(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val time = prefs.getString(KEY_TIME, "").orEmpty()
        val msg = prefs.getString(KEY_SUMMARY, "").orEmpty()
        return if (msg.isBlank()) context.getString(R.string.crash_none)
        else "$time · $msg"
    }

    fun showDialog(activity: Activity, onCleared: (() -> Unit)? = null) {
        if (activity.isFinishing || activity.isDestroyed) return
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val report = prefs.getString(KEY_REPORT, null)
        if (report.isNullOrBlank()) {
            Toast.makeText(activity, R.string.crash_none, Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.crash_report_title)
            .setMessage(report)
            .setPositiveButton(R.string.crash_copy) { _, _ ->
                runCatching {
                    val clip = activity.getSystemService(ClipboardManager::class.java)
                    clip?.setPrimaryClip(ClipData.newPlainText("Fluffy Pilot Crash", report))
                    Toast.makeText(activity, R.string.crash_copied, Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton(R.string.crash_clear) { _, _ ->
                prefs.edit { clear() }
                onCleared?.invoke()
                Toast.makeText(activity, R.string.crash_cleared, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }
}
