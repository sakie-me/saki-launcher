package app.sakixi

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager

/**
 * Liste de départ : générée UNE fois, au premier lancement, avec des noms génériques
 * qui pointent vers les outils trouvés sur CE téléphone. Pour chaque rôle : l'appli réglée par défaut,
 * sinon la première trouvée. Un rôle sans appli n'est pas créé ; une appli déjà prise par un rôle
 * n'est pas reprise par un autre (deux noms qui ouvrent la même appli, c'est confus).
 * Ensuite la liste lui appartient : plus rien n'est généré.
 */
object Depart {
    fun liste(ctx: Context): List<Entree> {
        val pm = ctx.packageManager
        fun lancable(p: String?) = p != null && p != "android" && pm.getLaunchIntentForPackage(p) != null
        /** L'appli par défaut pour ce geste, sinon la première qui sait le faire. */
        fun pour(i: Intent): String? {
            val defaut = pm.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
            if (lancable(defaut)) return defaut
            return pm.queryIntentActivities(i, 0).map { it.activityInfo.packageName }.firstOrNull { lancable(it) }
        }
        fun categorie(c: String) = Intent(Intent.ACTION_MAIN).addCategory(c)
        val roles: List<Pair<Int, () -> String?>> = listOf(
            R.string.dep_telephone to {
                runCatching { (ctx.getSystemService(TelecomManager::class.java)).defaultDialerPackage }.getOrNull()
                    ?.takeIf { lancable(it) } ?: pour(Intent(Intent.ACTION_DIAL))
            },
            R.string.dep_messages to {
                Telephony.Sms.getDefaultSmsPackage(ctx)?.takeIf { lancable(it) } ?: pour(categorie(Intent.CATEGORY_APP_MESSAGING))
            },
            R.string.dep_navigateur to { pour(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org"))) ?: pour(categorie(Intent.CATEGORY_APP_BROWSER)) },
            R.string.dep_mail to { pour(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))) ?: pour(categorie(Intent.CATEGORY_APP_EMAIL)) },
            R.string.dep_agenda to { pour(categorie(Intent.CATEGORY_APP_CALENDAR)) },
            R.string.dep_camera to { pour(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)) },
            R.string.dep_photos to { pour(categorie(Intent.CATEGORY_APP_GALLERY)) },
            R.string.dep_cartes to { pour(categorie(Intent.CATEGORY_APP_MAPS)) ?: pour(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0"))) },
            R.string.dep_musique to { pour(categorie(Intent.CATEGORY_APP_MUSIC)) },
            R.string.dep_contacts to { pour(categorie(Intent.CATEGORY_APP_CONTACTS)) },
            R.string.dep_calculatrice to { pour(categorie(Intent.CATEGORY_APP_CALCULATOR)) },
            R.string.dep_boutique to { pour(categorie(Intent.CATEGORY_APP_MARKET)) },
            R.string.dep_reglages to { pour(Intent(Settings.ACTION_SETTINGS)) },
        )
        val pris = HashSet<String>()
        val langue = ctx.resources.configuration.locales[0]
        return roles.mapNotNull { (nom, trouver) ->
            val p = runCatching { trouver() }.getOrNull() ?: return@mapNotNull null
            if (!pris.add(p)) return@mapNotNull null
            Entree(ctx.getString(nom).uppercase(langue), p)
        }
    }
}
