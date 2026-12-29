package app.cap2027

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.widget.RemoteViews
import org.json.JSONObject
import java.time.LocalDate

/** Widget d'écran d'accueil : anneau des points du jour, série, et ce qui reste à faire. */
class CapWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) { for (id in ids) m.updateAppWidget(id, views(c)) }

    companion object {
        fun refresh(c: Context) {
            val m = AppWidgetManager.getInstance(c)
            val ids = m.getAppWidgetIds(ComponentName(c, CapWidget::class.java))
            if (ids.isNotEmpty()) for (id in ids) m.updateAppWidget(id, views(c))
        }

        private fun views(c: Context): RemoteViews {
            val st = c.getSharedPreferences("cap", 0).getString("state", null)?.let { runCatching { JSONObject(it) }.getOrNull() }
            val today = LocalDate.now().toString()
            val sameDay = st?.optString("day") == today
            val pts = if (sameDay) st!!.optInt("pts", 0) else 0
            val goal = st?.optInt("goal", 40)?.takeIf { it > 0 } ?: 40
            val streak = st?.optInt("streak", 0) ?: 0
            val open = st?.optJSONObject("open")?.optJSONArray(today)
            val left = (0 until (open?.length() ?: 0)).map { open!!.optString(it) }
            val v = RemoteViews(c.packageName, R.layout.widget)
            v.setImageViewBitmap(R.id.w_ring, ring(pts, goal))
            v.setTextViewText(R.id.w_title, when {
                st == null -> "Cap 2027"
                pts >= goal -> "Journée validée ✓"
                else -> "Encore ${goal - pts} points"
            })
            v.setTextViewText(R.id.w_sub, if (streak > 0) "🔥 Série de $streak jour${if (streak > 1) "s" else ""}" else "Lance ta série aujourd’hui")
            v.setTextViewText(R.id.w_list, when {
                st == null -> "Ouvre l’appli pour commencer."
                left.isEmpty() -> "Rien à faire de plus. Bravo !"
                else -> left.take(3).joinToString("\n") { "○ $it" } + if (left.size > 3) "\n+ ${left.size - 3} autre${if (left.size > 4) "s" else ""}" else ""
            })
            val pi = PendingIntent.getActivity(c, 3, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
            v.setOnClickPendingIntent(R.id.w_root, pi)
            return v
        }

        private fun ring(pts: Int, goal: Int): Bitmap {
            val s = 228; val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888); val cv = Canvas(b)
            val w = 26f; val r = RectF(w / 2 + 4, w / 2 + 4, s - w / 2 - 4, s - w / 2 - 4)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = w; strokeCap = Paint.Cap.ROUND }
            p.color = 0xFFE5E7EB.toInt(); cv.drawArc(r, 0f, 360f, false, p)
            val f = (pts.toFloat() / goal).coerceIn(0f, 1f)
            p.color = if (f >= 1f) 0xFF16A34A.toInt() else 0xFF2563EB.toInt()
            if (f > 0f) cv.drawArc(r, -90f, 360f * f, false, p)
            val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF111827.toInt(); textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD; textSize = 64f }
            cv.drawText("$pts", s / 2f, s / 2f + 10f, t)
            t.textSize = 30f; t.typeface = Typeface.DEFAULT; t.color = 0xFF6B7280.toInt()
            cv.drawText("/ $goal pts", s / 2f, s / 2f + 52f, t)
            return b
        }
    }
}
