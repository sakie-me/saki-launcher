package app.sakixi

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import rikka.shizuku.Shizuku

/**
 * Accès aux pouvoirs "shell" via Shizuku. Tout est local au téléphone.
 * Si Shizuku ne tourne pas (après un redémarrage), `pret` est faux et le panneau retombe
 * sur les volets officiels d'Android.
 */
class Pouvoirs(private val ctx: Context) {

    private var shell: IShell? = null
    private val enAttente = mutableListOf<(IShell) -> Unit>()

    val shizukuTourne get() = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
    val autorise get() = shizukuTourne && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    val pret get() = shell != null

    private val args = Shizuku.UserServiceArgs(ComponentName(ctx.packageName, ServiceShell::class.java.name))
        .daemon(false)
        .processNameSuffix("shell")
        .version(2) // à augmenter à chaque changement du service, sinon Shizuku garde l'ancien

    private val connexion = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName?, b: IBinder?) {
            if (b == null || !b.pingBinder()) return
            val s = IShell.Stub.asInterface(b)
            shell = s
            enAttente.forEach { it(s) }; enAttente.clear()
        }
        override fun onServiceDisconnected(n: ComponentName?) { shell = null }
    }

    // Shizuku arrêté : la connexion au service meurt avec lui, on l'oublie pour en refaire une neuve.
    init { Shizuku.addBinderDeadListener { shell = null } }

    /** Demande l'autorisation à Shizuku (fenêtre de Shizuku, l'utilisateur répond). */
    fun demanderAutorisation(reponse: (Boolean) -> Unit) {
        if (!shizukuTourne) { reponse(false); return }
        if (autorise) { reponse(true); return }
        val l = object : Shizuku.OnRequestPermissionResultListener {
            override fun onRequestPermissionResult(code: Int, resultat: Int) {
                Shizuku.removeRequestPermissionResultListener(this)
                reponse(resultat == PackageManager.PERMISSION_GRANTED)
            }
        }
        Shizuku.addRequestPermissionResultListener(l)
        Shizuku.requestPermission(42)
    }

    // Une seule file d'attente : les réglages de luminosité arrivent dans l'ordre.
    private val file = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** Luminosité directe ; renvoie (via repli) false si l'appel direct n'est pas possible. */
    fun luminosite(f: Float, finale: Boolean, repli: () -> Unit) {
        if (!autorise) return
        val s = shell?.takeIf { it.asBinder().pingBinder() }
        if (s == null) { // service pas encore joint (ou mort avec un ancien Shizuku)
            shell = null // on le joint, et on passe par la commande pour cette fois
            runCatching { Shizuku.bindUserService(args, connexion) }
            repli(); return
        }
        file.execute {
            val ok = runCatching { s.luminosite(f, finale) }.getOrDefault(false)
            if (!ok) android.os.Handler(android.os.Looper.getMainLooper()).post(repli)
        }
    }

    /** Exécute une commande shell ; le résultat revient sur le fil principal. */
    fun executer(commande: String, resultat: (String?) -> Unit = {}) {
        if (!autorise) { resultat(null); return }
        val faire: (IShell) -> Unit = { s ->
            Thread {
                val r = runCatching { s.exec(commande) }.getOrNull()
                android.os.Handler(android.os.Looper.getMainLooper()).post { resultat(r) }
            }.start()
        }
        val s = shell?.takeIf { it.asBinder().pingBinder() }
        if (s == null) shell = null
        if (s != null) faire(s) else {
            enAttente += faire
            runCatching { Shizuku.bindUserService(args, connexion) }.onFailure { resultat(null) }
        }
    }
}
