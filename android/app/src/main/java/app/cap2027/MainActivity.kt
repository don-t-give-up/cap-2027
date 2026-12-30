package app.cap2027

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.health.connect.client.PermissionController
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    companion object {
        const val APP_URL = "https://don-t-give-up.github.io/cap-2027/"
        private val INSIDE = listOf("don-t-give-up.github.io", "cap2027.cap2027-resolution.workers.dev", "www.strava.com", "strava.com")
    }

    lateinit var web: WebView
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingSave: String? = null

    val healthPermissions = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
        js("perm", JSONObject().put("ok", granted.containsAll(Health.PERMISSIONS)).put("some", granted.isNotEmpty()))
    }
    val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        js("notif", JSONObject().put("ok", ok))
        Reminders.schedule(this)
    }
    private var photoUri: Uri? = null
    private val pickFile = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data?.data
        val uri = if (res.resultCode == RESULT_OK) (data ?: photoUri?.takeIf { (java.io.File(cacheDir, "share/photo.jpg").length()) > 0 }) else null
        fileCallback?.onReceiveValue(if (uri != null) arrayOf(uri) else null); fileCallback = null
    }

    /** Choix d'une photo : galerie, fichiers, ou appareil photo (sans autorisation CAMERA). */
    private fun chooseFile(images: Boolean) {
        val get = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType(if (images) "image/*" else "*/*")
        val extra = mutableListOf<Intent>()
        if (images) runCatching {
            val f = java.io.File(cacheDir, "share").apply { mkdirs() }.let { java.io.File(it, "photo.jpg") }
            f.delete()
            photoUri = androidx.core.content.FileProvider.getUriForFile(this, "app.cap2027.files", f)
            extra += Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).putExtra(android.provider.MediaStore.EXTRA_OUTPUT, photoUri)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(get, if (images) "Ma photo" else "Choisir un fichier")
        if (extra.isNotEmpty()) chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, extra.toTypedArray())
        pickFile.launch(chooser)
    }
    private val createFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val text = pendingSave; pendingSave = null
        if (uri != null && text != null) {
            val ok = runCatching { contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } }.isSuccess
            js("saved", JSONObject().put("ok", ok))
        }
    }

    fun saveFile(name: String, text: String) { pendingSave = text; createFile.launch(name) }

    fun notifAllowed(): Boolean = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun askNotif() {
        if (notifAllowed()) { js("notif", JSONObject().put("ok", true)); Reminders.schedule(this) }
        else notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    /** Envoie un message à la page : window.capNative({type, ...}). */
    fun js(type: String, data: JSONObject) {
        data.put("type", type)
        runOnUiThread { if (::web.isInitialized) web.evaluateJavascript("window.capNative&&window.capNative($data)", null) }
    }

    fun openExternal(uri: Uri) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        // Android 15 dessine l'appli sous les barres du système : on réserve leur place (et celle du clavier).
        val root = FrameLayout(this).apply { setBackgroundColor(0xFFF2F4FB.toInt()); addView(web) }
        setContentView(root)
        WindowCompat.getInsetsController(window, root).apply { isAppearanceLightStatusBars = true; isAppearanceLightNavigationBars = true }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsetsCompat.CONSUMED
        }
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            @Suppress("DEPRECATION") databaseEnabled = true
            mediaPlaybackRequiresUserGesture = true
            userAgentString = "$userAgentString Cap2027App/${BuildConfigLite.version(this@MainActivity)}"
        }
        web.addJavascriptInterface(Bridge(this), "CapApp")
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                val u = req.url
                val host = u.host ?: ""
                if ((u.scheme == "https" || u.scheme == "http") && INSIDE.any { host == it }) return false
                openExternal(u); return true
            }
        }
        // Un lien vers l'appli (.apk) : on la met à jour nous-mêmes, au lieu de ne rien faire. Les autres fichiers vont au navigateur.
        web.setDownloadListener { url, _, cd, mime, _ ->
            val apk = mime == "application/vnd.android.package-archive" || url.substringBefore('?').endsWith(".apk") || (cd ?: "").contains(".apk")
            if (apk && Updater.allowed(url)) Updater.start(this, url) else openExternal(Uri.parse(url))
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                fileCallback?.onReceiveValue(null); fileCallback = cb
                val images = p.acceptTypes.any { it.startsWith("image") }
                runCatching { chooseFile(images) }.onFailure { fileCallback = null; return false }
                return true
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) web.goBack() else { isEnabled = false; onBackPressedDispatcher.onBackPressed(); isEnabled = true }
            }
        })
        val start = intent?.data?.takeIf { it.host == "don-t-give-up.github.io" }?.toString()
        if (savedInstanceState != null) web.restoreState(savedInstanceState) else web.loadUrl(start ?: "$APP_URL?app=android")
        Reminders.channel(this)
        CapWidget.refresh(this)
    }

    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); web.saveState(outState) }

    override fun onResume() {
        super.onResume()
        web.evaluateJavascript("window.capNativeResume&&window.capNativeResume()", null)
        Updater.resume(this)
    }
}

object BuildConfigLite {
    fun version(a: android.content.Context): String = runCatching {
        a.packageManager.getPackageInfo(a.packageName, 0).versionName ?: "1"
    }.getOrDefault("1")
}
