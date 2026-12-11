package app.sakixi

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.StatusBarNotification

/*
 * Accès aux notifications (accordé une fois, dans les réglages d'Android).
 * Sert à deux choses, rien ne sort du téléphone (SAKIΞ n'a pas accès à Internet) :
 *  - les badges : nombre de messages non lus par appli, à côté de son nom dans la liste ;
 *  - la lecture en cours (Spotify, etc.), à côté de la météo.
 */
class Ecouteur : NotificationListenerService() {
    override fun onListenerConnected() { actif = this; recompter() }
    override fun onListenerDisconnected() { if (actif === this) actif = null; Notifs.poser(emptyMap()) }
    override fun onNotificationPosted(sbn: StatusBarNotification) = recompter()
    override fun onNotificationRemoved(sbn: StatusBarNotification) = recompter()

    private fun recompter() {
        val n = runCatching { activeNotifications }.getOrNull() ?: return
        val comptes = HashMap<String, Int>()
        val classement = runCatching { currentRanking }.getOrNull()
        val r = Ranking()
        for (s in n) {
            val f = s.notification.flags
            // Pas les notifications permanentes (lecture, VPN…) ni les résumés de groupe (comptés en double).
            if (!s.isClearable || f and Notification.FLAG_ONGOING_EVENT != 0 || f and Notification.FLAG_GROUP_SUMMARY != 0) continue
            // Ni celles dont l'appli (ou l'utilisateur, dans les réglages) a coupé la pastille : comme les lanceurs d'Android.
            // Exemple : une notification « mise à jour disponible » publiée dans un canal sans pastille.
            if (classement != null && classement.getRanking(s.key, r) && !r.canShowBadge()) continue
            val messages = s.notification.extras.getParcelableArray(Notification.EXTRA_MESSAGES)?.size ?: 0
            val k = when {
                messages > 0 -> messages                       // conversation : un par message
                s.notification.number > 0 -> s.notification.number
                else -> 1
            }
            comptes[s.packageName] = (comptes[s.packageName] ?: 0) + k
        }
        Notifs.poser(comptes)
    }

    companion object { @Volatile var actif: Ecouteur? = null }
}

/** Ce qui joue en ce moment. */
data class Lecture(val titre: String, val artiste: String, val enLecture: Boolean, val paquet: String)

object Notifs {
    private val principal = Handler(Looper.getMainLooper())
    var badges: Map<String, Int> = emptyMap(); private set
    /** Appelé (sur le fil principal) quand les badges ou la lecture changent. */
    var surChangement: (() -> Unit)? = null

    fun poser(m: Map<String, Int>) = principal.post { badges = m; surChangement?.invoke() }

    fun autorise(ctx: Context): Boolean =
        ctx.getSystemService(android.app.NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(ctx, Ecouteur::class.java))

    // --- Lecture en cours (sessions média d'Android, visibles grâce au même accès)
    var lecture: Lecture? = null; private set
    private var gestion: MediaSessionManager? = null
    private var choisi: MediaController? = null
    private val suiviControleur = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = relireLecture()
        override fun onMetadataChanged(metadata: MediaMetadata?) = relireLecture()
        override fun onSessionDestroyed() = relireSessions()
    }
    private val suiviSessions = MediaSessionManager.OnActiveSessionsChangedListener { relireSessions() }
    private var appli: Context? = null

    fun demarrer(ctx: Context) {
        if (!autorise(ctx)) return
        appli = ctx.applicationContext
        val g = ctx.getSystemService(MediaSessionManager::class.java)
        gestion = g
        runCatching { g.addOnActiveSessionsChangedListener(suiviSessions, ComponentName(ctx, Ecouteur::class.java), principal) }
        relireSessions()
        // Si Android a "endormi" l'écouteur, on lui demande de se reconnecter.
        if (Ecouteur.actif == null) runCatching { NotificationListenerService.requestRebind(ComponentName(ctx, Ecouteur::class.java)) }
    }

    fun arreter() {
        runCatching { gestion?.removeOnActiveSessionsChangedListener(suiviSessions) }
        choisi?.unregisterCallback(suiviControleur); choisi = null
        gestion = null
    }

    private fun relireSessions() {
        val ctx = appli ?: return
        val liste = runCatching { gestion?.getActiveSessions(ComponentName(ctx, Ecouteur::class.java)) }.getOrNull().orEmpty()
        // Celle qui joue ; à défaut, la plus récente (en pause) qui a un titre.
        val c = liste.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: liste.firstOrNull { it.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) != null }
        if (c?.sessionToken != choisi?.sessionToken) {
            choisi?.unregisterCallback(suiviControleur)
            choisi = c
            c?.registerCallback(suiviControleur, principal)
        }
        relireLecture()
    }

    private fun relireLecture() {
        val c = choisi
        val titre = c?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
        lecture = if (c == null || titre.isNullOrBlank()) null else Lecture(
            titre = titre,
            artiste = c.metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(),
            enLecture = c.playbackState?.state == PlaybackState.STATE_PLAYING,
            paquet = c.packageName,
        )
        surChangement?.invoke()
    }

    fun lectureOuPause() {
        val c = choisi ?: return
        if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play()
    }
    fun suivant() { choisi?.transportControls?.skipToNext() }
}
