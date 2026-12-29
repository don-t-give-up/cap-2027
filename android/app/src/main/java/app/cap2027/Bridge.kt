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
    }

    @JavascriptInterface fun notifStatus(): Boolean = a.notifAllowed()
    @JavascriptInterface fun askNotif() { a.runOnUiThread { a.askNotif() } }

    @JavascriptInterface fun saveFile(name: String, text: String) { a.runOnUiThread { a.saveFile(name, text) } }

    @JavascriptInterface fun share(text: String) {
        a.runOnUiThread {
            runCatching {
                a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Inviter"))
            }
        }
    }
}
