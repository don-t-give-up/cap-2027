package app.cap2027

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * Rappels du matin et du soir, calculés sur le téléphone (sans serveur).
 * La page envoie : {name, m, mt, s, st, open: {"2027-01-04": ["Courir", ...], ...}}.
 */
object Reminders {
    private const val CH = "rappels"

    fun channel(c: Context) {
        if (Build.VERSION.SDK_INT >= 26) c.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CH, "Rappels Cap 2027", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun state(c: Context): JSONObject? = c.getSharedPreferences("cap", 0).getString("state", null)?.let { runCatching { JSONObject(it) }.getOrNull() }

    private fun pi(c: Context, slot: String) = PendingIntent.getBroadcast(c, if (slot == "m") 1 else 2,
        Intent(c, ReminderReceiver::class.java).putExtra("slot", slot), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun schedule(c: Context) {
        val st = state(c) ?: return
        val am = c.getSystemService(AlarmManager::class.java)
        for (slot in listOf("m", "s")) {
            am.cancel(pi(c, slot))
            if (!st.optBoolean(slot, true)) continue
            val t = runCatching { LocalTime.parse(st.optString(slot + "t", if (slot == "m") "08:30" else "20:30")) }.getOrDefault(LocalTime.of(8, 30))
            var at = LocalDateTime.of(LocalDate.now(), t)
            if (!at.isAfter(LocalDateTime.now())) at = at.plusDays(1)
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), pi(c, slot))
        }
    }

    fun fire(c: Context, slot: String) {
        val st = state(c) ?: return
        schedule(c)
        if (!st.optBoolean(slot, true)) return
        val today = LocalDate.now()
        val prefs = c.getSharedPreferences("cap", 0)
        if (prefs.getString("last", "") == "$today$slot") return
        val name = st.optString("name", "").trim()
        val open = st.optJSONObject("open")?.optJSONArray(today.toString())
        val left = (0 until (open?.length() ?: 0)).map { open!!.optString(it) }
        val title: String; val body: String
        // Résolutions : on prévient quand l'appli se fissure, et le soir si aucune n'a été tenue (même règle que dans l'appli).
        val crk = CapWidget.crackLevel(st, today.toString())
        val rn = st.optJSONArray("rnames")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        val rlist = if (rn.isNotEmpty()) " : " + rn.take(2).joinToString(", ") + (if (rn.size > 2) "…" else "") + "." else "."
        val heldToday = st.optString("rlast") == today.toString()
        if (crk >= 4) {
            title = "💔 Ton appli a craqué"
            body = "Ça fait plusieurs jours sans tes résolutions. Ouvre Cap 2027 et tiens-en une aujourd’hui pour la réparer$rlist"
        } else if (crk == 3) {
            title = "⚠️ Ton appli va craquer !"
            body = "3 jours sans tes résolutions. Tiens-en une aujourd’hui avant qu’elle casse$rlist"
        } else if (crk >= 1) {
            title = "⚠️ Ton appli se fissure"
            body = (if (crk == 1) "Aucune résolution tenue hier." else "2 jours sans tes résolutions.") + " Répare-la en tenant une résolution aujourd’hui$rlist"
        } else if (slot == "s" && st.optInt("rn", 0) > 0 && !heldToday && rn.isNotEmpty()) {
            title = "Tes résolutions t’attendent"
            body = "Tu n’as pas encore tenu tes résolutions aujourd’hui (" + rn.take(2).joinToString(", ") + "). Sinon, demain, ton appli se fissure."
        } else if (slot == "m" && today.dayOfWeek == DayOfWeek.MONDAY) {
            title = "Nouvelle semaine" + (if (name.isNotEmpty()) ", $name" else "") + " !"
            body = "Ouvre Cap 2027 pour voir le bilan de ta semaine et ta place au classement. Ne lâche rien."
        } else if (slot == "m") {
            title = "Bonne journée" + (if (name.isNotEmpty()) " $name" else "") + " !"
            body = "Reste concentré sur cette journée. N’oublie pas de faire ce que tu dois faire" +
                (if (left.isNotEmpty()) " : ${left.size} chose${if (left.size > 1) "s" else ""} t’attend${if (left.size > 1) "ent" else ""}." else ".") + " Ne lâche rien."
        } else {
            if (left.isEmpty()) return
            title = "Attention, tu as oublié certaines choses"
            body = "Il reste : " + left.take(3).joinToString(", ") + (if (left.size > 3) "…" else "") + ". Ne casse pas ta série !"
        }
        prefs.edit().putString("last", "$today$slot").apply()
        channel(c)
        val open0 = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(c, CH).setSmallIcon(R.drawable.ic_stat).setColor(0xFF2563EB.toInt())
            .setContentTitle(title).setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(open0).setAutoCancel(true).build()
        runCatching { NotificationManagerCompat.from(c).notify(7, n) }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { Reminders.fire(c, i.getStringExtra("slot") ?: "m") }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Reminders.schedule(c)
        // Juste après une mise à jour : le widget prend tout de suite son nouveau look, et on efface le fichier téléchargé.
        if (i.action == Intent.ACTION_MY_PACKAGE_REPLACED) { Updater.cleanup(c); runCatching { CapWidget.refresh(c) } }
    }
}
