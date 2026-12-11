package app.sakixi

import android.view.MotionEvent
import kotlin.math.abs

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(app.sakixi.TexteSysteme.contexte(base))


    private lateinit var mono: Typeface
    private lateinit var accueil: Accueil
    private lateinit var recherche: LinearLayout
    private lateinit var champ: EditText
    private lateinit var resultats: LinearLayout
    private val horloge = Handler(Looper.getMainLooper())
    private lateinit var lecteur: LecteurEtat
    private lateinit var pouvoirs: Pouvoirs

    private lateinit var carnet: Carnet
    private lateinit var edition: LinearLayout
    private lateinit var titreEdition: TextView
    private lateinit var voisins: TextView
    private lateinit var champNom: EditText
    private lateinit var boutonRetirer: TextView
    private var enEdition = -1          // index de l'entrée éditée
    private var retraitArme = false
    private var saisieNumero = false    // le champ sert à taper un numéro (sinon : un nom)
    private var saisieDossier = false   // le champ sert à taper le nom du dossier où ranger l'entrée
    private lateinit var boutonDossier: TextView
    private lateinit var blocActions: LinearLayout     // RENOMMER … RETIRER
    private lateinit var boutonFini: TextView   // caché pendant le choix du dossier (ANNULER y suffit)
    private lateinit var defileDossiers: android.widget.ScrollView
    private lateinit var blocDossiers: LinearLayout    // le choix du dossier (liste des existants + nouveau)
    private lateinit var boutonsOrdre: List<TextView>
    /** Dernière place possible pour l'entrée éditée : dans la liste principale, les dossiers restent en dessous. */
    /** Paquets qu'on peut ouvrir, relus à chaque retour sur l'accueil. Renvoie true s'ils ont changé. */
    private var applisLa: Set<String> = emptySet()
    private fun relireApplisLa(): Boolean {
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val n = packageManager.queryIntentActivities(q, 0).map { it.activityInfo.packageName }.toSet()
        if (n == applisLa) return false
        applisLa = n; return true
    }
    private val dernierePlace get() = if (accueil.dossier == null) liste.count { !it.estDossier } - 1 else liste.size - 1     // RETIRER demande un 2e toucher
    private var modeAjout = false
    private var clavierVu = false       // le clavier était ouvert pendant la recherche       // la recherche sert à choisir une appli à ajouter

    private lateinit var reglages: Reglages
    private lateinit var panneau: Panneau
    private lateinit var options: Options

    // Tant que le panneau est ouvert, on le redessine régulièrement pour suivre les vrais états.
    private val suiviPanneau = object : Runnable {
        override fun run() { panneau.invalidate(); horloge.postDelayed(this, 700) }
    }

    // ---------------- Transitions (panneau, édition) ----------------
    // Entrée : fondu + léger zoom depuis l'élément touché. Sortie : plus rapide. Durées sous 250 ms.
    private fun apparaitre(v: View, px: Float, py: Float, echelle: Float, duree: Long) {
        v.animate().cancel()
        v.pivotX = px; v.pivotY = py
        v.alpha = 0f; v.scaleX = echelle; v.scaleY = echelle
        v.visibility = View.VISIBLE
        v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(duree).setInterpolator(COURBE)
            .setUpdateListener { flouter(v.alpha) }.withEndAction { flouter(0f) }.start()
    }
    private fun disparaitre(v: View, echelle: Float, duree: Long) {
        if (v.visibility != View.VISIBLE) return
        v.animate().cancel()
        v.animate().alpha(0f).scaleX(echelle).scaleY(echelle).setDuration(duree).setInterpolator(COURBE)
            .setUpdateListener { flouter(v.alpha) }
            .withEndAction { flouter(0f); v.visibility = View.GONE; v.alpha = 1f; v.scaleX = 1f; v.scaleY = 1f }.start()
    }
    private fun d(v: Float) = v * resources.displayMetrics.density

    /**
     * Pendant une transition, l'accueil se floute au rythme de l'écran qui arrive (comme le Centre de
     * contrôle d'iOS) : on ne voit jamais deux textes lisibles superposés. Flou retiré dès que c'est fini
     * (l'écran du dessus est opaque, inutile de faire travailler la carte graphique).
     */
    private fun flouter(a: Float) {
        val r = a * d(16f)
        accueil.setRenderEffect(if (a <= 0.01f || a >= 0.999f) null
            else android.graphics.RenderEffect.createBlurEffect(r, r, android.graphics.Shader.TileMode.CLAMP))
    }

    private fun ouvrirPanneau() {
        // Une seule fois, à la première ouverture du panneau : « appareils à proximité », pour voir si un appareil Bluetooth est connecté.
        if (!accorde(android.Manifest.permission.BLUETOOTH_CONNECT) && !getSharedPreferences("sakixi", MODE_PRIVATE).getBoolean("bt_demande", false)) {
            getSharedPreferences("sakixi", MODE_PRIVATE).edit().putBoolean("bt_demande", true).apply()
            requestPermissions(arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT), 1)
        }
        // Shizuku lancé mais pas encore autorisé : on demande (fenêtre de Shizuku).
        if (pouvoirs.shizukuTourne && !pouvoirs.autorise) pouvoirs.demanderAutorisation { panneau.invalidate() }
        reglages.rafraichirLuminosite { panneau.invalidate() }
        panneau.relire()   // une appli installée ou retirée depuis (Shazam) : les cases suivent
        // Le panneau se déploie depuis la grille d'état (en haut à droite), là où on a touché.
        apparaitre(panneau, accueil.width - d(88f), d(92f), 0.92f, 220)
        horloge.removeCallbacks(suiviPanneau); horloge.post(suiviPanneau)
    }

    private fun fermerPanneau() {
        if (panneau.modifier) panneau.finirModif()   // fermé en plein MODIFIER : on garde ce qui a été fait
        panneau.pivotX = accueil.width - d(88f); panneau.pivotY = d(92f)
        disparaitre(panneau, 0.95f, 150)
        horloge.removeCallbacks(suiviPanneau)
    }

    private fun basculer(t: Tuile) {
        if (t == Tuile.SHAZAM) { ecouterShazam(); return }
        if (t == Tuile.CALCULATRICE || t == Tuile.MINUTEUR) { ouvrirOutil(t); return }
        if (!reglages.basculer(t)) {
            // Pas de Shizuku : on ouvre le volet ou le réglage officiel d'Android.
            runCatching { startActivity(reglages.pageOfficielle(t, secours = true)) }
        }
        panneau.invalidate()
    }

    /** Cases outils : la calculatrice du téléphone, ou le minuteur de l'horloge d'Android. */
    private fun ouvrirOutil(t: Tuile) {
        if (t == Tuile.CALCULATRICE) {
            // La calculatrice déclarée comme telle ; à défaut, une appli dont le paquet contient « calc ».
            val paquet = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR), 0)
                .firstOrNull()?.activityInfo?.packageName ?: applis.firstOrNull { "calc" in it.paquet }?.paquet
            if (paquet != null) lancer(paquet) else manque(getString(R.string.m_pas_calc))
            return
        }
        ouvrirOu(Intent(android.provider.AlarmClock.ACTION_SET_TIMER).putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, false),
            getString(R.string.m_pas_minuteur))
    }

    // Principe : le moins de dépendances. On demande à Android « une horloge », « un agenda »,
    // et c'est l'appli choisie par la personne qui répond. Si personne ne répond : on le dit, jamais d'échec muet.
    private fun ouvrirOu(i: Intent, siRien: String) {
        runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { manque(siRien) }
    }
    private fun manque(texte: String) = android.widget.Toast.makeText(this, texte, android.widget.Toast.LENGTH_SHORT).show()

    /** Tuile SHAZAM : Shazam s'ouvre et écoute tout de suite. Sinon, on ouvre Shazam tout court. */
    private fun ecouterShazam() {
        val ecoute = Intent("com.shazam.android.intent.actions.START_TAGGING")
            .setPackage("com.shazam.android").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(ecoute) }.onFailure { lancer("com.shazam.android") }
    }

    /** Une appli lançable du téléphone, pour la recherche. */
    private class Appli(val nom: String, val paquet: String, val cle: String)
    private var applis: List<Appli> = emptyList()
    private var trouvees: List<Appli> = emptyList()

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(etat: Bundle?) {
        super.onCreate(etat)
        mono = Typeface.createFromAsset(assets, "mono.ttf")
        val monoLeger = Typeface.createFromAsset(assets, "mono-light.ttf")

        carnet = Carnet(this)
        relireApplisLa()
        accueil = Accueil(
            this, carnet.liste, mono, monoLeger,
            presente = { it.estDossier || it.paquet in applisLa },
            lancer = { lancer(it.paquet) },
            ouvrirRecherche = { ouvrirRecherche() },
            ouvrirTailscale = { lancer("com.tailscale.ipn") },
            shizukuTourne = { ::pouvoirs.isInitialized && pouvoirs.shizukuTourne },
            ouvrirShizuku = { lancer("moe.shizuku.privileged.api") },
            toucherGrille = { ouvrirPanneau() },
            ouvrirMeteo = { lancer("org.breezyweather") },
            editer = { ouvrirEdition(it) },
            ajouter = { ouvrirRecherche(ajout = true) },
        )
        pouvoirs = Pouvoirs(this)
        accueil.surLecture = { when (it) { 0 -> Notifs.lectureOuPause(); 1 -> Notifs.suivant(); else -> Notifs.lecture?.let { l -> lancer(l.paquet) } } }
        accueil.ouvrirHorloge = {
            ouvrirOu(Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS), getString(R.string.m_pas_horloge))
        }
        accueil.ouvrirAgenda = {
            val maintenant = android.net.Uri.parse("content://com.android.calendar/time/" + System.currentTimeMillis())
            // Les applis qui se déclarent « agenda » (une demande « voir une date » attirait aussi des lecteurs de fichiers).
            val agenda = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)
            if (agenda.resolveActivity(packageManager) != null) ouvrirOu(agenda, "")
            else ouvrirOu(Intent(Intent.ACTION_VIEW, maintenant), getString(R.string.m_pas_agenda))
        }
        accueil.ouvrirRendezVous = { r ->
            val vue = android.content.Intent(android.content.Intent.ACTION_VIEW,
                android.content.ContentUris.withAppendedId(android.provider.CalendarContract.Events.CONTENT_URI, r.id))
                .putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, r.debut)
                .putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, r.fin)
            ouvrirOu(vue, getString(R.string.m_pas_agenda))
        }
        Notifs.surChangement = { accueil.badges = Notifs.badges; accueil.lecture = if (Choix.lecteur(this)) Notifs.lecture else null }
        // Shizuku qui démarre ou s'arrête : l'alerte de relance apparaît ou disparaît aussitôt.
        rikka.shizuku.Shizuku.addBinderReceivedListenerSticky { accueil.post { accueil.invalidate(); panneau.invalidate() } }
        rikka.shizuku.Shizuku.addBinderDeadListener { accueil.post { accueil.invalidate(); panneau.invalidate() } }
        reglages = Reglages(this, pouvoirs)
        panneau = Panneau(
            this, reglages, mono,
            // Shizuku pas installé : aucune alerte (même règle que Shazam et Breezy : absent = invisible).
            shizukuOk = { pouvoirs.autorise || !accueil.shizukuLa },
            basculer = { t -> basculer(t) },
            ouvrirReglage = { t ->
                if (t == Tuile.SHAZAM) lancer("com.shazam.android")   // appui long : Shazam, sans écouter
                else if (t == Tuile.CALCULATRICE || t == Tuile.MINUTEUR) ouvrirOutil(t)
                else runCatching { startActivity(reglages.pageOfficielle(t, secours = false)) }
            },
            ouvrirShizuku = { lancer("moe.shizuku.privileged.api") },
            fermer = { fermerPanneau() },
        ).apply { visibility = View.GONE }
        lecteur = LecteurEtat(this) { accueil.etat = it }

        val racine = FrameLayout(this)
        racine.addView(accueil)
        racine.addView(construireRecherche())
        racine.addView(construireEdition())
        racine.addView(panneau)
        options = Options(this, mono, monoLeger, fermerDemande = { options.fermer() }, change = { appliquerChoix() })
        racine.addView(options)
        masquerLeCouvert(racine, listOf(recherche, edition, panneau, options))   // lecteur d'écran : rien sous la couche du dessus
        accueil.ouvrirOptions = { if (recherche.visibility != View.VISIBLE && edition.visibility != View.VISIBLE) options.ouvrir() }
        panneau.ouvrirOptions = { fermerPanneau(); options.ouvrir() }
        setContentView(racine)
        accueil.surInvite = { quoi -> if (quoi == 0) demanderAcces(PERM_METEO, 2) else demanderAcces(PERM_AGENDA, 3) }
        bienvenue(racine)
        appliquerChoix()

        // Pas de barre d'état Android sur l'accueil. Un glissé du haut la fait revenir un instant.
        window.insetsController?.let {
            it.hide(WindowInsets.Type.statusBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        // Retour : ferme la recherche ; sur l'accueil, ne fait rien.
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { retour() }
    }

    /** Geste "accueil" alors qu'on est déjà sur SAKIΞ : retour à l'état de départ (sans toucher à une édition en cours). */
    override fun onNewIntent(i: android.content.Intent) {
        super.onNewIntent(i)
        if (i.hasCategory(android.content.Intent.CATEGORY_HOME)) {
            if (panneau.visibility == View.VISIBLE) fermerPanneau()
            if (options.ouvert) options.fermer()
            if (recherche.visibility == View.VISIBLE) fermerRecherche()
            if (edition.visibility != View.VISIBLE) accueil.fermerDossier()
        }
    }

    /** Le "Retour" de SAKIΞ : ferme ce qui est ouvert, dans l'ordre. Sur l'accueil, ne fait rien. */
    private fun retour() {
        if (panneau.visibility == View.VISIBLE && panneau.modifier) panneau.finirModif()   // Retour : sortir de MODIFIER d'abord
        else if (panneau.visibility == View.VISIBLE) fermerPanneau()
        else if (options.ouvert) options.fermer()
        else if (edition.visibility == View.VISIBLE && choixDossierOuvert) fermerChoixDossier()
        else if (edition.visibility == View.VISIBLE) fermerEdition()
        else if (recherche.visibility == View.VISIBLE) fermerRecherche()
        else if (accueil.dossier != null) accueil.fermerDossier()
    }

    // ---------------- Navigation par boutons : SAKIΞ apporte son propre geste Retour ----------------
    // SAKIΞ se pilote aux gestes, pas aux boutons. Si Android est réglé sur
    // les boutons, SAKIΞ masque la barre de boutons sur son écran (un glissé du bas la fait revenir un
    // instant) et offre le même geste que celui d'Android : du bord gauche ou droit vers le milieu = Retour.
    // En mode gestes d'Android, rien de tout ça : c'est Android qui gère.
    private var boutons = false
    private var bordDepart = 0     // -1 = bord gauche, +1 = bord droit, 0 = pas un geste de bord
    private var bordX = 0f; private var bordY = 0f

    private fun lireModeNavigation() {
        // 0 = trois boutons, 1 = deux boutons, 2 = gestes (réglage système, lisible par toute appli).
        boutons = runCatching { android.provider.Settings.Secure.getInt(contentResolver, "navigation_mode") != 2 }.getOrDefault(false)
        window.insetsController?.let {
            if (boutons) it.hide(WindowInsets.Type.navigationBars()) else it.show(WindowInsets.Type.navigationBars())
        }
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (!boutons) return super.dispatchTouchEvent(e)
        val largeurBord = d(22f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                bordDepart = when { e.x < largeurBord -> -1; e.x > window.decorView.width - largeurBord -> 1; else -> 0 }
                bordX = e.x; bordY = e.y
            }
            MotionEvent.ACTION_MOVE -> if (bordDepart != 0) {
                val versLeMilieu = (e.x - bordX) * -bordDepart   // positif = on s'éloigne du bord
                if (versLeMilieu > d(64f) && versLeMilieu > abs(e.y - bordY) * 1.5f) {
                    bordDepart = 0
                    // Le geste est pour nous : on annule ce qu'il faisait dans l'écran en dessous.
                    val annule = MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }
                    super.dispatchTouchEvent(annule); annule.recycle()
                    window.decorView.performHapticFeedback(android.view.HapticFeedbackConstants.SEGMENT_TICK)
                    retour()
                    ignorerJusquAuLever = true
                    return true
                }
            }
        }
        if (ignorerJusquAuLever) {
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) ignorerJusquAuLever = false
            return true
        }
        return super.dispatchTouchEvent(e)
    }
    private var ignorerJusquAuLever = false

    override fun onResume() {
        super.onResume()
        fermerRecherche()
        vibrations(window.decorView, Choix.vibrations(this))
        if (rouvrirRecherche) { rouvrirRecherche = false; horloge.post { ouvrirRecherche() } }
        lireModeNavigation()   // le réglage a pu changer pendant qu'on était ailleurs
        // Retour d'une appli : on revient à la liste principale, pas au dossier.
        if (edition.visibility != View.VISIBLE) accueil.fermerDossier(anime = false)   // retour d'une appli : pas de glissé
        // Liste envoyée depuis le PC pendant qu'on était ailleurs ?
        val applisChangees = relireApplisLa()
        if (carnet.relireSiChange()) { fermerEdition(); accueil.listeChangee(0) }   // nouvelle liste : tambour et liste recalés en haut
        else if (applisChangees) { fermerEdition(); accueil.listeChangee() }   // appli installée ou retirée : la liste suit
        // Aide-mémoire pour le PC (applis.txt), mis à jour en tâche de fond.
        Thread {
            val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val l = packageManager.queryIntentActivities(q, 0)
                .filter { it.activityInfo.packageName != packageName }
                .map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }
                .distinctBy { it.second }.sortedBy { sansAccents(it.first) }
            carnet.ecrireApplis(l)
        }.start()
        tic()
        lecteur.demarrer()
        horloge.removeCallbacks(meteoR); horloge.post(meteoR)
        horloge.removeCallbacks(agendaR); horloge.post(agendaR)
        Notifs.demarrer(this)
        accueil.badges = Notifs.badges; accueil.lecture = if (Choix.lecteur(this)) Notifs.lecture else null
        // Breezy installé ou retiré pendant l'absence : la ligne météo apparaît ou disparaît, le reste suit.
        if (!Choix.meteoVisible(this)) accueil.meteo = null
        accueil.choixHaut(Choix.meteoVisible(this), Choix.agenda(this), Choix.lecteur(this))
        majInvites()
        accueil.tailscaleLa = packageManager.getLaunchIntentForPackage("com.tailscale.ipn") != null
        accueil.shizukuLa = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api") != null
        // Shizuku relancé depuis la dernière fois : on lui redemande l'accès (il ne le renvoie pas de lui-même).
        if (!pouvoirs.shizukuTourne) runCatching { rikka.shizuku.ShizukuProvider.requestBinderForNonProviderProcess(this) }
        if (panneau.visibility == View.VISIBLE) { horloge.removeCallbacks(suiviPanneau); horloge.post(suiviPanneau) }
    }

    // Aucune demande d'autorisation au démarrage : un seul écran de bienvenue tant que Saki
    // n'est pas l'écran d'accueil, puis chaque accès est demandé au moment où on touche ce qui en a besoin.
    private val PERM_METEO = "org.breezyweather.READ_PROVIDER"
    private val PERM_AGENDA = android.Manifest.permission.READ_CALENDAR
    private fun accorde(p: String) = checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Les invitations « Afficher la météo / le prochain rendez-vous » tant que l'accès manque. */
    private fun majInvites() {
        accueil.inviteMeteo = if (Choix.meteoVisible(this) && !accorde(PERM_METEO)) getString(R.string.ac_inv_meteo) else null
        accueil.inviteAgenda = if (Choix.agenda(this) && !accorde(PERM_AGENDA)) getString(R.string.ac_inv_agenda) else null
        accueil.invalidate()
    }

    /** Demande l'accès ; s'il a été refusé pour de bon, Android ne repose plus la question : on ouvre la fiche de Saki. */
    private fun demanderAcces(p: String, code: Int) {
        if (getSharedPreferences("sakixi", MODE_PRIVATE).getBoolean("refus_$p", false))
            runCatching { startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", packageName, null))) }
        else requestPermissions(arrayOf(p), code)
    }

    /** Écran de bienvenue : une phrase et un bouton, montré une seule fois, et seulement si Saki n'est pas l'accueil. */
    private fun bienvenue(racine: FrameLayout) {
        val prefs = getSharedPreferences("sakixi", MODE_PRIVATE)
        val roles = getSystemService(android.app.role.RoleManager::class.java)
        if (prefs.getBoolean("bienvenue_vue", false) || roles == null || roles.isRoleHeld(android.app.role.RoleManager.ROLE_HOME)) return
        prefs.edit().putBoolean("bienvenue_vue", true).apply()
        val dp = { v: Float -> d(v).toInt() }
        val monoLeger = Typeface.createFromAsset(assets, "mono-light.ttf")
        lateinit var ecran: LinearLayout
        val lien = { t: String, couleur: Int, faire: () -> Unit -> TextView(this).apply {
            text = t; typeface = mono; textSize = 12f; letterSpacing = 0.12f; setTextColor(couleur)
            setPadding(0, dp(14f), 0, dp(14f))
            setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.SEGMENT_TICK); faire() }
        } }
        ecran = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Couleurs.FOND); isClickable = true
            setPadding(dp(28f), dp(72f), dp(28f), dp(48f))
            addView(TextView(this@MainActivity).apply { text = getString(R.string.bv_titre); typeface = mono; textSize = 15f; letterSpacing = 0.08f; setTextColor(Couleurs.BLANC) })
            addView(View(this@MainActivity).apply { setBackgroundColor(Couleurs.LAQUE) }, LinearLayout.LayoutParams(dp(28f), dp(2f)).apply { topMargin = dp(2f) })
            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.bv_texte); typeface = monoLeger; textSize = 18f; setTextColor(Couleurs.BLANC)
                setLineSpacing(0f, 1.3f); setPadding(0, dp(32f), 0, dp(24f))
            })
            addView(lien(getString(R.string.bv_definir), Couleurs.SELECTION) {
                // « ForResult » obligatoire : sans lui, Android ne sait pas qui demande et refuse en silence.
                @Suppress("DEPRECATION") runCatching { startActivityForResult(roles.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME), 5) }
                (ecran.parent as? FrameLayout)?.removeView(ecran)
            })
            addView(lien(getString(R.string.bv_plus_tard), Couleurs.GRIS) { (ecran.parent as? FrameLayout)?.removeView(ecran) })
        }
        racine.addView(ecran)
    }

    override fun onPause() {
        super.onPause()
        horloge.removeCallbacksAndMessages(null)
        lecteur.arreter()
        Notifs.arreter()
    }

    private val ticR = Runnable { tic() }

    /** Météo : relue au retour sur l'accueil, puis toutes les 10 minutes (Breezy se met à jour de lui-même). */
    /** Prochain rendez-vous : relu au retour sur l'accueil, puis chaque minute (un rendez-vous qui commence ou finit). */
    private val agendaR: Runnable = object : Runnable {
        override fun run() {
            if (Choix.agenda(this@MainActivity) && checkSelfPermission(android.Manifest.permission.READ_CALENDAR) == android.content.pm.PackageManager.PERMISSION_GRANTED)
                Thread { val r = LecteurAgenda.lire(this@MainActivity); accueil.post { if (Choix.agenda(this@MainActivity)) { accueil.rendezVous = r; accueil.invalidate() } } }.start()
            horloge.postDelayed(this, 60_000L)
        }
    }

    private val meteoR: Runnable = object : Runnable {
        override fun run() {
            if (Choix.meteoVisible(this@MainActivity) && checkSelfPermission("org.breezyweather.READ_PROVIDER") == android.content.pm.PackageManager.PERMISSION_GRANTED)
                Thread { val m = LecteurMeteo.lire(this@MainActivity); accueil.post { if (Choix.meteoVisible(this@MainActivity)) { accueil.meteo = m; accueil.invalidate() } } }.start()
            horloge.postDelayed(this, 10 * 60_000L)
        }
    }

    /** Options changées (ou au démarrage) : tout s'applique aussitôt. */
    private fun appliquerChoix() {
        tic()
        if (!Choix.meteoVisible(this)) accueil.meteo = null
        else if (checkSelfPermission("org.breezyweather.READ_PROVIDER") == android.content.pm.PackageManager.PERMISSION_GRANTED)
            Thread { val m = LecteurMeteo.lire(this); accueil.post { if (Choix.meteoVisible(this@MainActivity)) { accueil.meteo = m; accueil.invalidate() } } }.start()
        if (!Choix.agenda(this)) accueil.rendezVous = null
        else if (checkSelfPermission(android.Manifest.permission.READ_CALENDAR) == android.content.pm.PackageManager.PERMISSION_GRANTED)
            Thread { val r = LecteurAgenda.lire(this); accueil.post { if (Choix.agenda(this@MainActivity)) { accueil.rendezVous = r; accueil.invalidate() } } }.start()
        accueil.lecture = if (Choix.lecteur(this)) Notifs.lecture else null
        accueil.choixHaut(Choix.meteoVisible(this), Choix.agenda(this), Choix.lecteur(this))
        majInvites()
        vibrations(window.decorView, Choix.vibrations(this))
        accueil.invalidate()
    }

    /** Coupe ou rend le « tic » sous le doigt, sur toutes les vues de Saki. */
    private fun vibrations(v: View, oui: Boolean) {
        v.isHapticFeedbackEnabled = oui
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) vibrations(v.getChildAt(i), oui)
    }

    /** Met l'heure à jour, puis se rappelle pile à la minute suivante. */
    private fun tic() {
        val maintenant = Date()
        accueil.heure = SimpleDateFormat(if (Choix.heure12(this)) "h:mm" else "HH:mm", Locale.FRENCH).format(maintenant)
        if (::panneau.isInitialized) panneau.heure = accueil.heure
        val langue = resources.configuration.locales[0]
        accueil.date = SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(langue, "EEEEdMMMM"), langue).format(maintenant).uppercase(langue)
        horloge.removeCallbacks(ticR) // n'annule que l'horloge, pas le suivi du panneau
        horloge.postDelayed(ticR, 60_000 - System.currentTimeMillis() % 60_000 + 50)
    }

    private fun lancer(paquet: String) {
        val i = packageManager.getLaunchIntentForPackage(paquet) ?: return
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(i)
    }

    // ---------------- Recherche ----------------

    private fun construireRecherche(): View {
        recherche = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Couleurs.FOND)
            visibility = View.GONE
            isClickable = true // ne laisse pas passer les touchers vers l'accueil
            setPadding(dp(28f), dp(72f), dp(28f), 0)
            // Le clavier réduit la zone de résultats au lieu de la recouvrir.
            setOnApplyWindowInsetsListener { v, ins ->
                val bas = ins.getInsets(WindowInsets.Type.ime() or WindowInsets.Type.navigationBars()).bottom
                v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, bas)
                // Un seul geste Retour : Android l'utilise d'abord pour fermer le clavier ;
                // quand le clavier se ferme pendant la recherche, on ferme la recherche avec lui.
                val clavier = ins.isVisible(WindowInsets.Type.ime())
                if (clavierVu && !clavier && visibility == View.VISIBLE) post { fermerRecherche() }
                clavierVu = clavier
                ins
            }
        }

        val ligneChamp = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        ligneChamp.addView(TextView(this).apply {
            text = "›"; typeface = mono; textSize = 22f; setTextColor(Couleurs.SELECTION)
            setPadding(0, 0, dp(12f), 0)
        })
        champ = EditText(this).apply {
            typeface = mono; textSize = 20f; letterSpacing = 0.06f
            setTextColor(Couleurs.BLANC); setHintTextColor(Couleurs.DISCRET); hint = getString(R.string.m_recherche)
            background = null; setPadding(0, dp(10f), 0, dp(10f))
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            textCursorDrawable = GradientDrawable().apply { setColor(Couleurs.SELECTION); setSize(dp(2f), dp(24f)) }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = filtrer(s.toString())
            })
            // La touche d'action du clavier : copie le résultat du calcul s'il y en a un, sinon lance le premier résultat.
            setOnEditorActionListener { _, _, _ ->
                val r = if (modeAjout) null else Calcul.evaluer(text.toString())
                if (r != null) copier(r) else trouvees.firstOrNull()?.let { choisir(it) }
                true
            }
        }
        ligneChamp.addView(champ, LinearLayout.LayoutParams(0, -2, 1f))
        recherche.addView(ligneChamp)

        recherche.addView(View(this).apply { setBackgroundColor(Couleurs.LAQUE) },
            LinearLayout.LayoutParams(-1, dp(1f)).apply { bottomMargin = dp(8f) })

        resultats = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        recherche.addView(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(resultats)
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        return recherche
    }

    private fun sansAccents(s: String) =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase(Locale.ROOT)

    private fun chargerApplis() {
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        applis = packageManager.queryIntentActivities(q, 0)
            .filter { it.activityInfo.packageName != packageName }
            .map { val n = it.loadLabel(packageManager).toString(); Appli(n, it.activityInfo.packageName, sansAccents(n)) }
            .distinctBy { it.paquet }
            .sortedBy { it.cle }
        carnet.ecrireApplis(applis.map { it.nom to it.paquet })
    }

    /** Résultat touché : on l'ouvre, ou (mode ajout) on l'ajoute en bas de la liste. */
    private fun choisir(a: Appli) {
        if (!modeAjout) { lancer(a.paquet); return }
        val neuve = Entree(a.nom.uppercase(Locale.FRENCH), a.paquet)
        liste += neuve   // dans le dossier ouvert, s'il y en a un
        carnet.enregistrer()   // range les dossiers après les entrées : la nouvelle n'est donc pas forcément la dernière
        fermerRecherche()
        accueil.signaler(liste.indexOf(neuve).coerceAtLeast(0))
    }

    /** La liste affichée : principale, ou contenu du dossier ouvert. */
    private val liste get() = accueil.entrees

    // ---- Recherche maligne : calcul en tête, applis, puis contacts (qui s'ouvrent dans SAKIΞ Téléphone).
    private fun copier(r: String) {
        val presse = getSystemService(android.content.ClipboardManager::class.java)
        presse.setPrimaryClip(android.content.ClipData.newPlainText("calcul", r.replace('\u202F', ' ').replace('\u00A0', ' ')))
        champ.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
    }

    // Contacts : la recherche du lanceur les trouve, mais ils vivent dans SAKIΞ Téléphone :
    // toucher un contact ouvre sa fiche là-bas. Rien n'est appelé d'ici.
    private class Contact(val nom: String, val id: Long)
    private val TEL = "app.sakixi.telephone"
    private fun aLeTelephone() = packageManager.getLaunchIntentForPackage(TEL) != null

    private fun contacts(t: String): List<Contact> {
        if (t.length < 2 || !aLeTelephone() ||
            checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return emptyList()
        val C = android.provider.ContactsContract.Contacts.CONTENT_FILTER_URI
        val res = ArrayList<Contact>()
        runCatching {
            contentResolver.query(android.net.Uri.withAppendedPath(C, android.net.Uri.encode(t)),
                arrayOf(android.provider.ContactsContract.Contacts._ID, android.provider.ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
                "${android.provider.ContactsContract.Contacts.HAS_PHONE_NUMBER} = 1", null, null)?.use { c ->
                while (c.moveToNext() && res.size < 4) {
                    val nom = c.getString(1) ?: continue
                    if (res.any { it.nom.equals(nom, true) }) continue
                    res += Contact(nom, c.getLong(0))
                }
            }
        }
        return res
    }

    private fun ouvrirContact(id: Long) {
        runCatching {
            startActivity(Intent().setClassName(TEL, "$TEL.TelephoneActivity").putExtra("contact", id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun etiquette(t: String) = TextView(this).apply {
        text = t; typeface = mono; textSize = 12f; letterSpacing = 0.12f; setTextColor(Couleurs.GRIS)
        setPadding(0, dp(14f), 0, dp(4f))
    }

    private fun filtrer(texte: String) {
        val t = sansAccents(texte.trim())
        // En mode ajout, on ne propose pas ce qui est déjà dans la liste.
        val deja = if (modeAjout) carnet.tousLesPaquets() else emptySet()
        val base = if (modeAjout) applis.filter { it.paquet !in deja } else applis
        trouvees = if (t.isEmpty()) base else
            base.filter { it.cle.contains(t) }.sortedBy { if (it.cle.startsWith(t)) 0 else 1 }
        resultats.removeAllViews()
        // Calcul : "= 48" en tête ; toucher (ou la touche d'action) copie le résultat.
        val calcul = if (modeAjout) null else Calcul.evaluer(texte)
        if (calcul != null) {
            trouvees = emptyList()   // un calcul n'est pas un nom d'appli
            resultats.addView(TextView(this).apply {
                text = "= $calcul"; typeface = mono; textSize = 26f; letterSpacing = 0.04f
                setTextColor(Couleurs.BLANC); gravity = Gravity.CENTER_VERTICAL
                setOnClickListener { copier(calcul) }
            }, LinearLayout.LayoutParams(-1, dp(64f)))
            resultats.addView(etiquette(getString(R.string.m_copier)))
            return
        }
        for ((i, a) in trouvees.withIndex()) {
            val num = "%02d".format(i + 1)
            val txt = SpannableString("$num  ${a.nom.uppercase(Locale.FRENCH)}")
            // Le premier résultat (celui que lance la touche d'action) est allumé.
            txt.setSpan(ForegroundColorSpan(if (i == 0) Couleurs.SELECTION else Couleurs.DISCRET),
                0, num.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            resultats.addView(TextView(this).apply {
                text = txt; typeface = mono; textSize = 18f; letterSpacing = 0.06f
                setTextColor(if (i == 0) Couleurs.BLANC else Couleurs.GRIS)
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(52f)
                background = android.graphics.drawable.StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_pressed),
                        android.graphics.drawable.ColorDrawable(Couleurs.SANG))
                }
                setOnClickListener { choisir(a) }
            }, LinearLayout.LayoutParams(-1, dp(52f)))
        }
        if (modeAjout) return
        // « options », « réglages », « paramètres », « saki »… : les OPTIONS de Saki.
        if (t.length >= 3 && listOf("options", "reglages", "parametres", "settings", "saki", "preferences").any { it.startsWith(t) }) {
            resultats.addView(etiquette("SAKI"))
            resultats.addView(TextView(this).apply {
                text = getString(R.string.m_options_saki); typeface = mono; textSize = 18f; letterSpacing = 0.06f
                setTextColor(if (trouvees.isEmpty()) Couleurs.BLANC else Couleurs.GRIS); gravity = Gravity.CENTER_VERTICAL
                background = android.graphics.drawable.StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_pressed), android.graphics.drawable.ColorDrawable(Couleurs.SANG))
                }
                setOnClickListener { fermerRecherche(); options.ouvrir() }
            }, LinearLayout.LayoutParams(-1, dp(52f)))
        }
        val gens = contacts(texte.trim())
        if (gens.isEmpty()) return
        resultats.addView(etiquette(getString(R.string.m_contacts)))
        for (g in gens) {
            resultats.addView(TextView(this).apply {
                text = g.nom.uppercase(Locale.FRENCH); typeface = mono; textSize = 18f; letterSpacing = 0.06f
                setTextColor(Couleurs.GRIS); isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
                background = android.graphics.drawable.StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_pressed), android.graphics.drawable.ColorDrawable(Couleurs.SANG))
                }
                setOnClickListener { ouvrirContact(g.id) }
            }, LinearLayout.LayoutParams(-1, dp(52f)))
        }
    }

    // Après la fenêtre d'autorisation des contacts (première recherche), la recherche s'ouvre comme prévu.
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, resultats: IntArray) {
        super.onRequestPermissionsResult(code, permissions, resultats)
        if (code == 4) rouvrirRecherche = true   // ouverte au retour (onResume referme d'abord tout)
        if (code == 2 || code == 3) {
            val p = permissions.firstOrNull() ?: return
            if (accorde(p)) appliquerChoix()     // la météo ou le rendez-vous s'affiche aussitôt
            else if (!shouldShowRequestPermissionRationale(p))   // « Ne plus demander » : la prochaine fois, la fiche de Saki
                getSharedPreferences("sakixi", MODE_PRIVATE).edit().putBoolean("refus_$p", true).apply()
        }
    }
    private var rouvrirRecherche = false

    private fun ouvrirRecherche(ajout: Boolean = false) {
        modeAjout = ajout
        if (!ajout && aLeTelephone() && checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
            !getSharedPreferences("sakixi", MODE_PRIVATE).getBoolean("contacts_demande_2", false)) {
            getSharedPreferences("sakixi", MODE_PRIVATE).edit().putBoolean("contacts_demande_2", true).apply()
            requestPermissions(arrayOf(android.Manifest.permission.READ_CONTACTS), 4)
            return
        }
        champ.hint = if (ajout) getString(R.string.ac_ajouter) else getString(R.string.m_recherche)
        chargerApplis() // à chaque fois : une appli installée entre-temps apparaît
        champ.setText("")
        filtrer("")
        recherche.visibility = View.VISIBLE
        champ.requestFocus()
        // Clavier ouvert tout de suite, curseur dans le champ.
        champ.post {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .showSoftInput(champ, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun fermerRecherche() {
        if (!::recherche.isInitialized || recherche.visibility != View.VISIBLE) return
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(champ.windowToken, 0)
        clavierVu = false
        champ.clearFocus()
        recherche.visibility = View.GONE
        modeAjout = false
    }

    // ---------------- Édition d'une entrée (appui long) ----------------

    private fun ligneAction(texte: String, couleur: Int, action: () -> Unit) = TextView(this).apply {
        text = texte; typeface = mono; textSize = 18f; letterSpacing = 0.06f
        setTextColor(couleur); gravity = Gravity.CENTER_VERTICAL
        background = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), android.graphics.drawable.ColorDrawable(Couleurs.SANG))
        }
        setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.SEGMENT_TICK); action() }
    }

    private fun construireEdition(): View {
        edition = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Couleurs.FOND)
            visibility = View.GONE
            isClickable = true
            setPadding(dp(28f), dp(72f), dp(28f), 0)
        }
        // En-tête comme partout (OPTIONS, PANNEAU) : titre à gauche avec son trait rouge, FINI en rouge à droite
        // (passe de design du: FINI était en bas, seul endroit où l'action n'était pas en haut).
        val haut = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        haut.addView(TextView(this).apply { text = getString(R.string.g_modifier); typeface = mono; textSize = 15f; letterSpacing = 0.08f; setTextColor(Couleurs.BLANC) })
        haut.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        boutonFini = TextView(this).apply {
            text = getString(R.string.fini); typeface = mono; textSize = 12f; letterSpacing = 0.12f; setTextColor(Couleurs.SELECTION)
            setPadding(dp(16f), dp(12f), 0, dp(12f))
            setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.SEGMENT_TICK); fermerEdition() }
        }
        haut.addView(boutonFini)
        edition.addView(haut)
        edition.addView(View(this).apply { setBackgroundColor(Couleurs.LAQUE) },
            LinearLayout.LayoutParams(dp(28f), dp(2f)).apply { topMargin = dp(2f); bottomMargin = dp(24f) })
        titreEdition = TextView(this).apply {
            typeface = mono; textSize = 20f; letterSpacing = 0.06f; setTextColor(Couleurs.BLANC)
            setPadding(0, dp(10f), 0, dp(10f))
        }
        edition.addView(titreEdition)
        // Les voisines dans la liste : on voit où l'entrée se trouve, et elle bouge sous les yeux quand on la déplace.
        voisins = TextView(this).apply {
            typeface = mono; textSize = 14f; letterSpacing = 0.06f; setLineSpacing(dp(6f).toFloat(), 1f)
            setPadding(0, dp(4f), 0, dp(10f))
        }
        edition.addView(voisins)
        champNom = EditText(this).apply {
            typeface = mono; textSize = 20f; letterSpacing = 0.06f
            setTextColor(Couleurs.BLANC); background = null; setPadding(0, dp(10f), 0, dp(10f))
            isSingleLine = true; visibility = View.GONE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            textCursorDrawable = GradientDrawable().apply { setColor(Couleurs.SELECTION); setSize(dp(2f), dp(24f)) }
            setOnEditorActionListener { _, _, _ -> validerNom(); true }
        }
        edition.addView(champNom)
        edition.addView(View(this).apply { setBackgroundColor(Couleurs.LAQUE) },
            LinearLayout.LayoutParams(-1, dp(1f)).apply { bottomMargin = dp(8f) })
        val lp = { LinearLayout.LayoutParams(-1, dp(56f)) }
        blocActions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        blocDossiers = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        edition.addView(blocActions)
        // Beaucoup de dossiers : la liste défile (FINI est dans l'en-tête, caché pendant ce choix : ANNULER y suffit).
        defileDossiers = android.widget.ScrollView(this).apply { visibility = View.GONE; isVerticalScrollBarEnabled = false; addView(blocDossiers) }
        edition.addView(defileDossiers, LinearLayout.LayoutParams(-1, 0, 1f))
        val edition = blocActions   // les lignes d'action vont dans leur bloc
        edition.addView(ligneAction(getString(R.string.m_renommer), Couleurs.GRIS) { renommer() }, lp())
        boutonsOrdre = listOf(
            ligneAction(getString(R.string.m_numero), Couleurs.GRIS) { changerNumero() },
            ligneAction(getString(R.string.m_monter), Couleurs.GRIS) { deplacer(-1) },
            ligneAction(getString(R.string.m_descendre), Couleurs.GRIS) { deplacer(+1) },
        )
        for (b in boutonsOrdre) edition.addView(b, lp())
        boutonDossier = ligneAction(getString(R.string.m_ranger), Couleurs.GRIS) { actionDossier() }
        edition.addView(boutonDossier, lp())
        boutonRetirer = ligneAction(getString(R.string.m_retirer), Couleurs.LAQUE) { retirer() }
        edition.addView(boutonRetirer, lp())
        return this.edition
    }

    /** Deux voisines au-dessus, l'entrée en rouge, deux en dessous. sens = -1 / +1 : petit glissement pour montrer le mouvement. */
    private fun majVoisins(sens: Int = 0) {
        val i = enEdition
        val e = liste.getOrNull(i)
        if (e == null || e.estDossier) { voisins.visibility = View.GONE; return }
        voisins.visibility = View.VISIBLE
        val texte = android.text.SpannableStringBuilder()
        for (k in (i - 2)..(i + 2)) {
            val v = liste.getOrNull(k)
            val ligne = if (v == null) " " else "%02d  %s%s".format(k + 1, v.mot, if (v.estDossier) " ›" else "")
            val debut = texte.length
            texte.append(ligne)
            val couleur = when { k == i -> Couleurs.SELECTION; kotlin.math.abs(k - i) == 1 -> Couleurs.GRIS; else -> Couleurs.DISCRET }
            texte.setSpan(ForegroundColorSpan(couleur), debut, texte.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (k < i + 2) texte.append("\n")
        }
        voisins.text = texte
        if (sens != 0) {
            voisins.animate().cancel()
            voisins.translationY = sens * voisins.lineHeight.toFloat() * 0.6f
            voisins.alpha = 0.4f
            voisins.animate().translationY(0f).alpha(1f).setDuration(180).setInterpolator(COURBE).start()
            voisins.performHapticFeedback(android.view.HapticFeedbackConstants.SEGMENT_TICK)
        }
    }

    private fun majTitre() {
        val e = liste.getOrNull(enEdition) ?: return
        titreEdition.text = SpannableString("%02d  %s".format(enEdition + 1, e.mot)).apply {
            setSpan(ForegroundColorSpan(Couleurs.SELECTION), 0, 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun ouvrirEdition(i: Int) {
        enEdition = i; retraitArme = false
        boutonRetirer.text = getString(R.string.m_retirer); boutonRetirer.setTextColor(Couleurs.LAQUE)
        champNom.visibility = View.GONE; titreEdition.visibility = View.VISIBLE
        fermerChoixDossier()
        majTitre(); majVoisins()
        // Pas de dossier dans un dossier : un dossier ne se range pas ; dans un dossier, on peut en sortir.
        val e = liste.getOrNull(i)
        boutonDossier.visibility = if (e?.estDossier == true) View.GONE else View.VISIBLE
        // Un dossier se range tout seul (ordre alphabétique) : pas de numéro ni de déplacement.
        for (b in boutonsOrdre) b.visibility = if (e?.estDossier == true) View.GONE else View.VISIBLE
        boutonDossier.text = if (accueil.dossier != null) getString(R.string.m_sortir) else getString(R.string.m_ranger)
        apparaitre(edition, d(28f), accueil.yLigne(i), 0.96f, 180)
    }

    private fun fermerEdition() {
        if (!::edition.isInitialized || edition.visibility != View.VISIBLE || enEdition < 0) return
        if (champNom.visibility == View.VISIBLE) validerNom()
        disparaitre(edition, 0.98f, 130)
        accueil.listeChangee(enEdition.coerceAtMost(liste.size - 1))
        enEdition = -1
    }

    private fun renommer() {
        val e = liste.getOrNull(enEdition) ?: return
        saisieNumero = false
        champNom.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        champNom.hint = null
        titreEdition.visibility = View.GONE
        champNom.visibility = View.VISIBLE
        champNom.setText(e.mot); champNom.selectAll(); champNom.requestFocus()
        champNom.post {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(champNom, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    /** Taper un numéro : l'entrée va à cette place, les autres se décalent d'un cran. */
    private fun changerNumero() {
        if (enEdition !in liste.indices) return
        saisieNumero = true
        champNom.inputType = InputType.TYPE_CLASS_NUMBER
        champNom.hint = getString(R.string.m_numero_place, dernierePlace + 1)
        champNom.setHintTextColor(Couleurs.DISCRET)
        titreEdition.visibility = View.GONE
        champNom.visibility = View.VISIBLE
        champNom.setText(""); champNom.requestFocus()
        champNom.post {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(champNom, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    /** Dans un dossier : en sortir. Sinon : taper le nom d'un dossier (existant, ou nouveau). */
    private fun actionDossier() {
        val e = liste.getOrNull(enEdition) ?: return
        val d = accueil.dossier
        if (d != null) {
            d.enfants!!.remove(e)
            carnet.liste.add(carnet.liste.indexOf(d) + 1, e)       // juste après le dossier
            carnet.enregistrer()
            disparaitre(edition, 0.98f, 130); enEdition = -1
            if (d.enfants.isEmpty()) carnet.liste.remove(d).also { carnet.enregistrer() }
            accueil.fermerDossier()
            accueil.listeChangee(accueil.entrees.indexOf(e).coerceAtLeast(0))
            return
        }
        val existants = carnet.liste.filter { it.estDossier }
        if (existants.isEmpty()) { nouveauDossier(); return }
        // Choisir dans la liste plutôt que retaper un nom de mémoire.
        blocDossiers.removeAllViews()
        val lp = { LinearLayout.LayoutParams(-1, dp(56f)) }
        blocDossiers.addView(TextView(this).apply {
            text = getString(R.string.m_quel_dossier); typeface = mono; textSize = 12f; letterSpacing = 0.12f; setTextColor(Couleurs.GRIS)
            setPadding(0, dp(8f), 0, dp(4f))
        })
        for (dos in existants) blocDossiers.addView(ligneAction("${dos.mot} ›", Couleurs.BLANC) { rangerDans(dos.mot) }, lp())
        blocDossiers.addView(ligneAction(getString(R.string.m_nouveau_dossier), Couleurs.SELECTION) { fermerChoixDossier(); nouveauDossier() }, lp())
        blocDossiers.addView(ligneAction(getString(R.string.m_annuler), Couleurs.GRIS) { fermerChoixDossier() }, lp())
        blocActions.visibility = View.GONE; boutonFini.visibility = View.INVISIBLE; defileDossiers.scrollTo(0, 0); defileDossiers.visibility = View.VISIBLE
    }

    private val choixDossierOuvert get() = ::defileDossiers.isInitialized && defileDossiers.visibility == View.VISIBLE
    private fun fermerChoixDossier() {
        if (!::defileDossiers.isInitialized) return
        defileDossiers.visibility = View.GONE; boutonFini.visibility = View.VISIBLE; blocActions.visibility = View.VISIBLE
    }

    /** Range l'entrée éditée dans le dossier NOM (créé à sa place s'il n'existe pas). */
    private fun rangerDans(nom: String) {
        fermerChoixDossier()
        val e = liste.getOrNull(enEdition)
        if (e == null || e.estDossier) { majTitre(); return }
        var d = carnet.liste.firstOrNull { it.estDossier && it.mot == nom }
        val place = carnet.liste.indexOf(e)
        carnet.liste.remove(e)
        if (d == null) { d = Entree(nom, "", mutableListOf()); carnet.liste.add(place.coerceIn(0, carnet.liste.size), d) }
        d.enfants!! += e
        carnet.enregistrer()
        disparaitre(edition, 0.98f, 130); enEdition = -1
        accueil.listeChangee(accueil.entrees.indexOf(d).coerceAtLeast(0))
    }

    /** Taper le nom d'un nouveau dossier (un nom déjà pris y range simplement l'entrée). */
    private fun nouveauDossier() {
        saisieDossier = true
        champNom.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        champNom.hint = getString(R.string.m_nom_dossier)
        champNom.setHintTextColor(Couleurs.DISCRET)
        titreEdition.visibility = View.GONE; champNom.visibility = View.VISIBLE
        champNom.setText(""); champNom.requestFocus()
        champNom.post {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(champNom, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun validerNom() {
        if (saisieDossier) {
            saisieDossier = false
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(champNom.windowToken, 0)
            champNom.clearFocus(); champNom.visibility = View.GONE; titreEdition.visibility = View.VISIBLE
            val nom = champNom.text.toString().trim().uppercase(Locale.FRENCH)
            if (nom.isEmpty()) { majTitre(); return }
            rangerDans(nom); return
        }
        if (saisieNumero) {
            saisieNumero = false
            val n = champNom.text.toString().trim().toIntOrNull()
            if (n != null && enEdition in liste.indices) {
                val j = (n - 1).coerceIn(0, dernierePlace)
                if (j != enEdition) {
                    val sens = if (j > enEdition) 1 else -1
                    val e = liste.removeAt(enEdition)
                    liste.add(j, e)
                    enEdition = j; carnet.enregistrer()
                    accueil.listeChangee(j)
                    majVoisins(sens)
                }
            }
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(champNom.windowToken, 0)
            champNom.clearFocus(); champNom.visibility = View.GONE; titreEdition.visibility = View.VISIBLE
            majTitre(); return
        }
        val e = liste.getOrNull(enEdition)
        val nom = champNom.text.toString().trim().uppercase(Locale.FRENCH)
        if (e != null && nom.isNotEmpty() && nom != e.mot) {
            // Garder le contenu s'il s'agit d'un dossier ; un dossier renommé reprend sa place alphabétique.
            val nouvelle = Entree(nom, e.paquet, e.enfants)
            liste[enEdition] = nouvelle; carnet.enregistrer()
            enEdition = liste.indexOf(nouvelle)
        }
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(champNom.windowToken, 0)
        champNom.clearFocus(); champNom.visibility = View.GONE; titreEdition.visibility = View.VISIBLE
        majTitre()
    }

    private fun deplacer(sens: Int) {
        val j = enEdition + sens
        if (enEdition !in liste.indices || j !in 0..dernierePlace) return
        java.util.Collections.swap(liste, enEdition, j)
        enEdition = j; carnet.enregistrer(); majTitre()
        accueil.listeChangee(j)
        majVoisins(sens)
    }

    /** Premier toucher : on arme ("TOUCHER ENCORE"). Deuxième : on retire. */
    private fun retirer() {
        if (enEdition !in liste.indices) return
        if (!retraitArme) {
            retraitArme = true; boutonRetirer.text = getString(R.string.m_retirer_confirmer)
            boutonRetirer.setTextColor(Couleurs.SELECTION); return
        }
        val e = liste.removeAt(enEdition)
        // Retirer un dossier ne retire pas ses applis : elles reprennent sa place dans la liste.
        if (e.estDossier) liste.addAll(enEdition, e.enfants!!)
        boutonRetirer.setTextColor(Couleurs.LAQUE)
        disparaitre(edition, 0.98f, 130)
        // Dossier vidé : il disparaît, et on revient à la liste principale.
        val d = accueil.dossier
        if (d != null && d.enfants!!.isEmpty()) { carnet.liste.remove(d); accueil.fermerDossier() }
        carnet.enregistrer()
        accueil.listeChangee(enEdition.coerceAtMost(liste.size - 1))
        enEdition = -1
    }
}
