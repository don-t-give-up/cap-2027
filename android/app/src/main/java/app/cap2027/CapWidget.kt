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
            data class Rs(val t: String, val e: String, val ok: Boolean, val p: String)
            val rs = (0 until (rsA?.length() ?: 0)).mapNotNull { i -> rsA!!.optJSONObject(i)?.let { o ->
                val k = o.optString("k"); val ok = if (sameDay) o.optBoolean("ok") else k == "arret"
                Rs(o.optString("t"), o.optString("e"), ok, if (sameDay) o.optString("p") else "") } }
            val held = rs.count { it.ok }
            val steps = if (sameDay && w != null && w.has("steps") && !w.isNull("steps")) w.optInt("steps") else null
            val sgoal = w?.optInt("sgoal", 8000)?.takeIf { it > 0 } ?: 8000
            val crk = crackLevel(st, today)
            val v = RemoteViews(c.packageName, R.layout.widget)
            v.setImageViewResource(R.id.w_bg, EARTH[crk.coerceIn(0, 4)])
            v.setTextViewText(R.id.w_msg, message(st != null, crk, held, rs.size, name, pts >= goal, steps != null && steps >= sgoal, todayD.dayOfYear))
            v.setTextViewText(R.id.w_v1, if (rs.isEmpty()) "—" else "$held/${rs.size}")
            v.setTextViewText(R.id.w_v2, steps?.let { fmt(it) } ?: "—")
            v.setTextViewText(R.id.w_l2, if (steps != null && steps >= sgoal) "pas ✓" else "pas")
            v.setTextViewText(R.id.w_v3, "$pts")
            v.setTextViewText(R.id.w_l3, if (pts >= goal) "points ✓" else "/ $goal points")
            v.setTextViewText(R.id.w_v4, if (streak > 0) "🔥 $streak" else "0")
            v.setTextViewText(R.id.w_l4, if (streak > 1) "jours de série" else "jour de série")
            v.setTextViewText(R.id.w_list, when {
                st == null -> "Ouvre l’appli pour commencer."
                rs.isEmpty() -> "Ajoute tes résolutions 2027 dans l’appli."
                else -> rs.take(4).joinToString("   ") { (if (it.ok) "✓ " else "○ ") + (if (it.e.isNotEmpty()) it.e + " " else "") + it.t + (if (it.p.isNotEmpty()) " (${it.p})" else "") }
            })
            val pi = PendingIntent.getActivity(c, 3, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
            v.setOnClickPendingIntent(R.id.w_root, pi)
            return v
        }

        /** Un petit mot d'encouragement, qui change chaque jour. */
        internal fun message(started: Boolean, crk: Int, held: Int, total: Int, name: String, dayOk: Boolean, stepsOk: Boolean, doy: Int): String {
            val n = if (name.isNotEmpty()) " $name" else ""
            fun pick(vararg l: String) = l[doy % l.size]
            return when {
                !started -> "Bienvenue sur Cap 2027 🌱"
                total == 0 -> pick("Note tes résolutions 2027 🌱", "Une résolution, et c’est parti 🌱")
                crk >= 4 -> pick("Tout sec ? 1 résolution suffit 💧", "Rien n’est perdu, arrose-la 💧")
                crk == 3 -> pick("Ta terre a soif : 1 résolution 💧", "Ça sèche fort, arrose vite 💧")
                crk >= 1 -> pick("Ta terre sèche, arrose-la 💧", "Petit coup de mou ? On repart 🌱")
                held >= total -> pick("Bravo$n, tout est tenu ! 🌟", "Quelle régularité$n ! ✨", "Journée parfaite$n 🌟")
                held > 0 -> pick("Déjà $held sur $total, continue 💪", "Bien parti$n ! Encore ${total - held} 💪")
                dayOk || stepsOk -> pick("Belle journée$n ! 🌱", "Tu bouges bien$n ! 💪")
                else -> pick("Nouvelle journée$n, vas-y 💪", "Un petit pas, c’est gagné 🌱", "Ta terre est bien verte 🌱")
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
