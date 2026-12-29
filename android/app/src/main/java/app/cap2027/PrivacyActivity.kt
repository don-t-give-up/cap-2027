package app.cap2027

import android.app.Activity
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView

/** Page demandée par Health Connect : explique ce que Cap 2027 fait des données santé. */
class PrivacyActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val t = TextView(this).apply {
            setPadding(pad, pad, pad, pad); textSize = 17f
            text = """Cap 2027 et tes données santé

Cap 2027 lit seulement : ton nombre de pas par jour, la durée de ton sommeil, et le type, l’heure, la durée et la distance de tes séances de sport.

Pourquoi : pour cocher tes séances toutes seules, remplir ton sommeil dans ton bilan du jour, te donner des points quand tu atteins ton objectif de pas, et te marquer « vérifié » dans le classement.

Où ça va : ces chiffres sont envoyés au service de Cap 2027 (Cloudflare), rattachés à un numéro au hasard propre à ton téléphone, jamais à ton nom, ton e-mail ou ton numéro. Le classement montre seulement ton pseudo, tes points et la mention « vérifié ». Les données de plus de 60 jours sont effacées.

Cap 2027 ne lit ni ton rythme cardiaque, ni ton poids, ni tes autres données. Rien n’est vendu ni partagé.

Tu peux arrêter à tout moment : ouvre Health Connect, puis Autorisations des applis, puis Cap 2027, et retire l’accès."""
        }
        setContentView(ScrollView(this).apply { addView(t) })
    }
}
