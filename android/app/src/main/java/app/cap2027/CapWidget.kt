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
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.widget.RemoteViews
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.random.Random

/** Widget d'écran d'accueil : anneau des points du jour, série, et ce qui reste à faire.
 *  Il se fissure aussi, jour après jour, quand on ne tient plus ses résolutions, même sans ouvrir l'appli. */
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
            val crk = crackLevel(st, today)
            val v = RemoteViews(c.packageName, R.layout.widget)
            v.setImageViewBitmap(R.id.w_ring, ring(pts, goal))
            v.setImageViewBitmap(R.id.w_crack, cracks(crk))
            v.setInt(R.id.w_root, "setBackgroundResource", if (crk >= 3) R.drawable.widget_bg_red else if (crk >= 1) R.drawable.widget_bg_warn else R.drawable.widget_bg)
            v.setTextViewText(R.id.w_title, when {
                st == null -> "Cap 2027"
                crk >= 4 -> "💔 Ton appli a craqué"
                crk == 3 -> "⚠️ Ton appli va craquer !"
                crk >= 1 -> "⚠️ Ton appli se fissure"
                pts >= goal -> "Journée validée ✓"
                else -> "Encore ${goal - pts} points"
            })
            v.setTextViewText(R.id.w_sub, if (crk >= 1) "Tiens une résolution pour la réparer" else if (streak > 0) "🔥 Série de $streak jour${if (streak > 1) "s" else ""}" else "Lance ta série aujourd’hui")
            v.setTextViewText(R.id.w_list, when {
                st == null -> "Ouvre l’appli pour commencer."
                left.isEmpty() -> "Rien à faire de plus. Bravo !"
                else -> left.take(3).joinToString("\n") { "○ $it" } + if (left.size > 3) "\n+ ${left.size - 3} autre${if (left.size > 4) "s" else ""}" else ""
            })
            val pi = PendingIntent.getActivity(c, 3, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
            v.setOnClickPendingIntent(R.id.w_root, pi)
            return v
        }

        /** 0 : intacte ; 1, 2 : fissures ; 3 : va craquer ; 4 : a craqué. Même règle que dans l'appli. */
        fun crackLevel(st: JSONObject?, today: String): Int {
            if (st == null || st.optInt("rn", 0) == 0) return 0
            if (st.optBoolean("rauto", false)) return if (st.optString("day") == today) st.optInt("crk", 0) else 0
            val t = LocalDate.parse(today)
            val last = st.optString("rlast").takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                ?: st.optString("rstart").takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it).minusDays(1) }.getOrNull() } ?: return 0
            if (!last.isBefore(t)) return 0
            return (ChronoUnit.DAYS.between(last, t) - 1).toInt().coerceIn(0, 4)
        }

        private fun cracks(lvl: Int): Bitmap {
            val W = 500; val H = 220; val b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
            if (lvl <= 0) return b
            val cv = Canvas(b); val rnd = Random(7); val path = Path()
            // Les fissures restent dans les coins arrondis du widget (24 dp, environ 36 px une fois l'image étirée).
            cv.clipPath(Path().apply { addRoundRect(RectF(0f, 0f, W.toFloat(), H.toFloat()), 36f, 36f, Path.Direction.CW) })
            fun ray(x0: Float, y0: Float, a0: Float, len: Float, n: Int) {
                var x = x0; var y = y0; var a = a0; path.moveTo(x, y)
                repeat(n) { a += (rnd.nextFloat() - .5f) * .9f; x += kotlin.math.cos(a) * len / n; y += kotlin.math.sin(a) * len / n; path.lineTo(x, y) }
            }
            fun star(x: Float, y: Float, k: Int, len: Float, a0: Float) {
                for (i in 0 until k) {
                    val a = a0 + i * 6.283f / k + (rnd.nextFloat() - .5f) * .5f
                    ray(x, y, a, len * (.6f + rnd.nextFloat() * .7f), 6)
                    if (rnd.nextFloat() < .6f) { val t = .35f + rnd.nextFloat() * .3f; ray(x + kotlin.math.cos(a) * len * t, y + kotlin.math.sin(a) * len * t, a + if (rnd.nextFloat() < .5f) .8f else -.8f, len * .35f, 3) }
                }
            }
            fun ring(x: Float, y: Float, r: Float, k: Int) {
                for (i in 0 until k) {
                    val a = i * 6.283f / k; val bb = (i + 1) * 6.283f / k; val rr = r * (.85f + rnd.nextFloat() * .3f)
                    path.moveTo(x + kotlin.math.cos(a) * rr, y + kotlin.math.sin(a) * rr); path.lineTo(x + kotlin.math.cos(bb) * r, y + kotlin.math.sin(bb) * r)
                }
            }
            star(470f, 14f, 5, 150f, 1.9f)
            if (lvl >= 2) star(20f, 170f, 5, 140f, -.2f)
            if (lvl >= 3) { star(330f, 214f, 6, 170f, -1.6f); ring(470f, 14f, 40f, 4) }
            if (lvl >= 4) { star(240f, 100f, 12, 300f, 0f); ring(240f, 100f, 30f, 10); ring(240f, 100f, 70f, 12); ring(240f, 100f, 120f, 14) }
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
            p.color = 0x73141420; p.strokeWidth = 6f; cv.drawPath(path, p)
            p.color = 0xF2FFFFFF.toInt(); p.strokeWidth = 2.4f; cv.drawPath(path, p)
            return b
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
