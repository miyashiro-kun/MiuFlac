package com.ian.miuflac

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class Release(val code: Int, val name: String, val url: String, val size: Long)

/** Checks GitHub Releases and installs a newer APK. */
object Updater {
    private val scope = MainScope()
    var status by mutableStateOf("")
    var found by mutableStateOf<Release?>(null); private set
    var progress by mutableStateOf<Float?>(null); private set // null = not downloading
    var checking by mutableStateOf(false); private set
    /** System dialog that still has to be shown to the user. */
    var confirm by mutableStateOf<Intent?>(null)

    private fun connect(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 20_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "MiuFlac")
    }

    fun check() {
        if (checking || progress != null) return
        checking = true; status = "Memeriksa…"; found = null; confirm = null
        scope.launch {
            try {
                val release = withContext(Dispatchers.IO) { latest() }
                if (release.code > BuildConfig.VERSION_CODE) { found = release; status = "" }
                else status = "Aplikasi sudah versi terbaru"
            } catch (e: Exception) {
                status = "Gagal memeriksa: ${e.message}"
            } finally { checking = false }
        }
    }

    private fun latest(): Release {
        require(BuildConfig.REPO.isNotEmpty()) { "Update hanya ada di APK hasil GitHub Actions" }
        val c = connect("https://api.github.com/repos/${BuildConfig.REPO}/releases/latest")
        try {
            val code = c.responseCode
            require(code != 404) { "Belum ada release" }
            require(code == 200) { "Server menjawab HTTP $code" }
            val json = JSONObject(c.inputStream.bufferedReader().readText())
            val assets = json.getJSONArray("assets")
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.getString("name").endsWith(".apk") } ?: error("Release tanpa APK")
            return Release(json.getString("tag_name").removePrefix("build-").toInt(),
                json.getString("name"), apk.getString("browser_download_url"), apk.getLong("size"))
        } finally { c.disconnect() }
    }

    fun ignore() { found = null; confirm = null; status = "Update diabaikan" }

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val release = found ?: return
        if (progress != null) return
        if (!app.packageManager.canRequestPackageInstalls()) {
            status = "Izinkan pemasangan dari MiuFlac, lalu tekan Update lagi"
            ctx.startActivity(Intent(ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")))
            return
        }
        progress = 0f; status = "Mengunduh…"; confirm = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { download(app, release) }
                status = "Unduhan selesai, menunggu pemasangan"
            } catch (e: Exception) {
                status = "Gagal mengunduh: ${e.message}"
            } finally { progress = null }
        }
    }

    /** Writes straight into the installer's session, so no APK file is left behind. */
    private fun download(app: Context, release: Release) {
        val installer = app.packageManager.packageInstaller
        // drop what earlier, unfinished attempts left
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val id = installer.createSession(
            PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
        try {
            installer.openSession(id).use { session ->
                val c = connect(release.url)
                try {
                    require(c.responseCode == 200) { "Server menjawab HTTP ${c.responseCode}" }
                    session.openWrite("update.apk", 0, release.size).use { out ->
                        var done = 0L
                        c.inputStream.use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                done += n
                                progress = (done.toFloat() / release.size).coerceAtMost(1f)
                            }
                        }
                        require(done == release.size) { "Unduhan terputus" }
                        session.fsync(out)
                    }
                } finally { c.disconnect() }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(app, id,
                    Intent(app, InstallReceiver::class.java), flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }
}

/** Receives the installer's answer. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val ask = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                Updater.confirm = ask // kept for the "Pasang" button if it cannot open now
                runCatching { context.startActivity(ask) }
            }
            PackageInstaller.STATUS_SUCCESS -> { Updater.confirm = null; Updater.status = "Update terpasang" }
            else -> {
                Updater.confirm = null
                Updater.status = "Pemasangan gagal: " +
                    (intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "dibatalkan")
            }
        }
    }
}

@Composable
internal fun UpdateContent() {
    val ctx = LocalContext.current
    val progress = Updater.progress
    val release = Updater.found
    val confirm = Updater.confirm
    Text("Versi terpasang: ${BuildConfig.VERSION_NAME}")
    if (release != null) Text("Versi baru: ${release.name} (${"%.1f".format(release.size / 1048576.0)} MB)")
    if (progress != null) {
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        Text("Mengunduh ${(progress * 100).toInt()}%")
    } else if (Updater.status.isNotEmpty()) Text(Updater.status, style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            progress != null -> {}
            confirm != null -> Button({ ctx.startActivity(confirm) }) { Text("Pasang") }
            release != null -> {
                Button({ Updater.install(ctx) }) { Text("Update") }
                TextButton({ Updater.ignore() }) { Text("Abaikan") }
            }
            else -> Button({ Updater.check() }, enabled = !Updater.checking) { Text("Cek update") }
        }
    }
}
