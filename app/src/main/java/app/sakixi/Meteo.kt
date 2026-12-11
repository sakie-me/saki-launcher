package app.sakixi

import android.content.Context
import android.net.Uri
import org.json.JSONObject

/** Météo du moment, lue chez Breezy Weather : code du temps, température, ressenti (°C). */
data class Meteo(val code: String, val temperature: Double, val ressenti: Double?, val jour: Boolean)

/**
 * Lecture dans le fournisseur de Breezy Weather (autorisation org.breezyweather.READ_PROVIDER).
 * Pas de doc officielle trouvée : format relevé sur Breezy 6.2.2.
 *  - content://org.breezyweather.provider.weather/weather?temperatureUnit=c
 *    avec le filtre écrit en toutes lettres "id = CURRENT_POSITION" (Breezy le lit tel quel) ;
 *  - colonne "weather" = JSON compressé gzip : current.weatherCode, current.temperature.temperature.value,
 *    current.temperature.sourceFeelsLike (ou computedApparent).
 * Aucune connexion internet : SAKIΞ lit seulement ce que Breezy a déjà téléchargé.
 */
object LecteurMeteo {
    private val ADRESSE = Uri.parse("content://org.breezyweather.provider.weather/weather?temperatureUnit=c")

    fun lire(ctx: Context): Meteo? = runCatching {
        ctx.contentResolver.query(ADRESSE, null, "id = CURRENT_POSITION", null, null)?.use { c ->
            if (!c.moveToFirst()) return null
            val i = c.getColumnIndex("weather")
            if (i < 0 || c.isNull(i)) return null
            val json = java.util.zip.GZIPInputStream(c.getBlob(i).inputStream()).readBytes().toString(Charsets.UTF_8)
            val actuel = JSONObject(json).getJSONObject("current")
            val t = actuel.getJSONObject("temperature")
            fun valeur(nom: String) = t.optJSONObject(nom)?.optDouble("value")?.takeIf { !it.isNaN() }
            Meteo(
                code = actuel.optString("weatherCode", ""),
                temperature = valeur("temperature") ?: return null,
                ressenti = valeur("sourceFeelsLike") ?: valeur("computedApparent"),
                jour = estJour(JSONObject(json)),
            )
        }
    }.getOrNull()

    /** Jour ou nuit, d'après le lever et le coucher du soleil donnés par Breezy (sinon 7 h - 18 h). */
    private fun estJour(j: JSONObject): Boolean {
        val maintenant = System.currentTimeMillis()
        val soleil = j.optJSONArray("daily")?.optJSONObject(0)?.optJSONObject("sun")
        val lever = soleil?.optLong("riseDate", 0L) ?: 0L
        val coucher = soleil?.optLong("setDate", 0L) ?: 0L
        if (lever > 0 && coucher > lever) return maintenant in lever until coucher
        val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        return h in 7..17
    }
}
