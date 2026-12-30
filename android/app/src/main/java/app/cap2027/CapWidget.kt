package app.cap2027

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.core.widget.RemoteViewsCompat
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Widget d'écran d'accueil : mot d'encouragement, résolutions du jour, pas, points et série.
 *  Son fond est une terre verte qui sèche et se craquelle, jour après jour, quand on ne tient plus ses résolutions, même sans ouvrir l'appli. */
class CapWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) { for (id in ids) m.updateAppWidget(id, responsive(c, id)) }

    companion object {
        fun refresh(c: Context) {
            val m = AppWidgetManager.getInstance(c)
            val ids = m.getAppWidgetIds(ComponentName(c, CapWidget::class.java))
            if (ids.isNotEmpty()) for (id in ids) m.updateAppWidget(id, responsive(c, id))
        }

        private val EARTH = intArrayOf(R.drawable.earth_0, R.drawable.earth_1, R.drawable.earth_2, R.drawable.earth_3, R.drawable.earth_4)
        private fun fmt(n: Int) = String.format(java.util.Locale.FRANCE, "%,d", n).replace('\u202F', ' ').replace('\u00A0', ' ')

        /** Android 12 et plus : le widget choisit tout seul sa version selon sa taille (compacte sur 2 rangées, complète au-delà). */
        internal fun responsive(c: Context, id: Int): RemoteViews =
            if (android.os.Build.VERSION.SDK_INT >= 31) RemoteViews(mapOf(android.util.SizeF(100f, 80f) to views(c, id, true), android.util.SizeF(100f, 170f) to views(c, id, false)))
            else views(c, id, false)

        internal fun views(c: Context, widgetId: Int = 0, compact: Boolean = false): RemoteViews {
            val st = c.getSharedPreferences("cap", 0).getString("state", null)?.let { runCatching { JSONObject(it) }.getOrNull() }
            val todayD = LocalDate.now(); val today = todayD.toString()
            val sameDay = st?.optString("day") == today
            val pts = if (sameDay) st!!.optInt("pts", 0) else 0
            val goal = st?.optInt("goal", 40)?.takeIf { it > 0 } ?: 40
            val streak = st?.optInt("streak", 0) ?: 0
            val name = st?.optString("name", "")?.trim().orEmpty()
            val w = st?.optJSONObject("w")
            // Résolutions du jour : si l'appli n'a pas été ouverte aujourd'hui, rien n'est encore coché (sauf les « ne plus… », tenues tant qu'on ne craque pas).
            data class Rs(val t: String, val e: String, val ok: Boolean, val p: String, val s: Int, val h: Int)
            val rsA = w?.optJSONArray("rs")
            val rs = (0 until (rsA?.length() ?: 0)).mapNotNull { i -> rsA!!.optJSONObject(i)?.let { o ->
                val ok = if (sameDay) o.optBoolean("ok") else o.optString("k") == "arret"
                Rs(o.optString("t"), o.optString("e"), ok, if (sameDay) o.optString("p") else "", o.optInt("s", 0), o.optInt("h", 0)) } }
            data class Td(val t: String, val ok: Boolean, val late: Boolean)
            val tdA = if (sameDay) w?.optJSONArray("td") else null
            val td = (0 until (tdA?.length() ?: 0)).mapNotNull { i -> tdA!!.optJSONObject(i)?.let { Td(it.optString("t"), it.optBoolean("ok"), it.optBoolean("late")) } }
            val held = rs.count { it.ok }
            val steps = if (sameDay && w != null && w.has("steps") && !w.isNull("steps")) w.optInt("steps") else null
            val sgoal = w?.optInt("sgoal", 8000)?.takeIf { it > 0 } ?: 8000
            val crk = crackLevel(st, today)
            val dayOk = pts >= goal
            val v = RemoteViews(c.packageName, R.layout.widget)
            v.setImageViewResource(R.id.w_bg, EARTH[crk.coerceIn(0, 4)])
            if (compact && android.os.Build.VERSION.SDK_INT >= 31) {
                // Petit widget : le titre tient sur une ligne et la phrase de motivation reste bien visible ; on cache l'anneau et les barres.
                v.setViewVisibility(R.id.w_ring, android.view.View.GONE)
                v.setViewVisibility(R.id.w_bars, android.view.View.GONE)
                v.setInt(R.id.w_msg, "setMaxLines", 1)
                v.setTextViewTextSize(R.id.w_msg, android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
                v.setTextViewTextSize(R.id.w_quote, android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
                v.setViewLayoutMargin(R.id.w_quote, RemoteViews.MARGIN_TOP, 5f, android.util.TypedValue.COMPLEX_UNIT_DIP)
                v.setViewLayoutMargin(R.id.w_listbox, RemoteViews.MARGIN_TOP, 5f, android.util.TypedValue.COMPLEX_UNIT_DIP)
            }
            v.setTextViewText(R.id.w_quote, "💬 " + quote(crk, todayD.dayOfYear))
            v.setImageViewBitmap(R.id.w_ring, if (rs.isNotEmpty()) ring(held, rs.size, "$held/${rs.size}", "tenues") else ring(pts, goal, "$pts", "/ $goal pts"))
            v.setTextViewText(R.id.w_msg, message(st != null, crk, held, rs.size, name, dayOk, steps != null && steps >= sgoal, todayD.dayOfYear, rs.firstOrNull { !it.ok }?.t ?: ""))
            v.setTextViewText(R.id.w_badge, "🔥 $streak j" + if (dayOk) " ⭐" else "")
            v.setInt(R.id.w_badge, "setBackgroundResource", if (dayOk) R.drawable.w_pill_gold else R.drawable.w_pill)
            if (steps != null) {
                v.setViewVisibility(R.id.w_srow, android.view.View.VISIBLE)
                v.setProgressBar(R.id.w_sbar, 100, (steps * 100 / sgoal).coerceIn(0, 100), false)
                v.setTextViewText(R.id.w_stxt, if (steps >= sgoal) fmt(steps) + " ✓" else fmt(steps))
            } else v.setViewVisibility(R.id.w_srow, android.view.View.GONE)
            v.setProgressBar(R.id.w_pbar, 100, (pts * 100 / goal).coerceIn(0, 100), false)
            v.setTextViewText(R.id.w_ptxt, if (dayOk) "$pts ✓" else "$pts/$goal")

            // La liste qui défile : résolutions, puis tâches du jour.
            val items = RemoteViewsCompat.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(2)
            var n = 0L
            fun head(t: String) { items.addItem(++n, RemoteViews(c.packageName, R.layout.w_head).apply { setTextViewText(R.id.w_h_t, t) }) }
            fun row(chk: String, ok: Boolean, t: String, right: String, desc: String) {
                items.addItem(++n, RemoteViews(c.packageName, R.layout.w_item).apply {
                    setTextViewText(R.id.w_i_chk, chk)
                    setInt(R.id.w_i_chk, "setBackgroundResource", if (ok) R.drawable.w_chip_on else R.drawable.w_chip_off)
                    setInt(R.id.w_i_root, "setBackgroundResource", if (ok) R.drawable.w_row_done else R.drawable.w_row)
                    setTextViewText(R.id.w_i_t, t)
                    setTextColor(R.id.w_i_t, if (ok && chk == "✓") 0xCCFFFFFF.toInt() else 0xFFFFFFFF.toInt())
                    setTextViewText(R.id.w_i_r, right)
                    setContentDescription(R.id.w_i_root, desc)
                    setOnClickFillInIntent(R.id.w_i_root, Intent())
                })
            }
            if (rs.isNotEmpty()) {
                head("MES RÉSOLUTIONS  ·  $held/${rs.size}")
                for (r in rs.sortedBy { it.ok }) {
                    val right = listOfNotNull(r.p.ifEmpty { null }, if (r.s > 0) "🔥 ${r.s} j" else if (r.h > 0) "${r.h} j tenus" else null).joinToString("  ")
                    row(r.e.ifEmpty { if (r.ok) "✓" else "" }, r.ok, r.t, if (r.ok && right.isEmpty()) "✓" else right, r.t + if (r.ok) " : tenue aujourd’hui" else " : pas encore")
                }
            }
            if (td.isNotEmpty()) {
                head("AUJOURD’HUI  ·  ${td.count { it.ok }}/${td.size}")
                for (x in td) row(if (x.ok) "✓" else "", x.ok, x.t, if (x.late) "en retard" else "", x.t + if (x.ok) " : fait" else " : à faire")
            }
            val open = PendingIntent.getActivity(c, 3, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            // Le gabarit doit pouvoir recevoir le « fill-in » de chaque ligne : il est donc MUTABLE (il n'ouvre que notre appli).
            val tpl = PendingIntent.getActivity(c, 4, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            v.setOnClickPendingIntent(android.R.id.background, open)
            v.setPendingIntentTemplate(R.id.w_list, tpl)
            if (n > 0) {
                RemoteViewsCompat.setRemoteAdapter(c, v, widgetId, R.id.w_list, items.build())
                v.setViewVisibility(R.id.w_empty, android.view.View.GONE)
            } else {
                v.setViewVisibility(R.id.w_list, android.view.View.GONE)
                v.setViewVisibility(R.id.w_empty, android.view.View.VISIBLE)
            }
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

        /** La phrase de motivation du jour (une nouvelle chaque jour) ; quand on a lâché, des phrases pour repartir. */
        private val QUOTES = listOf(
            "Chaque petit pas compte. Fais-en un aujourd’hui.",
            "Pas besoin de perfection, juste de régularité.",
            "Ce que tu fais aujourd’hui construit ton 2027.",
            "La motivation te lance, l’habitude te fait tenir.",
            "Un jour à la fois. Celui-ci compte.",
            "Tes envies sont plus fortes que tes excuses.",
            "Petit effort chaque jour = grand changement.",
            "Commence là où tu es, avec ce que tu as.",
            "Ne compte pas les jours, fais que les jours comptent.",
            "Le plus dur, c’est de commencer. Tu l’as déjà fait.",
            "Tiens bon : dans un mois, tu te remercieras.",
            "Une promesse tenue envers toi-même vaut de l’or.",
            "Lentement mais sûrement, tu avances.",
            "Fais-le pour la personne que tu veux devenir.",
            "Aujourd’hui est une nouvelle chance.",
            "Les champions sont faits de petits matins.",
            "Ton futur toi te remercie déjà.",
            "La régularité bat le talent.",
            "Rien ne change si tu ne changes rien.",
            "Un pas de plus que hier, c’est gagné.",
            "Crois en toi, tu as déjà tenu jusqu’ici.")
        private val QUOTES_BACK = listOf(
            "Une mauvaise journée n’efface pas tes progrès.",
            "Tomber, ça arrive. Se relever, c’est ça qui compte.",
            "Pas grave. Recommence aujourd’hui, c’est tout.",
            "Le meilleur moment pour reprendre, c’est maintenant.",
            "Tu as su commencer, tu sais recommencer.")
        internal fun quote(crk: Int, doy: Int): String = if (crk >= 1) QUOTES_BACK[doy % QUOTES_BACK.size] else QUOTES[doy % QUOTES.size]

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
