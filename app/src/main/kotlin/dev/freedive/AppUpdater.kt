package dev.freedive

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.content.edit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal data class GitHubRelease(
    val tag: String,
    val name: String,
    val body: String,
    val htmlUrl: String,
    val apkName: String,
    val apkUrl: String,
    val apkSize: Long,
    val sha256Url: String?
)

internal object AppUpdater {
    private const val PREFS = "freedive.updater"
    private const val KEY_REPO = "github_repo"
    private const val KEY_AUTO = "auto_check"
    private const val KEY_LAST_CHECK = "last_check_ms"
    private const val KEY_SKIP_TAG = "skip_tag"
    private const val CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L

    private val repoRegex = Regex("""^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$""")
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    @Volatile
    var latestUpdate: GitHubRelease? = null
        private set

    private val listeners = mutableSetOf<() -> Unit>()
    private val checking = AtomicBoolean(false)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getRepo(context: Context): String = prefs(context).getString(KEY_REPO, "").orEmpty().trim()

    fun setRepo(context: Context, raw: String): String? {
        val cleaned = normalizeRepo(raw)
        if (cleaned == null && raw.isNotBlank()) return null
        prefs(context).edit {
            putString(KEY_REPO, cleaned.orEmpty())
            putLong(KEY_LAST_CHECK, 0L)
            remove(KEY_SKIP_TAG)
        }
        latestUpdate = null
        notifyListeners()
        return cleaned.orEmpty()
    }

