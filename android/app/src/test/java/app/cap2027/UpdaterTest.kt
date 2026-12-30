package app.cap2027

import android.content.Intent
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdaterTest {
    private val out = File(System.getenv("CAP_SHOTS") ?: "build/widget-shots").apply { mkdirs() }

    @Test fun downloadFollowsRedirectAndReportsProgress() {
        val apk = File(System.getenv("CAP_APK") ?: "../../cap2027.apk").readBytes()
        // Mini serveur : /apk redirige (302) vers /cap2027.apk, qui renvoie la vraie appli.
        val srv = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        Thread {
            runCatching { while (true) { srv.accept().use { sock ->
                val req = sock.getInputStream().bufferedReader().readLine() ?: ""
                val os = sock.getOutputStream()
                if (req.startsWith("GET /apk ")) os.write("HTTP/1.1 302 Found\r\nLocation: /cap2027.apk\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                else { os.write("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: ${apk.size}\r\nConnection: close\r\n\r\n".toByteArray()); os.write(apk) }
                os.flush() } } }
        }.apply { isDaemon = true }.start()
        try {
            val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            val seen = mutableListOf<Int>()
            val f = Updater.download(a, "http://127.0.0.1:${srv.localPort}/apk") { seen += it }
            assertEquals(apk.size.toLong(), f.length())
            assertEquals(100, seen.last())
            assertTrue(seen.size >= 5)
            val newer = runCatching { Updater.isNewer(a, f) }
            File(out, "updater.txt").writeText("download ok ${f.length()} octets, progression $seen\nisNewer: $newer\n" +
                "allowed raw=${Updater.allowed("https://raw.githubusercontent.com/don-t-give-up/cap-2027/main/cap2027.apk")} " +
                "http=${Updater.allowed("http://raw.githubusercontent.com/x.apk")} autre=${Updater.allowed("https://example.com/x.apk")}\n")
            assertTrue(Updater.allowed("https://raw.githubusercontent.com/don-t-give-up/cap-2027/main/cap2027.apk"))
            assertTrue(!Updater.allowed("https://example.com/x.apk") && !Updater.allowed("http://raw.githubusercontent.com/x.apk"))
        } finally { srv.close() }
    }

    @Test fun installAsksPermissionThenOpensInstaller() {
        val ctl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = ctl.get()
        val sa = shadowOf(a)
        File(System.getenv("CAP_APK") ?: "../../cap2027.apk").copyTo(Updater.file(a), overwrite = true)
        a.getSharedPreferences("cap", 0).edit().putBoolean("upd_ready", true).apply()
        val spm = shadowOf(a.packageManager)
        spm.setCanRequestPackageInstalls(false)
        while (sa.nextStartedActivity != null) {}
        Updater.install(a)
        val s = sa.nextStartedActivity
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, s.action)
        assertEquals("package:app.cap2027", s.dataString)
        // L'utilisateur active « Autoriser » puis revient : l'installation reprend toute seule.
        spm.setCanRequestPackageInstalls(true)
        ctl.pause().resume()
        val i = generateSequence { sa.nextStartedActivity }.firstOrNull { it.action == Intent.ACTION_VIEW }
        assertTrue("installer opened", i != null)
        assertEquals("application/vnd.android.package-archive", i!!.type)
        assertEquals("content", i.data!!.scheme)
        assertTrue(i.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        File(out, "updater.txt").appendText("permission: ${s.action} ${s.dataString}\ninstaller: ${i.action} ${i.type} ${i.data}\n")
        // Après la mise à jour, le fichier est effacé.
        Updater.cleanup(a)
        assertTrue(!Updater.file(a).exists() || Updater.file(a).length() == 0L)
    }
}
