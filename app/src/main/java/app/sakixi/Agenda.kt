package app.sakixi

import android.content.ContentUris
import android.content.Context
import android.provider.CalendarContract
import java.util.Calendar
import java.util.TimeZone

/** Le prochain rendez-vous, affiché sous la météo. */
data class RendezVous(val id: Long, val titre: String, val debut: Long, val fin: Long, val journee: Boolean) {
    /** Ce qui précède le titre : "14:00", "DEMAIN 09:00", "JUSQU'À 15:00", "AUJOURD'HUI"… */
    fun quand(ctx: Context, maintenant: Long = System.currentTimeMillis()): String {
        val hh = { t: Long -> Calendar.getInstance().apply { timeInMillis = t }.let { "%02d:%02d".format(it.get(Calendar.HOUR_OF_DAY), it.get(Calendar.MINUTE)) } }
        val jour = { t: Long -> Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) } }
        val demain = jour(maintenant + 86_400_000L)
        if (journee) return if (jourUtc(debut) == jour(maintenant) || debut <= maintenant) ctx.getString(R.string.ag_aujourdhui) else ctx.getString(R.string.ag_demain)
        return when {
            debut <= maintenant -> ctx.getString(R.string.ag_jusqua, hh(fin))
            jour(debut) == demain -> ctx.getString(R.string.ag_demain_a, hh(debut))
            else -> hh(debut)
        }
    }
    // Les événements "toute la journée" sont stockés à minuit UTC : on lit leur date en UTC.
    private fun jourUtc(t: Long) = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = t }
        .let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
}

object LecteurAgenda {
    /**
     * En priorité : le rendez-vous en cours ou le prochain, s'il commence dans les 24 h.
     * À défaut : un événement "toute la journée" d'aujourd'hui ou de demain. Sinon rien (null).
     * Les invitations refusées sont ignorées.
     */
    fun lire(ctx: Context): RendezVous? = runCatching {
        val now = System.currentTimeMillis()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, now - 86_400_000L); ContentUris.appendId(it, now + 2 * 86_400_000L)
        }.build()
        val cols = arrayOf(
            CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.SELF_ATTENDEE_STATUS,
            CalendarContract.Instances.VISIBLE,
        )
        val minuitDemainSoir = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, 2); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
        }.timeInMillis
        var horaire: RendezVous? = null
        var journee: RendezVous? = null
        ctx.contentResolver.query(uri, cols, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext()) {
                if (c.getInt(6) == 0) continue
                if (c.getInt(5) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                val r = RendezVous(c.getLong(0), c.getString(1)?.trim().orEmpty().ifEmpty { ctx.getString(R.string.ag_sans_titre) },
                    c.getLong(2), c.getLong(3), c.getInt(4) == 1)
                if (r.fin <= now) continue
                if (r.journee) { if (journee == null && r.debut < minuitDemainSoir) journee = r }
                else if (horaire == null && r.debut < now + 86_400_000L) horaire = r
            }
        }
        horaire ?: journee
    }.getOrNull()
}
