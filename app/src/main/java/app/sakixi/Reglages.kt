package app.sakixi

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.LocationManager
import android.app.NotificationManager
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.telephony.TelephonyManager
import kotlin.math.roundToInt

/** Toutes les cases possibles du panneau. Celles affichées, et leur ordre, se choisissent avec MODIFIER. */
enum class Tuile(val nom: Int) {
    WIFI(R.string.tuile_wifi), DONNEES(R.string.tuile_donnees), BLUETOOTH(R.string.tuile_bluetooth),
    AVION(R.string.tuile_avion), TORCHE(R.string.tuile_torche), NPD(R.string.tuile_npd),
    ROTATION(R.string.tuile_rotation), POSITION(R.string.tuile_position),
    SHAZAM(R.string.tuile_shazam),   // pas un réglage : lance l'écoute de Shazam. 
    ECO(R.string.tuile_eco),         // économiseur de batterie (dans la réserve par défaut)
    // Petits outils : ouvrent une appli, dans la réserve.
    CALCULATRICE(R.string.tuile_calculatrice),
    MINUTEUR(R.string.tuile_minuteur);

    /** Case qui ouvre un outil au lieu de basculer un réglage (pas d'état ON / OFF). */
    val outil get() = this == SHAZAM || this == CALCULATRICE || this == MINUTEUR
}

/** Les cases affichées, dans leur ordre (préférences "sakixi", clé "tuiles"). */
object ChoixTuiles {
    val DEPART = listOf(Tuile.WIFI, Tuile.DONNEES, Tuile.BLUETOOTH, Tuile.AVION, Tuile.TORCHE, Tuile.NPD, Tuile.ROTATION, Tuile.POSITION, Tuile.SHAZAM)
    const val MAX = 12
    fun lire(ctx: Context): MutableList<Tuile> {
        val brut = ctx.getSharedPreferences("sakixi", Context.MODE_PRIVATE).getString("tuiles", null) ?: return DEPART.toMutableList()
        return brut.split(',').mapNotNull { n -> Tuile.entries.firstOrNull { it.name == n } }.distinct().toMutableList()
    }
    fun garder(ctx: Context, l: List<Tuile>) {
        ctx.getSharedPreferences("sakixi", Context.MODE_PRIVATE).edit().putString("tuiles", l.joinToString(",") { it.name }).commit()
    }
}

/**
 * Lit et change les réglages du panneau.
 * Lecture : API Android normales. Changement : commandes "shell" via Shizuku (sauf torche et volume,
 * qu'Android laisse faire à toute appli). Sans Shizuku, on ouvre le réglage officiel à la place.
 */
class Reglages(private val ctx: Context, private val pouvoirs: Pouvoirs) {

