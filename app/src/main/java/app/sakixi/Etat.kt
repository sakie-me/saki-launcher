package app.sakixi

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.telephony.SignalStrength
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import java.net.Inet4Address
import java.net.Inet6Address

/** 0 = éteint, 1 = allumé mais rien de connecté, 2 = connecté / actif. */
data class Etat(
    val tailscale: Boolean = false,
    val vpn: Boolean = false,
    val bluetooth: Int = 0,
    val reseau: String = "",      // "5G", "4G+", "4G", "3G", "2G", "" = pas de service
    val donneesMobiles: Boolean = false,
    val signal: Int = 0,          // 0 à 4
    val wifi: Int = 0,
)

/**
 * Lit l'état du téléphone avec les moyens officiels d'Android (aucune lecture de notifications).
 * Tailscale est reconnu à son adresse sur le VPN : 100.64.0.0/10 ou fd7a:115c:a1e0::/48.
 */
class LecteurEtat(private val ctx: Context, private val changement: (Etat) -> Unit) {

    private val cm = ctx.getSystemService(ConnectivityManager::class.java)
    private val wm = ctx.getSystemService(WifiManager::class.java)
    private val tm = ctx.getSystemService(TelephonyManager::class.java)
    private val bt: BluetoothAdapter? = ctx.getSystemService(BluetoothManager::class.java)?.adapter
    private val main = Handler(Looper.getMainLooper())

    private var signal = 0
    private var reseau = ""
    private var dernier: Etat? = null

    private val rappelReseau = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: Network) = rafraichir()
        override fun onLost(n: Network) = rafraichir()
        override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) = rafraichir()
    }

    // Un écouteur neuf à chaque démarrage : réutiliser l'ancien après une pause échoue en silence.
    private fun nouvelEcouteur() = object : TelephonyCallback(),
        TelephonyCallback.SignalStrengthsListener, TelephonyCallback.DisplayInfoListener {
        override fun onSignalStrengthsChanged(s: SignalStrength) {
            signal = s.level
            // Pas encore de type (démarrage sur Wi-Fi) : on le déduit de la mesure du signal elle-même.
            if (reseau.isEmpty()) reseau = typeDuSignal(s)
            rafraichir()
        }
        override fun onDisplayInfoChanged(d: TelephonyDisplayInfo) {
            // Android annonce parfois "inconnu" un instant (sur Wi-Fi surtout) : tant qu'il y a du signal,
            // on garde le dernier type connu plutôt que de faire disparaître "4G".
            val n = nomReseau(d)
            if (n.isNotEmpty() || signal == 0) reseau = n
            rafraichir()
        }
    }
    private var rappelTel: TelephonyCallback? = null
    private var actif = false

    // Le Bluetooth ne prévient pas sans autorisation : on regarde toutes les 3 s tant que l'écran est là.
    private val sondage = object : Runnable {
        override fun run() { rafraichir(); main.postDelayed(this, 3000) }
    }

    fun demarrer() {
        if (actif) return
        actif = true
        val tout = NetworkRequest.Builder()
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) // inclure le VPN
            .build()
        runCatching { cm.registerNetworkCallback(tout, rappelReseau) }
        tm.signalStrength?.let { ss -> signal = ss.level; if (reseau.isEmpty()) reseau = runCatching { typeDuSignal(ss) }.getOrDefault("") }
        val r = nouvelEcouteur()
        rappelTel = r
        runCatching { tm.registerTelephonyCallback(ctx.mainExecutor, r) }
            .onFailure { android.util.Log.w("sakixi", "écoute téléphonie refusée", it) }
        main.post(sondage)
    }

    fun arreter() {
        if (!actif) return
        actif = false
        runCatching { cm.unregisterNetworkCallback(rappelReseau) }
        rappelTel?.let { r -> runCatching { tm.unregisterTelephonyCallback(r) } }
        rappelTel = null
        main.removeCallbacks(sondage)
    }

    /** Type de réseau d'après la mesure du signal (sans autorisation) : la mesure la plus "haute" présente. */
    private fun typeDuSignal(s: SignalStrength): String {
        val l = s.cellSignalStrengths
        return when {
            l.any { it is android.telephony.CellSignalStrengthNr } -> "5G"
            l.any { it is android.telephony.CellSignalStrengthLte } -> "4G"
            l.any { it is android.telephony.CellSignalStrengthWcdma || it is android.telephony.CellSignalStrengthTdscdma } -> "3G"
            l.any { it is android.telephony.CellSignalStrengthGsm } -> "2G"
            else -> ""
        }
    }

    private fun nomReseau(d: TelephonyDisplayInfo): String = when (d.overrideNetworkType) {
        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA,
        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED -> "5G"
        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA,
        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_ADVANCED_PRO -> "4G+"
        else -> when (d.networkType) {
            TelephonyManager.NETWORK_TYPE_NR -> "5G"
            TelephonyManager.NETWORK_TYPE_LTE -> "4G"
            TelephonyManager.NETWORK_TYPE_HSPAP, TelephonyManager.NETWORK_TYPE_HSPA,
            TelephonyManager.NETWORK_TYPE_HSDPA, TelephonyManager.NETWORK_TYPE_HSUPA,
            TelephonyManager.NETWORK_TYPE_UMTS -> "3G"
            TelephonyManager.NETWORK_TYPE_EDGE, TelephonyManager.NETWORK_TYPE_GPRS -> "2G"
            else -> ""
        }
    }

    private fun estTailscale(n: Network): Boolean {
        val lp = cm.getLinkProperties(n) ?: return false
        return lp.linkAddresses.any { la ->
            when (val a = la.address) {
                is Inet4Address -> a.address[0].toInt() and 0xFF == 100 &&
                    (a.address[1].toInt() and 0xFF) in 64..127
                is Inet6Address -> a.address.take(6).map { it.toInt() and 0xFF } ==
                    listOf(0xfd, 0x7a, 0x11, 0x5c, 0xa1, 0xe0)
                else -> false
            }
        }
    }

    private fun lireBluetooth(): Int {
        val a = bt ?: return 0
        if (!a.isEnabled) return 0
        if (ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return 1
        val connecte = runCatching {
            listOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET, BluetoothProfile.LE_AUDIO, BluetoothProfile.HEARING_AID)
                .any { a.getProfileConnectionState(it) == BluetoothProfile.STATE_CONNECTED }
        }.getOrDefault(false)
        return if (connecte) 2 else 1
    }

    @Suppress("DEPRECATION") // allNetworks : simple et suffisant ici
    fun rafraichir() {
        var vpn = false; var ts = false; var wifiCo = false; var mobile = false
        for (n in cm.allNetworks) {
            val c = cm.getNetworkCapabilities(n) ?: continue
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) { vpn = true; if (estTailscale(n)) ts = true }
            else if (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) wifiCo = true
            else if (c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) mobile = true
        }
        val e = Etat(
            tailscale = ts, vpn = vpn, bluetooth = lireBluetooth(),
            reseau = reseau, donneesMobiles = mobile, signal = signal,
            wifi = if (wifiCo) 2 else if (wm?.isWifiEnabled == true) 1 else 0,
        )
        if (e != dernier) { dernier = e; main.post { changement(e) } }
    }
}
