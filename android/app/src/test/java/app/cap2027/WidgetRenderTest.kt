package app.cap2027

import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class WidgetRenderTest {
    private fun state(lvl: Int): String {
        val t = LocalDate.now()
        return JSONObject().put("name", "Test").put("day", t.toString()).put("pts", 15).put("goal", 40).put("streak", 3)
            .put("open", JSONObject().put(t.toString(), JSONArray(listOf("Courir 20 min", "Lire 15 min"))))
            .put("rn", 1).put("rstart", t.minusDays(30).toString()).put("rlast", t.minusDays(if (lvl == 0) 0L else lvl + 1L).toString())
            .put("rauto", false).put("crk", lvl).put("rnames", JSONArray(listOf("Boire 2 L d’eau"))).toString()
    }

    @Test fun renderAllLevels() {
        val c: Context = RuntimeEnvironment.getApplication()
        val out = File(System.getProperty("capOut") ?: "build/widget-shots").apply { mkdirs() }
        val views = CapWidget.Companion::class.java.getDeclaredMethod("views", Context::class.java).apply { isAccessible = true }
        val report = StringBuilder()
        for (lvl in 0..4) {
            c.getSharedPreferences("cap", 0).edit().clear().putString("state", state(lvl)).commit()
            report.append("niveau $lvl : crackLevel=").append(CapWidget.crackLevel(JSONObject(state(lvl)), LocalDate.now().toString())).append('\n')
            val rv = views.invoke(CapWidget.Companion, c) as RemoteViews
            val parent = FrameLayout(c)
            val v = rv.apply(c, parent)
            val d = c.resources.displayMetrics.density
            val w = (340 * d).toInt(); val h = (150 * d).toInt()
            v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, w, h)
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            b.eraseColor(0xFF5B7DB1.toInt())
            v.draw(android.graphics.Canvas(b))
            File(out, "widget$lvl.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            // Rappel du soir et du matin à ce niveau
            for (slot in listOf("m", "s")) {
                c.getSharedPreferences("cap", 0).edit().remove("last").commit()
                val nm = c.getSystemService(NotificationManager::class.java)
                nm.cancelAll()
                Reminders.fire(c, slot)
                val n = shadowOf(nm).allNotifications.lastOrNull()
                report.append("  rappel $slot : ").append(n?.extras?.getCharSequence(NotificationCompat.EXTRA_TITLE)).append(" | ").append(n?.extras?.getCharSequence(NotificationCompat.EXTRA_TEXT)).append('\n')
            }
        }
        File(out, "report.txt").writeText(report.toString())
    }
}
