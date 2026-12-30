package app.cap2027

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Widget d'écran d'accueil : mot d'encouragement, résolutions du jour, pas, points et série.
 *  Son fond est une terre verte qui sèche et se craquelle, jour après jour, quand on ne tient plus ses résolutions, même sans ouvrir l'appli. */
class CapWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) { for (id in ids) m.updateAppWidget(id, views(c)) }

    companion object {
        fun refresh(c: Context) {
            val m = AppWidgetManager.getInstance(c)
            val ids = m.getAppWidgetIds(ComponentName(c, CapWidget::class.java))
            if (ids.isNotEmpty()) for (id in ids) m.updateAppWidget(id, views(c))
        }

        private val EARTH = intArrayOf(R.drawable.earth_0, R.drawable.earth_1, R.drawable.earth_2, R.drawable.earth_3, R.drawable.earth_4)
        private fun fmt(n: Int) = String.format(java.util.Locale.FRANCE, "%,d", n).replace('\u202F', ' ').replace('\u00A0', ' ')

        private val CHIPS = intArrayOf(R.id.w_c1, R.id.w_c2, R.id.w_c3, R.id.w_c4, R.id.w_c5)

        internal fun views(c: Context): RemoteViews {
            val st = c.getSharedPreferences("cap", 0).getString("state", null)?.let { runCatching { JSONObject(it) }.getOrNull() }
            val todayD = LocalDate.now(); val today = todayD.toString()
            val sameDay = st?.optString("day") == today
            val pts = if (sameDay) st!!.optInt("pts", 0) else 0
            val goal = st?.optInt("goal", 40)?.takeIf { it > 0 } ?: 40
            val streak = st?.optInt("streak", 0) ?: 0
            val name = st?.optString("name", "")?.trim().orEmpty()
            val w = st?.optJSONObject("w")
            // Résolutions du jour : si l'appli n'a pas été ouverte aujourd'hui, rien n'est encore coché (sauf les « ne plus… », tenues tant qu'on ne craque pas).
            val rsA = w?.optJSONArray("rs")
            data class Rs(val t: String, val e: String, val ok: Boolean)
            val rs = (0 until (rsA?.length() ?: 0)).mapNotNull { i -> rsA!!.optJSONObject(i)?.let { o ->
                Rs(o.optString("t"), o.optString("e"), if (sameDay) o.optBoolean("ok") else o.optString("k") == "arret") } }
            val held = rs.count { it.ok }
            val steps = if (sameDay && w != null && w.has("steps") && !w.isNull("steps")) w.optInt("steps") else null
            val sgoal = w?.optInt("sgoal", 8000)?.takeIf { it > 0 } ?: 8000
            val crk = crackLevel(st, today)
            val dayOk = pts >= goal
            val v = RemoteViews(c.packageName, R.layout.widget)
            v.setImageViewResource(R.id.w_bg, EARTH[crk.coerceIn(0, 4)])
            // Anneau : résolutions tenues aujourd'hui (ou les points, s'il n'y a pas encore de résolution).
            v.setImageViewBitmap(R.id.w_ring, if (rs.isNotEmpty()) ring(held, rs.size, "$held/${rs.size}", "tenues") else ring(pts, goal, "$pts", "/ $goal pts"))
            v.setTextViewText(R.id.w_msg, message(st != null, crk, held, rs.size, name, dayOk, steps != null && steps >= sgoal, todayD.dayOfYear, rs.firstOrNull { !it.ok }?.t ?: ""))
            v.setTextViewText(R.id.w_badge, (if (streak > 0) "🔥 $streak j" else "🔥 0 j") + if (dayOk) "  ⭐" else "")
            v.setInt(R.id.w_badge, "setBackgroundResource", if (dayOk) R.drawable.w_pill_gold else R.drawable.w_pill)
            if (steps != null) {
                v.setViewVisibility(R.id.w_srow, android.view.View.VISIBLE)
                v.setProgressBar(R.id.w_sbar, 100, (steps * 100 / sgoal).coerceIn(0, 100), false)
                v.setTextViewText(R.id.w_stxt, fmt(steps) + if (steps >= sgoal) " ✓" else " pas")
            } else v.setViewVisibility(R.id.w_srow, android.view.View.GONE)
            v.setProgressBar(R.id.w_pbar, 100, (pts * 100 / goal).coerceIn(0, 100), false)
            v.setTextViewText(R.id.w_ptxt, if (dayOk) "$pts pts ✓" else "$pts/$goal pts")
            for ((k, id) in CHIPS.withIndex()) {
                val r = rs.getOrNull(k)
                if (r == null) { v.setViewVisibility(id, android.view.View.GONE); continue }
                v.setViewVisibility(id, android.view.View.VISIBLE)
                v.setTextViewText(id, r.e.ifEmpty { if (r.ok) "✓" else "•" })
                v.setInt(id, "setBackgroundResource", if (r.ok) R.drawable.w_chip_on else R.drawable.w_chip_off)
                v.setContentDescription(id, r.t + if (r.ok) " : tenue" else " : pas encore")
            }
            val pi = PendingIntent.getActivity(c, 3, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
            v.setOnClickPendingIntent(R.id.w_root, pi)
            return v
        }

        /** Anneau de progression : piste translucide, arc blanc, doré quand c'est complet. */
        private fun ring(n: Int, of: Int, big: String, small: String): android.graphics.Bitmap {
            val s = 234; val b = android.graphics.Bitmap.createBitmap(s, s, android.graphics.Bitmap.Config.ARGB_8888); val cv = android.graphics.Canvas(b)
            val sw = 24f; val r = android.graphics.RectF(sw / 2 + 3, sw / 2 + 3, s - sw / 2 - 3, s - sw / 2 - 3)
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; strokeWidth = sw; strokeCap = android.graphics.Paint.Cap.ROUND }
            val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0x33000000 }
            cv.drawCircle(s / 2f, s / 2f, s / 2f - sw - 2, fill)
            p.color = 0x40FFFFFF; cv.drawArc(r, 0f, 360f, false, p)
            val f = if (of > 0) (n.toFloat() / of).coerceIn(0f, 1f) else 0f
            p.color = if (f >= 1f) 0xFFFCD34D.toInt() else 0xFFFFFFFF.toInt()
            if (f > 0f) cv.drawArc(r, -90f, 360f * f, false, p)
            val t = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFFFFF.toInt(); textAlign = android.graphics.Paint.Align.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD; textSize = if (big.length > 4) 58f else 70f }
            cv.drawText(if (f >= 1f && of > 0) "🌟" else big, s / 2f, s / 2f + 14f, t)
            t.textSize = 27f; t.typeface = android.graphics.Typeface.DEFAULT; t.color = 0xE6FFFFFF.toInt()
            cv.drawText(if (f >= 1f && of > 0) "$big ✓" else small, s / 2f, s / 2f + 54f, t)
            return b
        }

        /** Un petit mot d'encouragement, qui change chaque jour ; il cite la prochaine résolution à tenir. */
        internal fun message(started: Boolean, crk: Int, held: Int, total: Int, name: String, dayOk: Boolean, stepsOk: Boolean, doy: Int, next: String = ""): String {
            val n = if (name.isNotEmpty()) " $name" else ""
            val nx = next.trim().let { if (it.length > 24) it.take(23).trimEnd() + "…" else it }
            fun pick(vararg l: String) = l.filter { it.isNotEmpty() }.let { it[doy % it.size] }
            fun withNext(s: String) = if (nx.isNotEmpty()) s else ""
            return when {
                !started -> "Bienvenue sur Cap 2027 👋"
                total == 0 -> pick("Ajoute tes résolutions 2027 ✍️", "Une résolution, et c’est parti 🚀")
                held >= total -> pick("Bravo$n, tout est tenu ! 🌟", "Quelle régularité$n ! ✨", "Journée parfaite$n 🏆")
                held > 0 -> pick("Déjà $held sur $total, continue 💪", "Encore ${total - held} et c’est gagné 🎯", withNext("Plus que « $nx » ! 🎯"))
                crk >= 4 -> pick("Pas grave$n, tout se rattrape 💪", "On repart aujourd’hui ? 🚀", withNext("« $nx », juste aujourd’hui 💪"))
                crk >= 1 -> pick("Allez$n, on s’y remet 💪", "Une résolution et c’est reparti 🚀", withNext("Et si tu faisais « $nx » ? 💪"))
                dayOk || stepsOk -> pick("Belle journée$n ! 🎉", "Tu bouges bien$n ! 👟")
                else -> pick("C’est parti$n ! 💪", "À toi de jouer$n 🎯", withNext("Aujourd’hui : « $nx » 💪"))
            }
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

    }
}