    private val wm = ctx.getSystemService(WifiManager::class.java)
    private val tm = ctx.getSystemService(TelephonyManager::class.java)
    private val bt = ctx.getSystemService(BluetoothManager::class.java)?.adapter
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private val lm = ctx.getSystemService(LocationManager::class.java)
    private val pm = ctx.getSystemService(PowerManager::class.java)
    private val am = ctx.getSystemService(AudioManager::class.java)
    private val cam = ctx.getSystemService(CameraManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    private val idFlash: String? = runCatching {
        cam.cameraIdList.firstOrNull { cam.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
    }.getOrNull()
    private var torche = false
    private val rappelTorche = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(id: String, actif: Boolean) { if (id == idFlash) torche = actif }
    }
    init { runCatching { cam.registerTorchCallback(rappelTorche, main) } }

    /** Changements demandés mais pas encore visibles dans le système : on affiche l'état voulu. */
    private val voulu = mutableMapOf<Tuile, Pair<Boolean, Long>>()

    fun lire(t: Tuile): Boolean {
        voulu[t]?.let { (v, quand) -> if (System.currentTimeMillis() - quand < 2500) return v else voulu.remove(t) }
        val cr = ctx.contentResolver
        return runCatching {
            when (t) {
                Tuile.WIFI -> wm.isWifiEnabled
                Tuile.DONNEES -> tm.isDataEnabled
                Tuile.BLUETOOTH -> bt?.isEnabled == true
                Tuile.AVION -> Settings.Global.getInt(cr, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
                Tuile.TORCHE -> torche
                Tuile.NPD -> nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
                Tuile.ROTATION -> Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
                Tuile.POSITION -> lm.isLocationEnabled
                Tuile.SHAZAM, Tuile.CALCULATRICE, Tuile.MINUTEUR -> false
                Tuile.ECO -> pm.isPowerSaveMode
            }
        }.getOrDefault(false)
    }

    /** Bascule une case. Renvoie false si Shizuku manque (l'appelant ouvre alors le réglage officiel). */
    fun basculer(t: Tuile): Boolean {
        val nouveau = !lire(t)
        if (t == Tuile.TORCHE) {
            idFlash?.let { runCatching { cam.setTorchMode(it, nouveau) } }
            voulu[t] = nouveau to System.currentTimeMillis()
            return true
        }
        if (!pouvoirs.autorise) return false
        val cmd = when (t) {
            Tuile.WIFI -> "svc wifi " + if (nouveau) "enable" else "disable"
            Tuile.DONNEES -> "svc data " + if (nouveau) "enable" else "disable"
            Tuile.BLUETOOTH -> "cmd bluetooth_manager " + if (nouveau) "enable" else "disable"
            Tuile.AVION -> "cmd connectivity airplane-mode " + if (nouveau) "enable" else "disable"
            Tuile.NPD -> "cmd notification set_dnd " + if (nouveau) "on" else "off"
            Tuile.ROTATION -> "settings put system accelerometer_rotation " + if (nouveau) "1" else "0"
            Tuile.POSITION -> "cmd location set-location-enabled $nouveau"
            Tuile.ECO -> "cmd power set-mode " + if (nouveau) "1" else "0"
            Tuile.TORCHE -> return true
            Tuile.SHAZAM, Tuile.CALCULATRICE, Tuile.MINUTEUR -> return true
        }
        voulu[t] = nouveau to System.currentTimeMillis()
        pouvoirs.executer(cmd)
        return true
    }

    /** Page de réglages Android correspondante (appui long, ou secours sans Shizuku). */
    fun pageOfficielle(t: Tuile, secours: Boolean): Intent = Intent(
        when (t) {
            Tuile.WIFI -> if (secours) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS
            Tuile.DONNEES, Tuile.AVION ->
                if (secours) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIRELESS_SETTINGS
            Tuile.BLUETOOTH -> Settings.ACTION_BLUETOOTH_SETTINGS
            Tuile.TORCHE -> Settings.ACTION_DISPLAY_SETTINGS
            Tuile.NPD -> "android.settings.ZEN_MODE_SETTINGS"
            Tuile.ROTATION -> Settings.ACTION_DISPLAY_SETTINGS
            Tuile.POSITION -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            Tuile.SHAZAM, Tuile.CALCULATRICE, Tuile.MINUTEUR -> Settings.ACTION_SETTINGS
            Tuile.ECO -> Settings.ACTION_BATTERY_SAVER_SETTINGS
        }
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    // --- Luminosité : même chemin que le curseur officiel d'Android ("cmd display", en pourcentage).
    // Écrire le réglage système directement ne marche pas : la luminosité adaptative l'écrase aussitôt.
    private var lumConnue = 0.5f
    fun luminosite(): Float = lumConnue

    /** Relit la luminosité réelle (via Shizuku), puis prévient. */
    fun rafraichirLuminosite(fini: () -> Unit = {}) {
        val demande = System.currentTimeMillis()
        pouvoirs.executer("cmd display get-brightness --unit percentage") { r ->
            // Réponse arrivée après un geste sur le curseur : périmée, on la jette (sinon le curseur saute en arrière).
            if (derniereMain < demande) r?.trim()?.toFloatOrNull()?.let { lumConnue = (it / 100f).coerceIn(0f, 1f) }
            fini()
        }
    }

    private var derniereLum = 0L
    private var derniereMain = 0L
    fun reglerLuminosite(f: Float, final: Boolean) {
        lumConnue = f.coerceIn(0f, 1f); derniereMain = System.currentTimeMillis()
        // Chemin rapide : réglage temporaire pendant le glissé (sans rampe), définitif au lâcher.
        pouvoirs.luminosite(lumConnue, final) {
            // Repli : la commande, plus lente (Android fait glisser la luminosité doucement).
            val now = System.currentTimeMillis()
            if (final || now - derniereLum >= 60) {
                derniereLum = now
                val pct = "%.1f".format(java.util.Locale.ROOT, lumConnue * 100f)
                pouvoirs.executer("cmd display set-brightness $pct --unit percentage")
            }
        }
    }

    // --- Volume des médias : Android le laisse faire directement.
    fun volume(): Float {
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return am.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat()
    }
    fun reglerVolume(f: Float) {
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, (f.coerceIn(0f, 1f) * max).roundToInt(), 0)
    }
}
