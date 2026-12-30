package app.cap2027

import android.content.Intent
import android.net.Uri
import android.webkit.JavascriptInterface
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Ce que la page Cap 2027 peut demander au téléphone (window.CapApp). */
class Bridge(private val a: MainActivity) {
    @JavascriptInterface fun version(): String = BuildConfigLite.version(a)

    /** "ok", "denied", "install" (Health Connect absent) ou "update". */
    @JavascriptInterface fun hcStatus() {
        a.lifecycleScope.launch(Dispatchers.IO) { a.js("status", JSONObject().put("value", Health.status(a))) }
    }

    @JavascriptInterface fun hcConnect() {
        a.lifecycleScope.launch(Dispatchers.Main) {
            when (Health.sdk(a)) {
                HealthConnectClient.SDK_AVAILABLE -> runCatching { a.healthPermissions.launch(Health.PERMISSIONS) }
                    .onFailure { a.js("perm", JSONObject().put("ok", false).put("error", it.message ?: "")) }
                else -> a.openExternal(Uri.parse("market://details?id=com.google.android.apps.healthdata&url=healthconnect%3A%2F%2Fonboarding"))
            }
        }
    }

    @JavascriptInterface fun hcSettings() {
        runCatching { a.startActivity(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)) }
    }

    @JavascriptInterface fun hcSync(id: String) {
        if (!Regex("^[a-z0-9]{16,40}$").matches(id)) return
        a.lifecycleScope.launch(Dispatchers.IO) {
            val r = runCatching { Health.sync(a, id) }
            a.js("sync", r.fold({ JSONObject(it) }, { JSONObject().put("ok", false).put("error", it.javaClass.simpleName) }))
        }
    }

    /** La page envoie ses réglages de rappels et ce qui reste à faire, jour par jour. */
    @JavascriptInterface fun state(json: String) {
        runCatching { JSONObject(json) }.getOrNull() ?: return
        a.getSharedPreferences("cap", 0).edit().putString("state", json).apply()
        Reminders.schedule(a)
        CapWidget.refresh(a)
    }

    /** Mise à jour en un toucher : téléchargement dans l'appli, puis écran « Installer » d'Android. */
    @JavascriptInterface fun update(url: String) { Updater.start(a, url) }

    @JavascriptInterface fun notifStatus(): Boolean = a.notifAllowed()
    @JavascriptInterface fun askNotif() { a.runOnUiThread { a.askNotif() } }

    @JavascriptInterface fun saveFile(name: String, text: String) { a.runOnUiThread { a.saveFile(name, text) } }

    /** Partage une image (bilan du mois) : data:image/png;base64,... */
    @JavascriptInterface fun shareImage(dataUrl: String, text: String) {
        val b64 = dataUrl.substringAfter("base64,", "")
        if (b64.isEmpty() || b64.length > 12_000_000) return
        val f = java.io.File(a.cacheDir, "share").apply { mkdirs() }.let { java.io.File(it, "bilan-cap2027.png") }
        runCatching { f.writeBytes(android.util.Base64.decode(b64, android.util.Base64.DEFAULT)) }.onFailure { return }
        val uri = androidx.core.content.FileProvider.getUriForFile(a, "app.cap2027.files", f)
        a.runOnUiThread {
            runCatching {
                a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
                    .putExtra(Intent.EXTRA_TEXT, text).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Partager mon bilan"))
            }
        }
    }

    @JavascriptInterface fun share(text: String) {
        a.runOnUiThread {
            runCatching {
                a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Inviter"))
            }
        }
    }
}
