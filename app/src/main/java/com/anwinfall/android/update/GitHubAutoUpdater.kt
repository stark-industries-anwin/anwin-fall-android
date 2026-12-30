package com.anwinfall.android.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.anwinfall.android.BuildConfig
import com.anwinfall.android.data.StagedUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Automatic GitHub updater for Anwin Fall Android.
 *
 * Checks the rolling `android-latest` prerelease over HTTPS, verifies the
 * downloaded APK against its SHA-256 checksum, and opens Android's package
 * installer only after the user taps Install.
 */
object GitHubAutoUpdater {
    private const val RELEASE_TAG = "android-latest"
    const val APK_ASSET_NAME = "AnwinFall-Android.apk"
    const val SHA_ASSET_NAME = "AnwinFall-Android.apk.sha256"
    private const val MAX_APK_BYTES = 120L * 1024L * 1024L

    val ALLOWED_HOSTS = setOf(
        "api.github.com",
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
    )

    private val SHA256_RE = Regex("([0-9a-fA-F]{64})")

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .addNetworkInterceptor { chain ->
            val req = chain.request()
            if (!isAllowedHttpsUrl(req.url.toString())) {
                throw SecurityException("Blocked non-GitHub or non-HTTPS update URL: ${req.url.host}")
            }
            chain.proceed(req)
        }
        .build()

    fun isAllowedHttpsUrl(url: String): Boolean {
        return try {
            val uri = URI(url)
            uri.scheme.equals("https", ignoreCase = true) &&
                uri.host?.lowercase() in ALLOWED_HOSTS
        } catch (_: Exception) {
            false
        }
    }

    fun parseSha256(text: String): String? =
        SHA256_RE.find(text)?.groupValues?.getOrNull(1)?.lowercase()

    fun sha256File(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(65536)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun extractCommitShaFromNotes(notes: String): String? {
        val m = Regex("commit\\s+([0-9a-fA-F]{7,40})").find(notes)
        return m?.groupValues?.getOrNull(1)?.lowercase()
    }

    suspend fun checkAndDownload(context: Context): StagedUpdate? = withContext(Dispatchers.IO) {
        val apiUrl = "https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases/tags/$RELEASE_TAG"
        val req = Request.Builder()
            .url(apiUrl)
            .addHeader("Accept", "application/vnd.github+json")
            .addHeader("User-Agent", "Anwin-Fall-Android-Updater")
            .build()

        val releaseJson = client.newCall(req).execute().use { resp ->
            if (resp.code == 404) return@withContext null
            if (!resp.isSuccessful) error("GitHub HTTP ${resp.code}")
            resp.body?.string().orEmpty()
        }

        val root = JSONObject(releaseJson)
        val notes = root.optString("body", "")
        val remoteSha = extractCommitShaFromNotes(notes).orEmpty()
        val localSha = BuildConfig.COMMIT_SHA.lowercase()
        if (remoteSha.isNotEmpty() && localSha != "dev" && remoteSha.startsWith(localSha.take(7))) {
            return@withContext null
        }

        val assets = root.optJSONArray("assets") ?: return@withContext null
        var apkUrl: String? = null
        var shaUrl: String? = null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            when (a.optString("name")) {
                APK_ASSET_NAME -> apkUrl = a.optString("browser_download_url")
                SHA_ASSET_NAME -> shaUrl = a.optString("browser_download_url")
            }
        }
        if (apkUrl.isNullOrBlank() || shaUrl.isNullOrBlank()) return@withContext null
        if (!isAllowedHttpsUrl(apkUrl) || !isAllowedHttpsUrl(shaUrl)) {
            throw SecurityException("Refused untrusted release asset URL.")
        }

        val expectedSha = client.newCall(
            Request.Builder().url(shaUrl).addHeader("User-Agent", "Anwin-Fall-Android-Updater").build()
        ).execute().use { resp ->
            if (!resp.isSuccessful) error("Checksum HTTP ${resp.code}")
            parseSha256(resp.body?.string().orEmpty()) ?: error("Invalid APK checksum file.")
        }

        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val apkFile = File(updatesDir, APK_ASSET_NAME)
        val partFile = File(updatesDir, "$APK_ASSET_NAME.part")

        if (!apkFile.isFile || sha256File(apkFile) != expectedSha) {
            client.newCall(
                Request.Builder().url(apkUrl).addHeader("User-Agent", "Anwin-Fall-Android-Updater").build()
            ).execute().use { resp ->
                if (!resp.isSuccessful) error("Download HTTP ${resp.code}")
                val body = resp.body ?: error("Empty APK download.")
                var total = 0L
                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { out ->
                        val buf = ByteArray(65536)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > MAX_APK_BYTES) {
                                partFile.delete()
                                error("APK exceeded maximum allowed size.")
                            }
                            out.write(buf, 0, n)
                        }
                    }
                }
            }
            val actual = sha256File(partFile)
            if (actual != expectedSha) {
                partFile.delete()
                throw SecurityException("APK failed SHA-256 verification and was deleted.")
            }
            if (apkFile.exists()) apkFile.delete()
            if (!partFile.renameTo(apkFile)) {
                partFile.copyTo(apkFile, overwrite = true)
                partFile.delete()
            }
        }

        val versionLabel = if (remoteSha.isNotEmpty()) remoteSha.take(7) else root.optString("name", "latest")
        StagedUpdate(
            version = versionLabel,
            sha256 = expectedSha,
            notes = notes.lineSequence().firstOrNull().orEmpty().take(120),
            apkPath = apkFile.absolutePath,
        )
    }

    fun launchInstaller(context: Context, update: StagedUpdate) {
        val file = File(update.apkPath)
        if (!file.isFile || sha256File(file) != update.sha256) {
            throw SecurityException("Staged APK is missing or failed integrity check.")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val settingsIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(settingsIntent)
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
    }
}
