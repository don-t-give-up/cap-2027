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
    private fun state(lvl: Int, held: Int = 0): String {
        val t = LocalDate.now()
        val rs = JSONArray()
        rs.put(JSONObject().put("t", "Boire 2 L d’eau").put("e", "💧").put("k", "qte").put("ok", held >= 1).put("p", if (held >= 1) "8/8" else "3/8"))
        rs.put(JSONObject().put("t", "Courir 20 min").put("e", "🏃").put("k", "jour").put("ok", held >= 2).put("p", ""))
        rs.put(JSONObject().put("t", "Ne plus fumer").put("e", "🚭").put("k", "arret").put("ok", held >= 3).put("p", ""))
        return JSONObject().put("name", "Léa").put("day", t.toString()).put("pts", if (held >= 2) 45 else 15).put("goal", 40).put("streak", if (lvl == 0) 6 else 0)
            .put("open", JSONObject().put(t.toString(), JSONArray(listOf("Courir 20 min", "Lire 15 min"))))
            .put("rn", 3).put("rstart", t.minusDays(30).toString()).put("rlast", t.minusDays(if (lvl == 0) (if (held > 0) 0L else 1L) else lvl + 1L).toString())
            .put("rauto", false).put("crk", lvl).put("rnames", JSONArray(listOf("Boire 2 L d’eau", "Courir 20 min")))
            .put("w", JSONObject().put("steps", if (held >= 2) 9120 else 4380).put("sgoal", 8000).put("rs", rs)).toString()
    }

    @Test fun renderAllLevels() {
        val c: Context = RuntimeEnvironment.getApplication()
        val out = File(System.getProperty("capOut") ?: "build/widget-shots").apply { mkdirs() }
        val report = StringBuilder()
        val cases = listOf(Triple(0, 3, "a"), Triple(0, 1, "b"), Triple(0, 0, "c"), Triple(1, 0, "1"), Triple(2, 0, "2"), Triple(3, 0, "3"), Triple(4, 0, "4"))
        for ((lvl, held, tag) in cases) {
            c.getSharedPreferences("cap", 0).edit().clear().putString("state", state(lvl, held)).commit()
            report.append("cas $tag niveau $lvl : crackLevel=").append(CapWidget.crackLevel(JSONObject(state(lvl, held)), LocalDate.now().toString())).append('\n')
            val rv: RemoteViews = CapWidget.views(c)
            val d = c.resources.displayMetrics.density
          for ((wd, hd) in listOf(340 to 150, 300 to 120)) {
            val w = (wd * d).toInt(); val h = (hd * d).toInt()
            val v = rv.apply(c, FrameLayout(c))
            v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, w, h)
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            b.eraseColor(0xFF5B7DB1.toInt())
            v.draw(android.graphics.Canvas(b))
            File(out, "widget_${tag}_$wd.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
          }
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