    fun isAutoCheckEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO, true)

    fun setAutoCheckEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_AUTO, enabled) }
    }

    fun skipTag(context: Context, tag: String) {
        prefs(context).edit { putString(KEY_SKIP_TAG, tag) }
        if (latestUpdate?.tag == tag) {
            latestUpdate = null
            notifyListeners()
        }
    }

    fun observe(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeObserver(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        main.post { listeners.toList().forEach { it() } }
    }

    fun normalizeRepo(input: String): String? {
        var s = input.trim()
        if (s.isEmpty()) return null
        s = s.removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .removePrefix("github.com/")
            .trim('/')
            .removeSuffix(".git")
        val parts = s.split('/').filter { it.isNotBlank() }
        if (parts.size < 2) return null
        val candidate = "${parts[0]}/${parts[1]}"
        return candidate.takeIf { repoRegex.matches(it) }
    }

    fun isNewerVersion(remoteTag: String, currentVersion: String = BuildConfig.VERSION_NAME): Boolean {
        val remote = parseVersion(remoteTag)
        val local = parseVersion(currentVersion)
        if (remote.isEmpty() || local.isEmpty()) {
            return remoteTag.trim().removePrefix("v").removePrefix("V") !=
                currentVersion.trim().removePrefix("v").removePrefix("V") &&
                remoteTag.isNotBlank()
        }
        val max = maxOf(remote.size, local.size)
        for (i in 0 until max) {
            val r = remote.getOrElse(i) { 0 }
            val l = local.getOrElse(i) { 0 }
            if (r != l) return r > l
        }
        return false
    }

    private fun parseVersion(raw: String): List<Int> {
        val match = Regex("""\d+(?:\.\d+)*""").find(raw) ?: return emptyList()
        return match.value.split('.').mapNotNull { it.toIntOrNull() }
    }

    fun maybeAutoCheck(context: Context) {
        val repo = getRepo(context)
        if (repo.isEmpty() || !isAutoCheckEnabled(context)) return
        val last = prefs(context).getLong(KEY_LAST_CHECK, 0L)
        if (System.currentTimeMillis() - last < CHECK_INTERVAL_MS) return
        checkForUpdate(context, manual = false, onResult = null)
    }

    fun checkForUpdate(
        context: Context,
        manual: Boolean,
        onResult: ((GitHubRelease?, String?) -> Unit)? = null
    ) {
        val repo = getRepo(context)
        if (repo.isEmpty()) {
            if (manual) {
                main.post { onResult?.invoke(null, context.getString(R.string.update_repo_unset)) }
            }
            return
        }
        if (!checking.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        executor.execute {
            try {
                val request = Request.Builder()
                    .url("https://api.github.com/repos/$repo/releases/latest")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "FluffyPilot/${BuildConfig.VERSION_NAME}")
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        val err = "HTTP ${response.code}"
                        main.post { onResult?.invoke(null, err) }
                        return@execute
                    }
                    val body = response.body.string()
                    val json = JSONObject(body)
                    val tag = json.optString("tag_name").trim()
                    val name = json.optString("name", tag).ifBlank { tag }
                    val notes = json.optString("body").trim()
                    val htmlUrl = json.optString("html_url").trim()
                    val assets = json.optJSONArray("assets")

                    var apkName = ""
                    var apkUrl = ""
                    var apkSize = 0L
                    var shaUrl: String? = null
                    if (assets != null) {
                        for (i in 0 until assets.length()) {
                            val asset = assets.optJSONObject(i) ?: continue
                            val aName = asset.optString("name")
                            val aUrl = asset.optString("browser_download_url")
                            if (aName.endsWith(".apk", ignoreCase = true) && apkUrl.isEmpty()) {
                                apkName = aName
                                apkUrl = aUrl
                                apkSize = asset.optLong("size", 0L)
                            } else if (aName.equals("SHA256SUMS.txt", ignoreCase = true)) {
                                shaUrl = aUrl
                            }
                        }
                    }

                    prefs(appContext).edit { putLong(KEY_LAST_CHECK, System.currentTimeMillis()) }

                    if (tag.isNotEmpty() && isNewerVersion(tag)) {
                        val skipped = prefs(appContext).getString(KEY_SKIP_TAG, "").orEmpty()
                        val release = GitHubRelease(tag, name, notes, htmlUrl, apkName, apkUrl, apkSize, shaUrl)
                        if (manual || skipped != tag) {
                            latestUpdate = release
                            notifyListeners()
                        }
                        main.post { onResult?.invoke(release, null) }
                    } else {
                        latestUpdate = null
                        notifyListeners()
                        main.post { onResult?.invoke(null, null) }
                    }
                }
            } catch (e: Exception) {
                main.post { onResult?.invoke(null, e.message ?: "Network error") }
            } finally {
                checking.set(false)
            }
        }
    }

    fun showRepoDialog(activity: Activity, onSaved: (() -> Unit)? = null) = with(ControlViews(activity)) {
        val input = field(R.string.update_repo_placeholder, View.generateViewId()).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(getRepo(activity))
        }
        val body = column().apply {
            setPadding(dp(20), dp(18), dp(20), dp(6))
            line(title(R.string.update_repo_dialog_title, 20), 0)
            line(label(R.string.update_repo_dialog_hint, 13), 8)
            line(input, 12)
        }
        val dialog = AlertDialog.Builder(activity)
            .setView(body)
            .setPositiveButton(R.string.update_save) { _, _ ->
                val raw = input.text.toString()
                if (raw.isBlank()) {
                    setRepo(activity, "")
                    Toast.makeText(activity, R.string.update_repo_cleared, Toast.LENGTH_SHORT).show()
                    onSaved?.invoke()
                } else {
                    val saved = setRepo(activity, raw)
                    if (saved == null) {
                        Toast.makeText(activity, R.string.update_repo_invalid, Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(
                            activity,
                            activity.getString(R.string.update_repo_saved, saved),
                            Toast.LENGTH_SHORT
                        ).show()
                        onSaved?.invoke()
                        checkForUpdate(activity, manual = true)
                    }
                }
            }
            .setNeutralButton(R.string.update_clear) { _, _ ->
                setRepo(activity, "")
                Toast.makeText(activity, R.string.update_repo_cleared, Toast.LENGTH_SHORT).show()
                onSaved?.invoke()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.window?.setBackgroundDrawable(shape(ink, 24))
        dialog.show()
    }

    fun showUpdateDialog(activity: Activity, release: GitHubRelease) = with(ControlViews(activity)) {
        val sizeText = if (release.apkSize > 0) Formatter.formatFileSize(activity, release.apkSize) else "APK"
        val statusText = label(size = 13, color = mint).apply {
            text = activity.getString(R.string.update_available_detail, BuildConfig.VERSION_NAME, release.tag, sizeText)
        }
        val notesText = label(size = 13, color = muted).apply {
            maxLines = 8
            text = release.body.ifBlank { release.name }.take(420)
        }
        val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }
        val downloadBtn = button(R.string.update_download_install, color = mint).apply {
            setTextColor(if (dark) ink else android.graphics.Color.WHITE)
            background = glassPill(activity, mint, dark, 24)
            attachGlassPress()
        }
        val openBtn = button(R.string.update_open_release, color = card).apply {
            setTextColor(primaryText)
            background = glassCard(activity, dark, 20)
            attachGlassPress()
        }
        val body = column().apply {
            setPadding(dp(20), dp(18), dp(20), dp(14))
            line(title(R.string.update_available_title, 20).apply {
                text = activity.getString(R.string.update_available_title, release.tag)
            }, 0)
            line(statusText, 6)
            line(notesText, 10)
            line(progress, 12)
            line(downloadBtn, 14)
            line(openBtn, 8)
        }
        val dialog = AlertDialog.Builder(activity)
            .setView(body)
            .setNegativeButton(R.string.update_later, null)
            .setNeutralButton(R.string.update_skip) { _, _ -> skipTag(activity, release.tag) }
            .create()
        dialog.window?.setBackgroundDrawable(shape(ink, 26))

        openBtn.setOnClickListener {
            if (release.htmlUrl.isNotBlank()) {
                runCatching {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.htmlUrl)))
                }
            }
        }
        downloadBtn.setOnClickListener {
            if (release.apkUrl.isEmpty()) {
                Toast.makeText(
                    activity,
                    activity.getString(R.string.update_no_apk_asset, release.tag),
                    Toast.LENGTH_LONG
                ).show()
                return@setOnClickListener
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
                Toast.makeText(activity, R.string.update_install_permission, Toast.LENGTH_LONG).show()
                runCatching {
                    activity.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${activity.packageName}")
                        )
                    )
                }
                return@setOnClickListener
            }
            downloadBtn.isEnabled = false
            progress.visibility = View.VISIBLE
            downloadAndInstall(
                activity,
                release,
                onProgress = { pct, doneBytes, totalBytes ->
                    progress.isIndeterminate = totalBytes <= 0
                    progress.progress = pct
                    val labelSize = if (totalBytes > 0) {
                        "${Formatter.formatFileSize(activity, doneBytes)} / ${Formatter.formatFileSize(activity, totalBytes)}"
                    } else Formatter.formatFileSize(activity, doneBytes)
                    statusText.text = activity.getString(R.string.update_downloading, release.tag, pct, labelSize)
                },
                onVerifying = {
                    progress.isIndeterminate = true
                    statusText.setText(R.string.update_verifying)
                },
                onError = { err ->
                    progress.visibility = View.GONE
                    downloadBtn.isEnabled = true
                    statusText.text = err
                    Toast.makeText(activity, err, Toast.LENGTH_LONG).show()
                },
                onReady = {
                    statusText.setText(R.string.update_installing)
                    dialog.dismiss()
                }
            )
        }
        dialog.show()
    }

    private fun downloadAndInstall(
        activity: Activity,
        release: GitHubRelease,
        onProgress: (Int, Long, Long) -> Unit,
        onVerifying: () -> Unit,
        onError: (String) -> Unit,
        onReady: () -> Unit
    ) {
        val appContext = activity.applicationContext
        executor.execute {
            val dir = File(appContext.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { old -> old.delete() }
            val safeName = release.apkName.replace(Regex("""[^A-Za-z0-9._-]"""), "_")
                .ifBlank { "FluffyPilot-${release.tag}.apk" }
            val target = File(dir, safeName)
            try {
                val expectedSha = release.sha256Url?.let { fetchExpectedSha(it, release.apkName) }
                val req = Request.Builder()
                    .url(release.apkUrl)
                    .header("User-Agent", "FluffyPilot/${BuildConfig.VERSION_NAME}")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        main.post { onError("Download failed: HTTP ${resp.code}") }
                        return@execute
                    }
                    val total = resp.body.contentLength()
                    var downloaded = 0L
                    var lastReport = 0L
                    resp.body.byteStream().use { input ->
                        FileOutputStream(target).use { out ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                out.write(buf, 0, read)
                                downloaded += read
                                val now = System.currentTimeMillis()
                                if (now - lastReport > 120L || (total > 0 && downloaded == total)) {
                                    lastReport = now
                                    val pct = if (total > 0) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
                                    main.post { onProgress(pct, downloaded, total) }
                                }
                            }
                            out.fd.sync()
                        }
                    }
                }
                main.post { onVerifying() }

                // Verify APK is a real ZIP archive (magic bytes PK\x03\x04) and not an HTML error page or truncated file.
                if (!isValidApkFile(target, release.apkSize)) {
                    target.delete()
                    main.post { onError(appContext.getString(R.string.update_bad_apk)) }
                    return@execute
                }
                if (expectedSha != null) {
                    val actual = sha256(target)
                    if (!actual.equals(expectedSha, ignoreCase = true)) {
                        target.delete()
                        main.post { onError(appContext.getString(R.string.update_sha_mismatch)) }
                        return@execute
                    }
                }

                val uri = FileProvider.getUriForFile(
                    appContext,
                    "${appContext.packageName}.fileprovider",
                    target
                )
                val install = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                main.post {
                    onReady()
                    runCatching { activity.startActivity(install) }.onFailure { err ->
                        Toast.makeText(activity, err.message ?: "Installer unavailable", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                target.delete()
                main.post { onError(e.message ?: "Update download failed") }
            }
        }
    }

    private fun fetchExpectedSha(url: String, apkName: String): String? = runCatching {
        val req = Request.Builder().url(url).header("User-Agent", "FluffyPilot/${BuildConfig.VERSION_NAME}").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            resp.body.string().lineSequence()
                .map { it.trim() }
                .firstOrNull { line -> line.contains(apkName, ignoreCase = true) }
                ?.split(Regex("""\s+"""))
                ?.firstOrNull()
                ?.takeIf { it.length == 64 }
        }
    }.getOrNull()

    private fun isValidApkFile(file: File, expectedSize: Long): Boolean {
        if (!file.exists() || file.length() < 512 * 1024L) return false
        if (expectedSize > 0 && file.length() != expectedSize) return false
        return try {
            FileInputStream(file).use { fis ->
                val magic = ByteArray(4)
                fis.read(magic) == 4 &&
                    magic[0] == 0x50.toByte() &&
                    magic[1] == 0x4B.toByte() &&
                    magic[2] == 0x03.toByte() &&
                    magic[3] == 0x04.toByte()
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = fis.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
