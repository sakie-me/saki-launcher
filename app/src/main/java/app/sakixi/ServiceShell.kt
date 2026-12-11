package app.sakixi

import android.os.IBinder
import kotlin.math.exp
import kotlin.system.exitProcess

/**
 * Tourne DANS le processus Shizuku, avec les droits "shell" (comme le câble USB).
 * Ne fait qu'une chose : exécuter une commande et rendre ce qu'elle affiche.
 */
class ServiceShell : IShell.Stub() {
    override fun exec(commande: String): String {
        val p = ProcessBuilder("sh", "-c", commande).redirectErrorStream(true).start()
        val sortie = p.inputStream.bufferedReader().readText()
        p.waitFor()
        return sortie.trim()
    }

    // Gestionnaire d'affichage d'Android, joint directement (droits "shell" : CONTROL_DISPLAY_BRIGHTNESS).
    private val affichage: Any? by lazy {
        runCatching {
            val b = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
                .invoke(null, "display") as IBinder
            Class.forName("android.hardware.display.IDisplayManager\$Stub")
                .getMethod("asInterface", IBinder::class.java).invoke(null, b)
        }.getOrNull()
    }

    override fun luminosite(curseur: Float, finale: Boolean): Boolean = runCatching {
        val dm = affichage ?: return false
        val v = versLineaire(curseur)
        val nom = if (finale) "setBrightness" else "setTemporaryBrightness"
        dm.javaClass.getMethod(nom, Int::class.javaPrimitiveType, Float::class.javaPrimitiveType).invoke(dm, 0, v)
        true
    }.getOrDefault(false)

    /**
     * Position du curseur → luminosité réelle : formule standard d'Android (courbe HLG),
     * mesurée et vérifiée sur un Pixel 8 (100 % = 0,35428858, 50 % = 0,0295).
     */
    private fun versLineaire(f: Float): Float {
        val x = f.coerceIn(0f, 1f)
        val r = if (x <= 0.5f) (x / 0.5f) * (x / 0.5f) else exp((x - 0.55991073f) / 0.17883277f) + 0.28466892f
        return (r.coerceIn(0f, 12f) / 12f) * 0.35428858f
    }

    override fun destroy() = exitProcess(0)
}
