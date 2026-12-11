package app.sakixi

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.Scroller
import kotlin.math.exp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * L'écran d'accueil entier, dessiné à la main : horloge, date, trait rouge, liste numérotée, tambour.
 * Toute la gestion du doigt est ici (tambour, lignes, swipe vers le haut pour la recherche).
 */
@SuppressLint("ViewConstructor")
class Accueil(
    context: Context,
    private val racine: MutableList<Entree>,
    private val mono: Typeface,
    private val monoLeger: Typeface,
    private val presente: (Entree) -> Boolean,
    private val lancer: (Entree) -> Unit,
    private val ouvrirRecherche: () -> Unit,
    private val ouvrirTailscale: () -> Unit,
    private val shizukuTourne: () -> Boolean,
    private val ouvrirShizuku: () -> Unit,
    private val toucherGrille: () -> Unit,
    private val ouvrirMeteo: () -> Unit,
    private val editer: (Int) -> Unit,
    private val ajouter: () -> Unit,
) : View(context) {

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d
    /** Taille de texte qui suit le réglage d'Android, plafonnée à +30 % (voir TexteSysteme). */
    private fun sp(v: Float) = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    var heure = "00:00"
        set(v) { field = v; invalidate() }
    var date = ""
        set(v) { field = v; invalidate() }
    /** Messages non lus par paquet (accès aux notifications). Un dossier affiche la somme de son contenu. */
    var badges: Map<String, Int> = emptyMap()
        set(v) { field = v; invalidate() }
    /** Ce qui joue (Spotify…), affiché à droite de la météo. null = rien. */
    var lecture: Lecture? = null
        set(v) { field = v; invalidate() }
    /** 0 = lecture/pause, 1 = morceau suivant, 2 = ouvrir l'appli qui joue. */
    var surLecture: (Int) -> Unit = {}
    private var debutLectureX = 0f     // zones de toucher de la lecture, posées au dessin
    private var xPause = 0f
    private var xSuivant = 0f
    private val pBadge = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = sp(13f); letterSpacing = 0.04f; color = Couleurs.SELECTION }
    private fun badge(en: Entree): Int =
        en.enfants?.sumOf { badges[it.paquet] ?: 0 } ?: (badges[en.paquet] ?: 0)

    /** Prochain rendez-vous, sur une ligne sous la météo. null = rien (la ligne reste vide). */
    var rendezVous: RendezVous? = null
    // Accès pas encore accordé : une invitation discrète prend la place de la météo ou du rendez-vous,
    // et c'est en la touchant qu'Android pose la question (jamais au démarrage). 0 = météo, 1 = agenda.
    var inviteMeteo: String? = null
    var inviteAgenda: String? = null
    var surInvite: (Int) -> Unit = {}
        set(v) { field = v; invalidate() }
    var ouvrirRendezVous: (RendezVous) -> Unit = {}
    /*
     * EMPILEMENT DU HAUT : horloge, grille, météo, lecteur et rendez-vous sont collés
     * sous le plafond qu'est le haut de l'horloge. Un élément DÉSACTIVÉ dans les options libère sa place et tout
     * ce qui est dessous remonte, la liste comprise. Un élément seulement vide (pas encore chargé,
     * rien à l'agenda) GARDE sa place : rien ne saute pendant le chargement.
     * Ligne 1 : météo à gauche, lecteur à droite ; sans météo, le rendez-vous prend la gauche de cette ligne.
     * Ligne 2 : le rendez-vous, seulement si la météo est là.
     */
    private var choixMeteo = true
    private var choixAgenda = true
    private var choixLecteur = true
    fun choixHaut(meteo: Boolean, agenda: Boolean, lecteur: Boolean) {
        if (meteo == choixMeteo && agenda == choixAgenda && lecteur == choixLecteur) return
        choixMeteo = meteo; choixAgenda = agenda; choixLecteur = lecteur
        recalerHaut(); invalidate()
    }
    private val rdvSurLigne1 get() = !choixMeteo
    private val yAgenda get() = if (rdvSurLigne1) yMeteo else yMeteo + dp(26f)

    var meteo: Meteo? = null           // null = rien à afficher (Breezy absent, pas encore de données)
        set(v) { field = v; invalidate() }
    var etat: Etat? = null             // null = pas encore lu : on n'affiche pas d'alerte
        set(v) { field = v; invalidate() }
    private val alerteTailscale get() = etat?.tailscale == false

    /** Dossier ouvert (ex. BANQUES) : la liste affiche son contenu. null = liste principale. */
    var dossier: Entree? = null
        private set
    /** La liste affichée en ce moment (principale, ou contenu du dossier ouvert). */
    private fun visible(e: Entree): Boolean = if (e.estDossier) e.enfants!!.any { visible(it) } else presente(e)
    private val vueRacine = Vue(racine, ::visible)
    private var vueDossier: Vue? = null
    /** Seulement les entrées dont l'appli est là (voir Vue.kt). */
    val entrees: MutableList<Entree> get() = dossier?.let { d -> vueDossier?.takeIf { it.fond === d.enfants } ?: Vue(d.enfants!!, ::visible).also { vueDossier = it } } ?: vueRacine

    // Position de la liste principale au moment d'entrer dans un dossier : on y revient exactement.
    private var defilAvant = 0f

    fun ouvrirDossier(d: Entree) {
        if (dossier == null) defilAvant = defil
        arreter()
        dossier = d; defil = 0f
        listeChangee()
        glisserListe(+1f, 160)
    }
    fun fermerDossier(anime: Boolean = true) {
        if (dossier == null) return
        if (anime) performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)   // même tic qu'à l'ouverture
        dossier = null
        arreter()
        defil = defilAvant            // retour exactement là où on était
        listeChangee()
        if (anime) glisserListe(-1f, 130)
    }

    // Transition des dossiers : la liste arrive en glissant de 28 dp et en fondu, très vite.
    // Ouvrir = vient de la droite (on entre) ; revenir = vient de la gauche (on ressort). Sortie plus rapide.
    private var entreeListe = 1f
    private var sensEntree = 1f
    private var animListe: android.animation.ValueAnimator? = null
    private fun glisserListe(sens: Float, duree: Long) {
        animListe?.cancel()
        sensEntree = sens
        animListe = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duree
            interpolator = COURBE
            addUpdateListener { entreeListe = it.animatedValue as Float; invalidate() }
            start()   // respecte d'office le réglage Android "supprimer les animations"
        }
    }

    /** Milieu vertical de la ligne i à l'écran (pour que l'édition s'ouvre depuis la ligne touchée). */
    fun yLigne(i: Int): Float = hautListe + i * hLigne - defilReel + hLigne / 2f

    /** Ce qui est à relancer (après un redémarrage, typiquement). Vide = pas de ligne d'alerte. */
    /** Applis installées ? (relu à chaque retour sur l'accueil). Pas installée = rien à relancer. */
    var tailscaleLa = false
    var shizukuLa = false
    private fun aRelancer(): List<Pair<String, () -> Unit>> = if (dossier != null) emptyList() else buildList {
        if (alerteTailscale && tailscaleLa) add("TAILSCALE" to ouvrirTailscale)
        if (etat != null && shizukuLa && !shizukuTourne()) add("SHIZUKU" to ouvrirShizuku)
    }
    /** Zones de toucher des mots de l'alerte (x début, x fin), recalculées à chaque dessin. */
    private val zonesAlerte = mutableListOf<Triple<Float, Float, () -> Unit>>()

    // --- Pinceaux
    private val pHeure = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Couleurs.BLANC; typeface = monoLeger; textSize = dp(68f); letterSpacing = -0.04f
    }
    private val pDate = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Couleurs.GRIS; typeface = mono; textSize = sp(13f); letterSpacing = 0.12f
    }
    private val pTrait = Paint().apply { color = Couleurs.LAQUE }
    private val pNum = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(14f) }
    private val pMot = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(18f); letterSpacing = 0.06f }
    private val pAppui = Paint().apply { color = Couleurs.SANG }
    private val pTambour = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textAlign = Paint.Align.CENTER }
    private val pBarre = Paint().apply { color = Couleurs.LAQUE; strokeWidth = dp(1.5f) }
    // Icônes de la grille : traits fins, angles vifs (style carré du lanceur)
    private val pIco = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = dp(1.5f)
        strokeCap = Paint.Cap.SQUARE; strokeJoin = Paint.Join.MITER
    }
    private val pIcoPlein = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pIcoTexte = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = mono; textSize = dp(14f); textAlign = Paint.Align.CENTER; letterSpacing = 0.04f
    }
    private val pAlerte = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = mono; textSize = sp(12f); letterSpacing = 0.12f; color = Couleurs.SELECTION
    }
    private val chemin = Path()

    // --- Géométrie (calculée à la taille de l'écran)
    private val marge = dp(28f)
    private val yMeteo get() = dp(194f)   // ligne de base de la météo, entre le trait rouge et la liste
    private val pMeteo = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = sp(13f); letterSpacing = 0.06f }
    private val pIcone = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = dp(1.3f); strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private var hautListe = 0f
    private var compact = false
    /** Haut de la liste : sa place de base, moins 26 dp par ligne du haut désactivée dans les options. */
    private fun recalerHaut() {
        val lignes = (if (choixMeteo || choixAgenda || choixLecteur) 1 else 0) + (if (choixMeteo && choixAgenda) 1 else 0)
        hautListe = dp(if (compact) 256f else 272f) - dp(26f) * (2 - lignes)   // 250 → 272 : place pour la ligne du rendez-vous
        yTexteAlerte = hautListe - dp(if (compact) 10f else 20f)
    }
    private var yTexteAlerte = 0f     // ligne de base de « ‹ DOSSIER » / RELANCER, juste au-dessus de la liste
    private var basListe = 0f          // bas de la zone visible de la liste
    private val hLigne = dp(54f)
    private var zoneTambourX = 0f      // à droite de cette abscisse : le tambour, jusqu'au bord
    private var centreTambourX = 0f
    /** Le tambour est toujours à hauteur de la ligne allumée (il descend avec elle en fin de liste). */
    private val centreTambourY get() = yLecture
    private val pas = dp(46f)          // écart entre deux chiffres du tambour
    private val rayon = pas * 2.3f     // rayon du cylindre (effet tambour)

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        // Petit écran (moins de 720 dp de haut) : la liste remonte au plus près du rendez-vous ;
        // la ligne « ‹ DOSSIER » / RELANCER garde juste assez d'air pour ne jamais toucher le rendez-vous.
        compact = h / resources.displayMetrics.density < 720f
        recalerHaut()
        // Écran étroit : l'horloge rapetisse juste assez pour laisser au moins 24 dp
        // avant la grille d'état (3 colonnes de 40 dp au bord droit). Pixel 8 : 68 dp, inchangée.
        pHeure.textSize = dp(68f)
        val placeHeure = (w - marge - dp(120f) - dp(24f)) - (marge - dp(3f))
        val largeurHeure = pHeure.measureText("00:00")
        if (largeurHeure > placeHeure) pHeure.textSize = dp(68f) * placeHeure / largeurHeure
        basListe = h - dp(40f)
        zoneTambourX = w - dp(120f)
        centreTambourX = w - dp(58f)
        listeChangee()
    }

    /*
     * ROUE UNIQUE : un seul état, la position de la liste.
     * La ligne de lecture est la première ligne de la liste ; la ligne qui s'y trouve est allumée et son
     * numéro est au centre du tambour. Faire défiler la liste ou tourner le tambour bouge la même chose.
     * Au lâcher, la liste se cale doucement sur une ligne ; aux bouts, le rebond validé reste.
     */
    /** Ligne de lecture : en haut de la liste, sauf en fin de liste où elle descend sur les dernières lignes. */
    private val yLecture get() = hautListe + (defil - defilReel) + hLigne / 2f

    /** À appeler après toute modification de la liste (ajout, retrait, déplacement). */
    /** Met une ligne en avant : elle passe sur la ligne de lecture et s'allume brièvement en rouge sang. */
    private var eclatLigne = -1
    private var eclat = 0f
    private var animEclat: android.animation.ValueAnimator? = null
    fun signaler(i: Int) {
        listeChangee(i)
        eclatLigne = i
        animEclat?.cancel()
        animEclat = android.animation.ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 1400; startDelay = 150; interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { eclat = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    var ouvrirHorloge: () -> Unit = {}
    var ouvrirAgenda: () -> Unit = {}

    fun listeChangee(choisie: Int = -1) {
        if (choisie in entrees.indices) defil = choisie * hLigne
        if (!lancee) defil = (Math.round(defil / hLigne) * hLigne).coerceIn(0f, defilMax)
        derniereSelection = selection
        invalidate()
    }

    // --- L'état : défilement en pixels. Ligne i sur la ligne de lecture quand defil = i × hLigne.
    private var defil = 0f
    private val nbLignes get() = entrees.size + 1          // + la ligne "+ AJOUTER"
    private val defilMax get() = hLigne * maxOf(0, entrees.size - 1)
    /** Défilement maximal réel de la liste : son bas ("+ AJOUTER") arrive en bas de l'écran, jamais de vide. */
    private val defilMaxListe get() = maxOf(0f, hLigne * nbLignes - (basListe - hautListe))
    /**
     * Position de la liste à l'écran, tirée de la position "roue" (defil). Tant que la liste peut défiler,
     * elle défile ; arrivée à son bout, elle s'arrête et c'est la ligne allumée qui descend (yLecture).
     * Les débordements (rebonds) passent tels quels.
     */
    private val defilReel get() = when {
        defil < 0f -> defil
        defil > defilMax -> minOf(defilMax, defilMaxListe) + (defil - defilMax)
        else -> minOf(defil, defilMaxListe)
    }
    private val tirage = 0f            // (ancien élastique séparé : la position déborde désormais elle-même)
    val selection get() = Math.round(defil / hLigne).coerceIn(0, maxOf(0, entrees.size - 1))
    /** Le tambour suit la liste, débordement compris (il rebondit avec elle). */
    private val decalage get() = defil / hLigne * pas
    private var derniereSelection = 0
    private var dernierTic = 0L

    // Physique maison : frottement pendant l'élan (pas de freinage à l'approche du bord), puis calage
    // en douceur sur la ligne visée ; au-delà d'un bout, ressort ferme qui ramène vite (rebond validé).
    private var vitesse = 0f           // px/s, positif = la liste avance (les lignes montent)
    private var lancee = false
    private var dernierPas = 0L
    private var cible = Float.NaN      // ligne visée par le calage (en px), NaN = pas encore choisie
    private val FROTTEMENT = 2.2f      // plus grand = s'arrête plus vite (par seconde)
    private val OMEGA = 22f            // raideur du ressort des bouts (rad/s)
    private val OMEGA_CALAGE = 14f     // raideur du calage sur une ligne : plus doux
    private val VITESSE_CALAGE get() = dp(380f)   // en dessous : on choisit la ligne et on s'y cale

    private fun lancer(v: Float) {
        vitesse = v; cible = Float.NaN; lancee = true; dernierPas = System.nanoTime()
        postInvalidateOnAnimation()
    }
    private fun arreter() { lancee = false; vitesse = 0f; cible = Float.NaN }

    /** Amène la ligne i sur la ligne de lecture, en douceur. */
    private fun allerA(i: Int) {
        vitesse = 0f; cible = (i * hLigne).coerceIn(0f, defilMax); lancee = true; dernierPas = System.nanoTime()
        postInvalidateOnAnimation()
    }

    private fun ressort(vers: Float, omega: Float, dt: Float): Boolean {
        val x = defil - vers
        vitesse += (-omega * omega * x - 2f * omega * vitesse) * dt
        defil += vitesse * dt
        if (abs(defil - vers) < 0.5f && abs(vitesse) < 15f) { defil = vers; arreter(); return true }
        return false
    }

    /** Un pas de physique, appelé à chaque image. */
    private fun avancer() {
        val now = System.nanoTime()
        val dt = ((now - dernierPas) / 1e9f).coerceIn(0f, 0.033f)
        dernierPas = now
        val bord = when { defil < 0f -> 0f; defil > defilMax -> defilMax; else -> Float.NaN }
        if (!bord.isNaN()) { cible = Float.NaN; ressort(bord, OMEGA, dt); return }
        if (cible.isNaN()) {
            if (abs(vitesse) > VITESSE_CALAGE) {
                vitesse *= exp(-FROTTEMENT * dt)
                defil += vitesse * dt
                return
            }
            // Choix de la ligne : là où l'élan restant mènerait naturellement.
            cible = (Math.round((defil + vitesse / FROTTEMENT) / hLigne) * hLigne).coerceIn(0f, defilMax)
        }
        ressort(cible, OMEGA_CALAGE, dt)
    }

    /** Tic haptique à chaque ligne qui passe sur la ligne de lecture (limité, pas de bourdonnement). */
    private fun verifierTic() {
        val s = selection
        if (s != derniereSelection) {
            derniereSelection = s
            val now = System.currentTimeMillis()
            if (now - dernierTic > 28) {
                dernierTic = now
                performHapticFeedback(HapticFeedbackConstants.SEGMENT_FREQUENT_TICK)
            }
        }
    }

    override fun computeScroll() {
        if (lancee) {
            avancer()
            verifierTic()
            postInvalidateOnAnimation()
        }
    }

    // --- Doigt
    private val seuil = maxOf(ViewConfiguration.get(context).scaledTouchSlop.toFloat(), dp(10f))
    private val vitesseMin = ViewConfiguration.get(context).scaledMinimumFlingVelocity
    private var suivi: VelocityTracker? = null
    private var departX = 0f
    private var departY = 0f
    private var dernierY = 0f
    private var bouge = false
    private var surTambour = false
    private var enMain = false
    private var ligneAppuyee = -1
    // La ligne touchée ne s'allume qu'après 60 ms sans mouvement : sinon elle clignote à chaque début
    // de défilement. Un tap rapide l'allume quand même au lâcher.
    private var appuiVisible = false
    private val ligneVue get() = if (appuiVisible) ligneAppuyee else -1
    private val montrerAppui = Runnable { if (!bouge && ligneAppuyee >= 0) { appuiVisible = true; invalidate() } }
    private var rechercheLancee = false
    private var defilAuDepart = 0f
    private var surHorloge = false     // geste commencé au-dessus de la liste

    private fun ligneA(y: Float): Int {
        if (y < hautListe || y > basListe) return -1
        val i = Math.floor(((y - hautListe + defilReel) / hLigne).toDouble()).toInt()
        return if (i in 0..entrees.size) i else -1   // entrees.size = la ligne "+ AJOUTER"
    }

    /** Appui long sur l'horloge = le panneau OPTIONS. */
    var ouvrirOptions: () -> Unit = {}
    private val appuiHorloge = Runnable {
        if (!bouge) { appuiLongFait = true; performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); ouvrirOptions() }
    }

    // Appui long sur une entrée = l'éditer (renommer, déplacer, retirer).
    private var appuiLongFait = false
    private val appuiLong = Runnable {
        val i = ligneAppuyee
        if (i in entrees.indices && !bouge) {
            appuiLongFait = true
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            ligneAppuyee = -1
            invalidate()
            editer(i)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private var idDoigt = -1

    override fun onTouchEvent(e: MotionEvent): Boolean {
        // Doigts supplémentaires ignorés. Si le premier doigt se lève avant les autres, le geste s'arrête net
        // (pas d'ouverture d'appli par erreur) et la liste se recale.
        if (e.actionMasked == MotionEvent.ACTION_POINTER_DOWN) return true
        if (e.actionMasked == MotionEvent.ACTION_POINTER_UP) {
            if (e.getPointerId(e.actionIndex) == idDoigt) {
                idDoigt = -1; removeCallbacks(appuiLong); removeCallbacks(appuiHorloge); removeCallbacks(montrerAppui)
                enMain = false; ligneAppuyee = -1; suivi?.recycle(); suivi = null
                lancer(0f); invalidate()
            }
            return true
        }
        if (e.actionMasked == MotionEvent.ACTION_UP && idDoigt == -1) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                arreter()                      // le doigt attrape la liste là où elle est (même en plein rebond)
                idDoigt = e.getPointerId(0)
                defilAuDepart = defil
                suivi = VelocityTracker.obtain().also { it.addMovement(e) }
                departX = e.x; departY = e.y; dernierY = e.y
                bouge = false; rechercheLancee = false; enMain = true
                surTambour = e.x >= zoneTambourX &&
                    e.y >= hautListe - dp(40f) && e.y <= basListe
                // Réaction dès le doigt posé : la ligne s'allume tout de suite.
                surHorloge = !surTambour && e.y < hautListe
                ligneAppuyee = if (!surTambour) ligneA(e.y) else -1
                appuiVisible = false
                removeCallbacks(montrerAppui)
                if (ligneAppuyee >= 0) postDelayed(montrerAppui, 60)
                appuiLongFait = false
                removeCallbacks(appuiLong); removeCallbacks(appuiHorloge)
                if (ligneAppuyee in entrees.indices)
                    postDelayed(appuiLong, android.view.ViewConfiguration.getLongPressTimeout().toLong())
                // L'horloge (et la date) : à gauche de la grille d'état.
                if (surHorloge && e.x < width - marge - dp(130f) && e.y in dp(55f)..dp(155f))
                    postDelayed(appuiHorloge, android.view.ViewConfiguration.getLongPressTimeout().toLong())
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                // Un seul doigt suivi, le premier : un 2e doigt posé ne fait pas sauter la liste.
                val k = e.findPointerIndex(idDoigt)
                if (k < 0) return true
                val ex = e.getX(k); val ey = e.getY(k)
                suivi?.addMovement(e)
                if (!bouge && (abs(ex - departX) > seuil || abs(ey - departY) > seuil)) {
                    bouge = true
                    removeCallbacks(appuiLong); removeCallbacks(appuiHorloge)
                    ligneAppuyee = -1
                    invalidate()
                }
                if (surTambour) {
                    // Tourner le tambour = faire défiler la liste (doigt vers le haut = on avance).
                    if (bouge) {
                        defil = (defil + (dernierY - ey) * hLigne / pas).coerceIn(0f, defilMax)
                        verifierTic(); invalidate()
                    }
                } else if (surHorloge) {
                    // Glisser vers le bas depuis la zone de l'horloge = recherche.
                    val descend = ey - departY
                    if (dossier == null && !rechercheLancee && descend > dp(80f) && descend > abs(ex - departX) * 1.5f) {
                        rechercheLancee = true
                        performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                        ouvrirRecherche()
                    }
                } else if (bouge && !rechercheLancee) {
                    // La liste suit le doigt.
                    val voulu = defilAuDepart + (departY - ey)
                    // Élastique aux deux bouts : la liste déborde, avec résistance.
                    defil = when {
                        voulu > defilMax -> defilMax + (voulu - defilMax) * 0.3f
                        voulu < 0f -> voulu * 0.45f
                        else -> voulu
                    }
                    verifierTic()
                    // Liste déjà tout en haut au début du geste, et on tire vers le bas = recherche.
                    // (Condition "déjà en haut" : remonter la liste d'un grand geste ne l'ouvre pas par surprise.)
                    // Recherche : seulement depuis la liste principale, jamais dans un dossier.
                    if (dossier == null && !rechercheLancee && defilAuDepart <= 1f && defil < -dp(45f) &&
                        ey - departY > abs(ex - departX) * 1.5f) {
                        rechercheLancee = true
                        defil = 0f; arreter()
                        performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)   // seuil franchi : le doigt le sent
                        ouvrirRecherche()
                    }
                    invalidate()
                }
                dernierY = ey
            }
            MotionEvent.ACTION_UP -> {
                enMain = false
                removeCallbacks(appuiLong); removeCallbacks(appuiHorloge)
                if (appuiLongFait) {
                    appuiLongFait = false; ligneAppuyee = -1
                    suivi?.recycle(); suivi = null
                    invalidate()
                    return true
                }
                val dansGrille = e.x >= width - marge - dp(130f) && e.y in dp(37f)..dp(142f)
                val zoneHeure = surHorloge && !bouge && !dansGrille && e.x < width - marge - dp(130f)
                if (surHorloge && !bouge && dansGrille) {
                    toucherGrille()
                } else if (zoneHeure && e.y in dp(55f)..dp(122f)) {
                    // Toucher l'heure : l'horloge d'Android (alarmes, minuteur, chrono). Appui long = OPTIONS.
                    performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); ouvrirHorloge()
                } else if (zoneHeure && e.y in dp(122f)..dp(158f)) {
                    // Toucher la date : l'agenda, sur aujourd'hui.
                    performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); ouvrirAgenda()
                } else if (surHorloge && !bouge && lecture != null && e.y > yMeteo - dp(30f) && e.y < yMeteo + dp(14f) &&
                    e.x >= debutLectureX - dp(8f)) {
                    when {
                        e.x >= xSuivant - dp(20f) -> { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); surLecture(1) }
                        e.x >= xPause - dp(20f) -> { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); surLecture(0) }
                        else -> surLecture(2)
                    }
                } else if (surHorloge && !bouge && rendezVous != null && e.y > yAgenda - dp(16f) && e.y < yAgenda + dp(10f)) {
                    ouvrirRendezVous(rendezVous!!)
                } else if (surHorloge && !bouge && rendezVous == null && inviteAgenda != null && e.y > yAgenda - dp(16f) && e.y < yAgenda + dp(10f) &&
                    e.x < (if (rdvSurLigne1 && lecture != null) debutLectureX - dp(8f) else width - marge - dp(130f))) {
                    performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); surInvite(1)
                } else if (surHorloge && !bouge && meteo == null && inviteMeteo != null && e.y > yMeteo - dp(30f) && e.y < yMeteo + dp(10f) &&
                    e.x < (if (lecture != null) debutLectureX - dp(8f) else width - marge - dp(130f))) {
                    performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); surInvite(0)
                } else if (surHorloge && !bouge && meteo != null && e.y > yMeteo - dp(30f) && e.y < yMeteo + dp(10f) &&
                    e.x < (if (lecture != null) debutLectureX - dp(8f) else width - marge - dp(130f))) {
                    ouvrirMeteo()
                } else if (surHorloge && !bouge && dossier != null && e.y > hautListe - dp(38f) && e.y < hautListe) {
                    fermerDossier()
                } else if (surHorloge && !bouge && zonesAlerte.isNotEmpty() &&
                    e.y > hautListe - dp(38f) && e.y < hautListe) {
                    // Le mot touché (zone élargie) ; à défaut, le premier de la ligne.
                    (zonesAlerte.firstOrNull { e.x >= it.first && e.x <= it.second } ?: zonesAlerte.first()).third()
                } else if (surTambour && entrees.isNotEmpty()) {
                    if (!bouge) {
                        // Toucher le tambour sans tourner = ouvrir la ligne sur la ligne de lecture.
                        lancerSiPresente(selection)
                    } else {
                        val t = suivi
                        t?.computeCurrentVelocity(1000)
                        val vy = t?.yVelocity ?: 0f
                        // Élan du tambour converti en élan de la liste, puis calage sur une ligne.
                        lancer(if (abs(vy) > vitesseMin * 2) -vy * hLigne / pas else 0f)
                    }
                } else if (bouge && !surHorloge) {
                    // Inertie de la liste.
                    val t = suivi
                    t?.computeCurrentVelocity(1000)
                    // Relâché : élan, puis calage sur une ligne (ou ressort si on est au-delà d'un bout).
                    val vy = t?.yVelocity ?: 0f
                    val v = if (abs(vy) > vitesseMin * 2) -vy else 0f
                    lancer(v)
                } else if (!bouge && ligneAppuyee == entrees.size) {
                    ajouter()
                } else if (!bouge && ligneAppuyee >= 0) {
                    val i = ligneAppuyee
                    appuiVisible = true
                    lancerSiPresente(i)          // toucher une ligne l'ouvre directement, la roue ne bouge pas
                }
                ligneAppuyee = -1
                suivi?.recycle(); suivi = null
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(appuiLong); removeCallbacks(appuiHorloge)
                enMain = false; ligneAppuyee = -1
                suivi?.recycle(); suivi = null
                lancer(0f)                   // se recaler sur une ligne
                invalidate()
            }
        }
        return true
    }

    private fun lancerSiPresente(i: Int) {
        val en = entrees.getOrNull(i) ?: return
        if (en.estDossier) { performHapticFeedback(android.view.HapticFeedbackConstants.SEGMENT_TICK); ouvrirDossier(en); return }
        if (presente(en)) lancer(en)
    }

    // --- Météo : icône à traits fins (même style que la grille), température, ressenti. Toucher = Breezy.
    private fun dessinerMeteo(c: Canvas, m: Meteo) {
        pMeteo.typeface = mono
        val cy = yMeteo - dp(5f)              // centre visuel de l'icône, aligné sur le texte
        val cx = marge + dp(11f)
        pIcone.color = Couleurs.BLANC
        dessinerIcone(c, m, cx, cy)
        var x = marge + dp(34f)
        pMeteo.color = Couleurs.BLANC
        val t = "${Math.round(m.temperature)}°"
        c.drawText(t, x, yMeteo, pMeteo)
        x += pMeteo.measureText(t) + dp(14f)
        m.ressenti?.let {
            pMeteo.color = Couleurs.GRIS
            val ressenti = context.getString(R.string.ac_ressenti, Math.round(it))
            c.drawText(ressenti, x, yMeteo, pMeteo)
            x += pMeteo.measureText(ressenti)
        }
        finMeteoX = x
    }
    private var finMeteoX = 0f

    /** Invitation à donner un accès : en gris, à la place de la ligne, avec la flèche des liens de Saki. */
    private fun dessinerInvite(c: Canvas, t: String, y: Float): Float {
        pMeteo.typeface = mono; pMeteo.textAlign = Paint.Align.LEFT; pMeteo.color = Couleurs.GRIS
        val texte = t.uppercase() + "  ›"
        c.drawText(texte, marge, y, pMeteo)
        return marge + pMeteo.measureText(texte)
    }

    // --- Prochain rendez-vous : petite icône d'agenda dans la colonne de l'icône météo,
    // l'heure en blanc alignée sur la température, le titre en gris. Une seule ligne, raccourcie si besoin.
    private fun dessinerRendezVous(c: Canvas, r: RendezVous) {
        pMeteo.typeface = mono
        pMeteo.textAlign = Paint.Align.LEFT
        val cx = marge + dp(11f); val cy = yAgenda - dp(5f)
        pIcone.color = Couleurs.GRIS
        val l = dp(7f); val h = dp(6.5f)
        c.drawRect(cx - l, cy - h + dp(1.5f), cx + l, cy + h, pIcone)
        c.drawLine(cx - l, cy - h + dp(5f), cx + l, cy - h + dp(5f), pIcone)
        c.drawLine(cx - dp(3.5f), cy - h - dp(0.5f), cx - dp(3.5f), cy - h + dp(3f), pIcone)
        c.drawLine(cx + dp(3.5f), cy - h - dp(0.5f), cx + dp(3.5f), cy - h + dp(3f), pIcone)
        var x = marge + dp(34f)
        val quand = r.quand(context)
        pMeteo.color = Couleurs.BLANC
        c.drawText(quand, x, yAgenda, pMeteo)
        x += pMeteo.measureText(quand) + dp(14f)
        val finRdv = if (rdvSurLigne1 && lecture != null) debutLectureX - dp(22f) else width - marge
        val place = finRdv - x
        val titre = r.titre.uppercase()
        val n = pMeteo.breakText(titre, true, place, null)
        val t = if (n < titre.length) titre.take(pMeteo.breakText(titre, true, place - pMeteo.measureText("…"), null)).trimEnd() + "…" else titre
        pMeteo.color = Couleurs.GRIS
        c.drawText(t, x, yAgenda, pMeteo)
    }

    // --- Lecture en cours, à droite de la météo, sur la même ligne :  TITRE · ARTISTE   ⏸  ⏭
    // Titre blanc pendant la lecture, tout s'éteint en gris en pause. Toucher le texte = ouvrir l'appli.
    private fun dessinerLecture(c: Canvas, l: Lecture) {
        pMeteo.typeface = mono
        val cy = yMeteo - dp(5f)
        val droite = width - marge
        xSuivant = droite - dp(6f)                 // centre du bouton "suivant"
        xPause = droite - dp(40f)                  // centre du bouton lecture/pause
        pIcoPlein.color = Couleurs.BLANC
        // Suivant : triangle + barre
        chemin.reset()
        chemin.moveTo(xSuivant - dp(6f), cy - dp(5.5f)); chemin.lineTo(xSuivant + dp(2.5f), cy); chemin.lineTo(xSuivant - dp(6f), cy + dp(5.5f)); chemin.close()
        c.drawPath(chemin, pIcoPlein)
        c.drawRect(xSuivant + dp(3.5f), cy - dp(5.5f), xSuivant + dp(5.5f), cy + dp(5.5f), pIcoPlein)
        if (l.enLecture) {
            c.drawRect(xPause - dp(4.5f), cy - dp(5.5f), xPause - dp(1.5f), cy + dp(5.5f), pIcoPlein)
            c.drawRect(xPause + dp(1.5f), cy - dp(5.5f), xPause + dp(4.5f), cy + dp(5.5f), pIcoPlein)
        } else {
            chemin.reset()
            chemin.moveTo(xPause - dp(4f), cy - dp(6f)); chemin.lineTo(xPause + dp(5f), cy); chemin.lineTo(xPause - dp(4f), cy + dp(6f)); chemin.close()
            c.drawPath(chemin, pIcoPlein)
        }
        // Texte, aligné à droite contre les boutons, raccourci si la place manque.
        val finTexte = xPause - dp(22f)
        val debutMax = when {
            meteo != null || inviteMeteo != null -> finMeteoX + dp(22f)
            rdvSurLigne1 && (rendezVous != null || inviteAgenda != null) -> width / 2f        // la moitié gauche reste au rendez-vous
            else -> marge + dp(22f)
        }
        val place = finTexte - debutMax
        val titre = l.titre.uppercase()
        val artiste = l.artiste.uppercase()
        val complet = if (artiste.isNotEmpty()) "$titre · $artiste" else titre
        pMeteo.textAlign = Paint.Align.LEFT
        if (pMeteo.measureText(complet) <= place) {
            val x0 = finTexte - pMeteo.measureText(complet)
            pMeteo.color = if (l.enLecture) Couleurs.BLANC else Couleurs.GRIS
            c.drawText(titre, x0, yMeteo, pMeteo)
            if (artiste.isNotEmpty()) {
                pMeteo.color = if (l.enLecture) Couleurs.GRIS else Couleurs.DISCRET
                c.drawText(" · $artiste", x0 + pMeteo.measureText(titre), yMeteo, pMeteo)
            }
            debutLectureX = x0
        } else {
            val n = pMeteo.breakText(titre, true, place - pMeteo.measureText("…"), null)
            val t = if (n < titre.length) titre.take(n).trimEnd() + "…" else titre
            val x0 = finTexte - pMeteo.measureText(t)
            pMeteo.color = if (l.enLecture) Couleurs.BLANC else Couleurs.GRIS
            c.drawText(t, x0, yMeteo, pMeteo)
            debutLectureX = x0
        }
    }

    private fun dessinerIcone(c: Canvas, m: Meteo, cx: Float, cy: Float) {
        val k = dp(1f)
        fun soleil(x: Float, y: Float, r: Float, rayons: Boolean) {
            c.drawCircle(x, y, r, pIcone)
            if (rayons) for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0)
                val (ca, sa) = Math.cos(a).toFloat() to Math.sin(a).toFloat()
                c.drawLine(x + ca * (r + 2.5f * k), y + sa * (r + 2.5f * k), x + ca * (r + 4.5f * k), y + sa * (r + 4.5f * k), pIcone)
            }
        }
        fun lune(x: Float, y: Float, r: Float) {
            val p = android.graphics.Path()
            p.addArc(x - r, y - r, x + r, y + r, 300f, 300f)          // croissant : grand arc…
            p.arcTo(x - r * 0.35f - r * 0.75f, y - r * 1.05f, x - r * 0.35f + r * 0.75f + r * 0.6f, y + r * 0.95f, 50f, -100f, false)
            c.drawPath(p, pIcone)
        }
        fun nuage(x: Float, y: Float, s: Float) {
            val p = android.graphics.Path()
            p.arcTo(x - 11 * s * k, y - 3 * s * k, x - 3 * s * k, y + 5 * s * k, 90f, 180f, true)   // bosse gauche
            p.arcTo(x - 7 * s * k, y - 8 * s * k, x + 5 * s * k, y + 4 * s * k, 200f, 140f, false)  // bosse du haut
            p.arcTo(x + 1 * s * k, y - 3 * s * k, x + 9 * s * k, y + 5 * s * k, 270f, 180f, false)  // bosse droite
            p.close()
            c.drawPath(p, pIcone)
        }
        fun traits(n: Int, oblique: Boolean) {
            for (i in 0 until n) {
                val x = cx - 5 * k + i * 5 * k
                if (oblique) c.drawLine(x + 1.5f * k, cy + 6 * k, x - 0.5f * k, cy + 10 * k, pIcone)
                else c.drawPoint(x, cy + 8.5f * k, pIcone.apply { strokeWidth = dp(2.2f) }).also { pIcone.strokeWidth = dp(1.3f) }
            }
        }
        when (m.code) {
            "clear" -> if (m.jour) soleil(cx, cy, 4.5f * k, true) else lune(cx, cy, 6f * k)
            "partly_cloudy" -> {
                if (m.jour) soleil(cx + 4 * k, cy - 4 * k, 3.5f * k, true) else lune(cx + 4 * k, cy - 4 * k, 4.5f * k)
                pIcone.color = Couleurs.FOND; pIcone.style = Paint.Style.FILL; nuage(cx - 1 * k, cy + 3 * k, 0.85f)
                pIcone.color = Couleurs.BLANC; pIcone.style = Paint.Style.STROKE; nuage(cx - 1 * k, cy + 3 * k, 0.85f)
            }
            "rain" -> { nuage(cx, cy - 1 * k, 0.9f); traits(3, true) }
            "snow" -> { nuage(cx, cy - 1 * k, 0.9f); traits(3, false) }
            "sleet", "hail" -> { nuage(cx, cy - 1 * k, 0.9f); traits(2, true); c.drawPoint(cx + 5 * k, cy + 8.5f * k, pIcone) }
            "thunder", "thunderstorm" -> {
                nuage(cx, cy - 2 * k, 0.9f)
                val p = android.graphics.Path().apply {
                    moveTo(cx + 1 * k, cy + 3 * k); lineTo(cx - 2 * k, cy + 7 * k); lineTo(cx + 1 * k, cy + 7 * k); lineTo(cx - 1.5f * k, cy + 11 * k)
                }
                c.drawPath(p, pIcone)
            }
            "fog", "haze" -> for (i in -1..1) c.drawLine(cx - 8 * k + (i + 1) * k, cy + i * 4.5f * k, cx + 8 * k - (1 - i) * k, cy + i * 4.5f * k, pIcone)
            "wind" -> for (i in -1..1) {
                val y = cy + i * 4.5f * k
                c.drawLine(cx - 9 * k, y, cx + 6 * k - i * 2 * k, y, pIcone)
            }
            else -> nuage(cx, cy + 1 * k, 1f)                              // cloudy, et tout code inconnu
        }
    }

    // --- Grille d'état : 2 lignes de 3, à droite de l'horloge.
    // Règles : Tailscale et VPN n'apparaissent que s'ils sont actifs.
    // Bluetooth : grisé = éteint, clair = allumé, icône "connecté" (points) = appareil connecté.
    // Wi-Fi : blanc = connecté, grisé = pas connecté. Réseau mobile : type + barres, classique.
    private fun dessinerGrille(c: Canvas) {
        val e = etat ?: Etat()
        val cw = dp(40f); val ch = dp(40f)
        val x0 = width - marge - cw * 3
        val y0 = dp(52f)
        fun centre(col: Int, lig: Int) = Pair(x0 + cw * col + cw / 2f, y0 + ch * lig + ch / 2f)
        // Ligne de sol commune à la rangée du bas : texte réseau, barres et Wi-Fi posés dessus.
        val sol = centre(0, 1).second + dp(8f)
        val CLAIR = 0xFFADA5A4.toInt() // gris clair de la palette

        // 1. Tailscale : sa grille de 3 × 3 points (seulement si actif)
        // Rangée du haut : même axe central, même hauteur visible pour les trois (celle des points
        // Tailscale : 15,6 dp, épaisseur du trait comprise).
        if (e.tailscale) centre(0, 0).let { (cx, cy) ->
            pIcoPlein.color = Couleurs.BLANC
            for (i in -1..1) for (j in -1..1) c.drawCircle(cx + i * dp(6f), cy + j * dp(6f), dp(1.8f), pIcoPlein)
        }
        // 2. VPN : cadenas carré (seulement si actif)
        if (e.vpn) centre(1, 0).let { (cx, cy) ->
            pIco.color = Couleurs.BLANC
            // Traits centrés à ±7,05 dp : avec la demi-épaisseur (0,75), bords visibles à ±7,8 dp.
            c.drawRect(cx - dp(6f), cy - dp(0.5f), cx + dp(6f), cy + dp(7.05f), pIco)
            chemin.reset()
            chemin.moveTo(cx - dp(3.5f), cy - dp(0.5f)); chemin.lineTo(cx - dp(3.5f), cy - dp(7.05f))
            chemin.lineTo(cx + dp(3.5f), cy - dp(7.05f)); chemin.lineTo(cx + dp(3.5f), cy - dp(0.5f))
            c.drawPath(chemin, pIco)
        }
        // 3. Bluetooth : la rune
        centre(2, 0).let { (cx, cy) ->
            pIco.color = when (e.bluetooth) { 2 -> Couleurs.BLANC; 1 -> CLAIR; else -> Couleurs.CHARBON }
            // Les pointes en onglet dépassent d'environ 2 dp : rune réduite pour finir à ±7,8 dp comme les autres.
            val k = dp(0.73f)
            if (e.bluetooth == 2) {
                // Appareil connecté : un point de chaque côté de la rune
                pIcoPlein.color = Couleurs.BLANC
                c.drawCircle(cx - dp(6.5f), cy, dp(1.3f), pIcoPlein)
                c.drawCircle(cx + dp(6.5f), cy, dp(1.3f), pIcoPlein)
            }
            chemin.reset()
            chemin.moveTo(cx - 4 * k, cy - 4 * k); chemin.lineTo(cx + 4 * k, cy + 4 * k)
            chemin.lineTo(cx, cy + 8 * k); chemin.lineTo(cx, cy - 8 * k)
            chemin.lineTo(cx + 4 * k, cy - 4 * k); chemin.lineTo(cx - 4 * k, cy + 4 * k)
            c.drawPath(chemin, pIco)
        }
        // 4. Réseau mobile : 5G, 4G...
        centre(0, 1).let { (cx, cy) ->
            pIcoTexte.color = when { e.reseau.isEmpty() -> Couleurs.DISCRET; e.donneesMobiles -> Couleurs.BLANC; else -> Couleurs.GRIS }
            // Type inconnu mais du signal = données mobiles au repos (en Wi-Fi) : case vide, comme Android.
            val t = e.reseau.ifEmpty { if (e.signal > 0) "" else "--" }
            c.drawText(t, cx, sol, pIcoTexte) // chiffres et capitales : rien sous la ligne de base
        }
        // 5. Barres de signal (0 à 4)
        centre(1, 1).let { (cx, cy) ->
            val l = dp(3f); val esp = dp(2f)
            val bas = sol
            var x = cx - (4 * l + 3 * esp) / 2f
            for (i in 0 until 4) {
                pIcoPlein.color = if (i < e.signal) Couleurs.BLANC else Couleurs.CHARBON
                c.drawRect(x, bas - dp(5f + 4f * i), x + l, bas, pIcoPlein)
                x += l + esp
            }
        }
        // 6. Wi-Fi : trois arcs et un point
        centre(2, 1).let { (cx, cy) ->
            val col = if (e.wifi == 2) Couleurs.BLANC else Couleurs.CHARBON
            pIco.color = col; pIcoPlein.color = col
            val bas = sol - dp(1.5f) // centre du point : son bas touche le sol
            for (r in listOf(4f, 8f, 12f)) {
                val rr = dp(r)
                c.drawArc(RectF(cx - rr, bas - rr, cx + rr, bas + rr), 225f, 90f, false, pIco)
            }
            c.drawCircle(cx, bas, dp(1.5f), pIcoPlein)
        }
    }

    // --- Lecteur d'écran (TalkBack) : la description en coulisse de ce qui est dessiné. Rien ne change à l'écran.
    private fun etatParle(e: Etat): String = buildList {
        add(if (e.wifi == 2) context.getString(R.string.ac_wifi_on) else context.getString(R.string.ac_wifi_off))
        add(if (e.reseau.isEmpty()) context.getString(R.string.ac_pas_reseau) else context.getString(R.string.ac_reseau, e.reseau, e.signal) + if (e.donneesMobiles) context.getString(R.string.ac_donnees) else "")
        add(when (e.bluetooth) { 2 -> context.getString(R.string.ac_bt_connecte); 1 -> context.getString(R.string.ac_bt_active); else -> context.getString(R.string.ac_bt_off) })
        if (e.vpn) add(context.getString(R.string.ac_vpn))
        if (e.tailscale) add(context.getString(R.string.ac_tailscale))
    }.joinToString(", ")

    private fun zonesAccessibles(): List<Zone> = buildList {
        val gauche = width - marge - dp(130f)
        add(Zone(RectF(marge, dp(55f), gauche, dp(122f)), context.getString(R.string.ac_heure, heure),
            toucher = { ouvrirHorloge() }, appuiLong = { ouvrirOptions() }, nomAppuiLong = context.getString(R.string.p_options_parle)))
        add(Zone(RectF(marge, dp(122f), gauche, dp(158f)), date.lowercase() + context.getString(R.string.ac_agenda), toucher = { ouvrirAgenda() }))
        add(Zone(RectF(gauche, dp(37f), width - marge, dp(142f)), etatParle(etat ?: Etat()) + ". " + context.getString(R.string.p_panneau_parle), toucher = { toucherGrille() }))
        meteo?.let { m ->
            val fin = if (lecture != null) debutLectureX - dp(8f) else gauche
            add(Zone(RectF(marge, yMeteo - dp(30f), fin, yMeteo + dp(10f)),
                context.getString(R.string.ac_meteo, Math.round(m.temperature)) + (m.ressenti?.let { context.getString(R.string.ac_meteo_ressenti, Math.round(it)) } ?: ""), toucher = { ouvrirMeteo() }))
        }
        lecture?.let { l ->
            val haut = yMeteo - dp(30f); val bas = yMeteo + dp(14f)
            add(Zone(RectF(debutLectureX - dp(8f), haut, xPause - dp(20f), bas), context.getString(R.string.ac_lecture, l.titre) + if (l.artiste.isNotEmpty()) ", ${l.artiste}" else "", toucher = { surLecture(2) }))
            add(Zone(RectF(xPause - dp(20f), haut, xSuivant - dp(20f), bas), if (l.enLecture) context.getString(R.string.ac_pause) else context.getString(R.string.ac_lire), toucher = { surLecture(0) }))
            add(Zone(RectF(xSuivant - dp(20f), haut, width.toFloat(), bas), context.getString(R.string.ac_suivant), toucher = { surLecture(1) }))
        }
        if (meteo == null) inviteMeteo?.let { t ->
            add(Zone(RectF(marge, yMeteo - dp(30f), if (lecture != null) debutLectureX - dp(8f) else gauche, yMeteo + dp(10f)), t, toucher = { surInvite(0) }))
        }
        if (rendezVous == null) inviteAgenda?.let { t ->
            add(Zone(RectF(marge, yAgenda - dp(16f), if (rdvSurLigne1 && lecture != null) debutLectureX - dp(8f) else gauche, yAgenda + dp(10f)), t, toucher = { surInvite(1) }))
        }
        rendezVous?.let { r ->
            add(Zone(RectF(marge, yAgenda - dp(16f), if (rdvSurLigne1 && lecture != null) debutLectureX - dp(8f) else gauche, yAgenda + dp(10f)), context.getString(R.string.ac_rdv, r.quand(context).lowercase(), r.titre), toucher = { ouvrirRendezVous(r) }))
        }
        val yAlerte = RectF(0f, hautListe - dp(38f), zoneTambourX, hautListe)
        dossier?.let { d -> add(Zone(yAlerte, context.getString(R.string.ac_retour_dossier, d.mot), toucher = { fermerDossier() })) }
        for ((x1, x2, action) in zonesAlerte) add(Zone(RectF(x1, yAlerte.top, x2, yAlerte.bottom), context.getString(R.string.ac_relancer_parle) + " " + aRelancer().firstOrNull { it.second === action }?.first.orEmpty().lowercase(java.util.Locale.FRENCH), toucher = action))
        for ((i, en) in entrees.withIndex()) {
            val haut = hautListe + i * hLigne - defilReel
            if (haut + hLigne <= hautListe || haut >= basListe) continue
            val nb = badge(en)
            val texte = "${i + 1}, ${en.mot.lowercase(java.util.Locale.FRENCH)}" +
                (if (en.estDossier) context.getString(R.string.ac_dossier) else "") +
                (if (!presente(en)) context.getString(R.string.ac_absente) else "") +
                (if (nb > 0) context.resources.getQuantityString(R.plurals.ac_non_lus, nb, nb) else "")
            add(Zone(RectF(0f, maxOf(haut, hautListe), zoneTambourX, minOf(haut + hLigne, basListe)), texte,
                toucher = { lancerSiPresente(i) }, appuiLong = { editer(i) }, nomAppuiLong = context.getString(R.string.g_modifier_parle)))
        }
        val hAj = hautListe + entrees.size * hLigne - defilReel
        if (hAj + hLigne > hautListe && hAj < basListe)
            add(Zone(RectF(0f, maxOf(hAj, hautListe), zoneTambourX, minOf(hAj + hLigne, basListe)), context.getString(R.string.ac_ajouter_parle), toucher = { ajouter() }))
    }

    private val acces = Accessible(this, ::zonesAccessibles) { sens ->
        val parPage = maxOf(1, ((basListe - hautListe) / hLigne).toInt() - 1)
        val avant = selection
        val cibleI = (avant + sens * parPage).coerceIn(0, maxOf(0, entrees.size - 1))
        if (cibleI == avant) false else { allerA(cibleI); true }
    }
    override fun getAccessibilityNodeProvider() = acces
    override fun dispatchHoverEvent(e: MotionEvent) = acces.survol(e) || super.dispatchHoverEvent(e)

    // --- Dessin
    override fun onDraw(c: Canvas) {
        acces.dessine()
        c.drawColor(Couleurs.FOND)

        // Horloge, date, petit trait rouge
        // Tout le bloc du haut remonté de 18 dp : l'horloge reste sous la caméra (132 px).
        val yHeure = dp(110f)
        c.drawText(heure, marge - dp(3f), yHeure, pHeure)
        c.drawText(date, marge, yHeure + dp(34f), pDate)
        c.drawRect(marge, yHeure + dp(54f), marge + dp(28f), yHeure + dp(56f), pTrait)
        meteo?.let { dessinerMeteo(c, it) } ?: inviteMeteo?.let { finMeteoX = dessinerInvite(c, it, yMeteo) }
        lecture?.let { dessinerLecture(c, it) }
        rendezVous?.let { dessinerRendezVous(c, it) } ?: inviteAgenda?.let { dessinerInvite(c, it, yAgenda) }

        dessinerGrille(c)
        // Alerte de relance : "RELANCER  › TAILSCALE  › SHIZUKU", chaque mot ouvre l'appli concernée.
        // Transition des dossiers : tout ce qui est sous la météo glisse et apparaît ensemble.
        val calque = if (entreeListe < 1f) c.saveLayerAlpha(0f, hautListe - dp(45f), width.toFloat(), height.toFloat(), (255 * entreeListe).toInt()) else -1
        if (calque >= 0) c.translate((1f - entreeListe) * dp(28f) * sensEntree, 0f)
        zonesAlerte.clear()
        // Dossier ouvert : son nom à la place de l'alerte, toucher = revenir à la liste principale.
        dossier?.let {
            pAlerte.color = Couleurs.SELECTION
            c.drawText("‹  ${it.mot}", marge, yTexteAlerte, pAlerte)
        }
        val relancer = aRelancer()
        if (relancer.isNotEmpty()) {
            val y = yTexteAlerte
            pAlerte.color = Couleurs.GRIS
            c.drawText(context.getString(R.string.ac_relancer), marge, y, pAlerte)
            var x = marge + pAlerte.measureText(context.getString(R.string.ac_relancer)) + dp(18f)
            pAlerte.color = Couleurs.SELECTION
            for ((nom, action) in relancer) {
                val t = "› $nom"
                val l = pAlerte.measureText(t)
                c.drawText(t, x, y, pAlerte)
                zonesAlerte += Triple(x - dp(9f), x + l + dp(9f), action)
                x += l + dp(18f)
            }
        }

        // Liste
        val sel = selection
        val fm = pMot.fontMetrics
        c.save()
        c.clipRect(0f, hautListe, zoneTambourX, basListe)
        for ((i, en) in entrees.withIndex()) {
            val haut = hautListe + i * hLigne - defilReel
            if (haut + hLigne < hautListe || haut > basListe) continue
            if (i == ligneVue) c.drawRect(0f, haut, zoneTambourX, haut + hLigne, pAppui)
            if (i == eclatLigne && eclat > 0f) {
                pAppui.alpha = (255 * eclat).toInt(); c.drawRect(0f, haut, zoneTambourX, haut + hLigne, pAppui); pAppui.alpha = 255
            }
            val base = haut + hLigne / 2f - (fm.ascent + fm.descent) / 2f
            val ok = presente(en)
            val active = i == sel
            pNum.color = if (active) Couleurs.SELECTION else Couleurs.DISCRET
            pMot.color = when {
                !ok -> Couleurs.DISCRET
                active || i == ligneVue -> Couleurs.BLANC
                else -> Couleurs.GRIS
            }
            c.drawText("%02d".format(i + 1), marge, base, pNum)
            c.drawText(en.mot, marge + dp(40f), base, pMot)
            var finMot = marge + dp(40f) + pMot.measureText(en.mot)
            if (en.estDossier) {
                val couleur = pMot.color
                pMot.color = if (active) Couleurs.SELECTION else Couleurs.DISCRET
                c.drawText("›", marge + dp(40f) + pMot.measureText(en.mot + " "), base, pMot)
                finMot = marge + dp(40f) + pMot.measureText(en.mot + " ›")
                pMot.color = couleur
            }
            // Badge : nombre de messages non lus, en rouge, juste après le nom.
            val nb = badge(en)
            if (nb > 0) {
                pBadge.typeface = mono
                c.drawText(if (nb > 99) "99+" else nb.toString(), finMot + dp(12f), base, pBadge)
            }
        }
        // Dernière ligne : "+ AJOUTER", discrète.
        run {
            val i = entrees.size
            val haut = hautListe + i * hLigne - defilReel
            if (haut + hLigne >= hautListe && haut <= basListe) {
                if (i == ligneVue) c.drawRect(0f, haut, zoneTambourX, haut + hLigne, pAppui)
                val base = haut + hLigne / 2f - (fm.ascent + fm.descent) / 2f
                pNum.color = Couleurs.GRIS
                pMot.color = if (i == ligneVue) Couleurs.BLANC else Couleurs.GRIS
                c.drawText(" +", marge, base, pNum)
                c.drawText(context.getString(R.string.ac_ajouter), marge + dp(40f), base, pMot)
            }
        }
        c.restore()

        // Tambour : chaque chiffre est posé sur un cylindre, il rapetisse et s'estompe en s'éloignant.
        for (i in entrees.indices) {
            val ecart = i * pas - decalage
            val angle = ecart / rayon
            if (abs(angle) > 1.45f) continue
            val y = centreTambourY + rayon * sin(angle)
            val k = cos(angle)
            val centre = abs(ecart) < pas / 2f
            pTambour.textSize = dp(22f) * (0.55f + 0.45f * k)
            pTambour.color = if (centre) Couleurs.SELECTION else Couleurs.GRIS
            // Le tambour ne monte pas plus haut que la liste :
            // les chiffres s'estompent en approchant du haut de la liste, comme la première ligne.
            val bord = ((y - hautListe) / dp(22f)).coerceIn(0f, 1f)
            if (bord <= 0f) continue
            pTambour.alpha = ((if (centre) 255f else 255 * k * k * 0.8f) * bord).toInt()
            val tfm = pTambour.fontMetrics
            c.save()
            c.scale(1f, k.coerceAtLeast(0.2f), centreTambourX, y)
            c.drawText("%02d".format(i + 1), centreTambourX, y - (tfm.ascent + tfm.descent) / 2f, pTambour)
            c.restore()
        }
        // Les deux petites barres, fixes, au-dessus et en dessous du chiffre sélectionné
        val l = dp(13f)
        val ecartBarre = pas * 0.48f
        c.drawLine(centreTambourX - l, centreTambourY - ecartBarre, centreTambourX + l, centreTambourY - ecartBarre, pBarre)
        c.drawLine(centreTambourX - l, centreTambourY + ecartBarre, centreTambourX + l, centreTambourY + ecartBarre, pBarre)
        if (calque >= 0) c.restoreToCount(calque)
    }
}
