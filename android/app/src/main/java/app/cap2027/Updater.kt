package app.cap2027

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Mise à jour en un toucher : on télécharge la nouvelle version dans l'appli (avec la progression envoyée à la page),
 * on vérifie que c'est bien Cap 2027 et une version plus récente, puis on ouvre directement l'écran « Installer » d'Android.
 * La première fois, Android demande d'autoriser Cap 2027 à installer des applis : on ouvre ce réglage, puis on reprend tout seul.
 */
object Updater {
    private const val MIME = "application/vnd.android.package-archive"
    private val HOSTS = setOf("raw.githubusercontent.com", "don-t-give-up.github.io", "cap2027.cap2027-resolution.workers.dev")
    @Volatile private var running = false

    fun allowed(u: String): Boolean = runCatching { val x = java.net.URI(u); x.scheme == "https" && x.host in HOSTS }.getOrDefault(false)

    private fun say(a: MainActivity, st: String, p: Int? = null) = a.js("upd", JSONObject().put("st", st).apply { if (p != null) put("p", p) })

    fun start(a: MainActivity, url: String) {
        if (running) return
        if (!allowed(url)) { say(a, "err"); return }
        running = true
        say(a, "dl", 0)
        Thread {
            try {
                val f = download(a, url) { p -> say(a, "dl", p) }
                if (!isNewer(a, f)) { f.delete(); say(a, "same"); return@Thread }
                a.getSharedPreferences("cap", 0).edit().putBoolean("upd_ready", true).apply()
                a.runOnUiThread { install(a) }
            } catch (e: Exception) {
                say(a, "err")
            } finally { running = false }
        }.start()
    }

    internal fun file(c: Context) = File(File(c.cacheDir, "upd").apply { mkdirs() }, "cap2027.apk")

    /** Télécharge (en suivant les redirections https) dans le cache de l'appli. */
    internal fun download(c: Context, url: String, progress: (Int) -> Unit): File {
        val out = file(c); val part = File(out.parentFile, "cap2027.apk.part")
        var u = URL(url); var hops = 0
        var conn: HttpURLConnection
        while (true) {
            conn = (u.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false; connectTimeout = 15000; readTimeout = 30000
                setRequestProperty("User-Agent", "Cap2027App")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location") ?: throw IOException("redirect")
                conn.disconnect(); u = URL(u, loc)
                if (u.protocol != URL(url).protocol || ++hops > 5) throw IOException("redirect")
                continue
            }
            if (code != 200) throw IOException("http $code")
            break
        }
        val total = conn.contentLengthLong
        try {
            conn.inputStream.use { ins ->
                part.outputStream().use { os ->
                    val buf = ByteArray(32 * 1024); var done = 0L; var last = -10
                    while (true) {
                        val n = ins.read(buf); if (n < 0) break
                        os.write(buf, 0, n); done += n
                        if (done > 60_000_000) throw IOException("too big")
                        if (total > 0) { val p = (done * 100 / total).toInt(); if (p - last >= 3 || p == 100) { last = p; progress(p) } }
                    }
                }
            }
        } finally { conn.disconnect() }
        if (total > 0 && part.length() != total) throw IOException("incomplete")
        out.delete()
        if (!part.renameTo(out)) throw IOException("rename")
        return out
    }

    /** Bien Cap 2027, et plus récente que la version installée. */
    internal fun isNewer(c: Context, f: File): Boolean {
        val pm = c.packageManager
        val info = pm.getPackageArchiveInfo(f.path, 0) ?: throw IOException("not an apk")
        if (info.packageName != c.packageName) throw IOException("other app")
        val cur = pm.getPackageInfo(c.packageName, 0)
        return PackageInfoCompat.getLongVersionCode(info) > PackageInfoCompat.getLongVersionCode(cur)
    }

    /** Ouvre l'écran d'installation d'Android (ou, la première fois, le réglage qui l'autorise). */
    fun install(a: MainActivity) {
        val prefs = a.getSharedPreferences("cap", 0)
        val f = file(a)
        if (!prefs.getBoolean("upd_ready", false) || !f.exists()) { prefs.edit().remove("upd_ready").apply(); return }
        if (!a.packageManager.canRequestPackageInstalls()) {
            if (prefs.getBoolean("upd_asked", false)) { prefs.edit().remove("upd_asked").apply(); say(a, "perm_no"); return }
            prefs.edit().putBoolean("upd_asked", true).apply()
            say(a, "perm")
            runCatching { a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.packageName))) }
                .onFailure { prefs.edit().remove("upd_asked").apply(); say(a, "perm_no") }
            return
        }
        prefs.edit().remove("upd_asked").remove("upd_ready").apply()
        val uri = FileProvider.getUriForFile(a, "app.cap2027.files", f)
        say(a, "install")
        runCatching {
            a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { say(a, "err") }
    }

    /** Au retour dans l'appli (après le réglage « Autoriser ») : on reprend l'installation toute seule. */
    fun resume(a: MainActivity) {
        val prefs = a.getSharedPreferences("cap", 0)
        if (prefs.getBoolean("upd_ready", false) && prefs.getBoolean("upd_asked", false)) install(a)
    }

    /** Après la mise à jour : on fait le ménage. */
    fun cleanup(c: Context) {
        runCatching { File(c.cacheDir, "upd").deleteRecursively() }
        c.getSharedPreferences("cap", 0).edit().remove("upd_ready").remove("upd_asked").apply()
    }
}
