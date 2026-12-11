package app.sakixi

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs

/**
 * Le panneau de contrôle SAKIΞ (maquette B, choisie) : grille 3 × 3 de cases à traits fins,
 * puis deux curseurs (luminosité, volume). Case active = cadre rouge laque, nom blanc, état rouge.
 * Toucher = basculer. Appui long = ouvrir le réglage Android. Retour (ou toucher l'en-tête) = fermer.
 *
 * MODIFIER (sous la grille, comme Android) : on modifie le panneau dans le panneau.
 * Glisser une case = la déplacer ; la toucher = la ranger dans la réserve ; toucher une case de la réserve =
 * l'ajouter à la fin. FINI (ou Retour) enregistre.
 */
@SuppressLint("ViewConstructor")
class Panneau(
    context: Context,
    private val reglages: Reglages,
    private val mono: Typeface,
    private val shizukuOk: () -> Boolean,
    private val basculer: (Tuile) -> Unit,
    private val ouvrirReglage: (Tuile) -> Unit,
    private val ouvrirShizuku: () -> Unit,
    private val fermer: () -> Unit,
) : View(context) {

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d
    /** Taille de texte qui suit le réglage d'Android, plafonnée à +30 % (voir TexteSysteme). */
    private fun sp(v: Float) = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
    var ouvrirOptions: () -> Unit = {}
    var heure = ""
        set(v) { field = v; invalidate() }

    /** Les cases affichées, dans l'ordre. */
    /** Une case qui dépend d'une appli n'existe que si l'appli est là. */
    private fun disponible(t: Tuile) = t != Tuile.SHAZAM ||
        context.packageManager.getLaunchIntentForPackage("com.shazam.android") != null
    private var shazamLa = disponible(Tuile.SHAZAM)
    // Toutes les cases choisies (Shazam compris, même désinstallé : il reviendra à sa place s'il revient).
    private val choisies: MutableList<Tuile> = ChoixTuiles.lire(context)
    // Les cases affichées : celles qui sont disponibles.
    private val tuiles: MutableList<Tuile> = choisies.filter { disponible(it) }.toMutableList()
    private val reserve get() = Tuile.entries.filter { it !in tuiles && disponible(it) }

    /** À chaque ouverture : Shazam installé ou retiré depuis ? */
    fun relire() {
        val la = disponible(Tuile.SHAZAM)
        if (la == shazamLa) return
        shazamLa = la
        choisies.clear(); choisies += ChoixTuiles.lire(context)
        tuiles.clear(); tuiles += choisies.filter { disponible(it) }
        invalidate()
    }

    /** Enregistre l'ordre affiché ; une case masquée (appli absente) garde sa place dans le choix. */
    private fun garder() {
        val masquees = choisies.filter { !disponible(it) && it !in tuiles }
        choisies.clear(); choisies += tuiles; choisies += masquees
        ChoixTuiles.garder(context, choisies)
    }
    var modifier = false
        private set
    fun commencerModif() { modifier = true; invalidate() }
    fun finirModif() { modifier = false; glisse = -1; garder(); invalidate() }
    // Glisser une case en mode MODIFIER
    private var glisse = -1
    private var glisseX = 0f; private var glisseY = 0f

    private val marge = dp(28f)
    private val ecart = dp(8f)
    private val hCase = dp(78f)
    private val yGrille = dp(150f)

    private val pTitre = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(15f); letterSpacing = 0.08f; color = Couleurs.BLANC }
    private val pHeure = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = dp(15f); color = Couleurs.GRIS; textAlign = Paint.Align.RIGHT }
    private val pTrait = Paint().apply { color = Couleurs.LAQUE }
    private val pCadre = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1f) }
    private val pFond = Paint().apply { color = Couleurs.SANG }
    private val pNom = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = dp(12.5f); letterSpacing = 0.06f }
    private val pSous = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = dp(13f); letterSpacing = 0.06f }
    private val pLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(12f); letterSpacing = 0.1f; color = Couleurs.GRIS }
    private val pLigne = Paint().apply { strokeWidth = dp(1f) }
    private val pCurseur = Paint().apply { color = Couleurs.SELECTION }
    private val pAlerte = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(12f); letterSpacing = 0.1f; color = Couleurs.SELECTION }

    private val lCase get() = (width - 2 * marge - 2 * ecart) / 3f
    private fun caseX(i: Int) = marge + (i % 3) * (lCase + ecart)
    private fun caseY(i: Int) = yGrille + (i / 3) * (hCase + ecart)
    private val yFinGrille get() = if (tuiles.isEmpty()) yGrille else caseY(tuiles.size - 1) + hCase
    private val yModifier get() = yFinGrille + dp(30f)
    // Mode MODIFIER : la réserve sous la grille
    private val yReserve get() = yFinGrille + dp(100f)
    private fun reserveY(i: Int) = yReserve + (i / 3) * (hCase + ecart)
    private val yLum get() = yFinGrille + dp(64f)
    private val yVol get() = yLum + dp(72f)
    // Deux vrais boutons sous le volume, cadre fin comme les cases.
    private val hBouton = dp(52f)
    private val yBoutonOptions get() = yVol + dp(40f)
    private val yBoutonModifier get() = yBoutonOptions + hBouton + ecart
    private val yAlerte get() = yBoutonModifier + hBouton + dp(40f)
    private var boutonAppuye = 0   // 1 options, 2 modifier
    private fun boutonA(y: Float) = when {
        y >= yBoutonOptions && y <= yBoutonOptions + hBouton -> 1
        y >= yBoutonModifier && y <= yBoutonModifier + hBouton -> 2
        else -> 0
    }

    private fun caseA(x: Float, y: Float): Int {
        for (i in tuiles.indices) if (x >= caseX(i) && x <= caseX(i) + lCase && y >= caseY(i) && y <= caseY(i) + hCase) return i
        return -1
    }
    private fun caseReserveA(x: Float, y: Float): Int {
        for (i in reserve.indices) if (x >= caseX(i) && x <= caseX(i) + lCase && y >= reserveY(i) && y <= reserveY(i) + hCase) return i
        return -1
    }
    /** La place la plus proche du doigt, pour une case qu'on fait glisser. */
    private fun placeA(x: Float, y: Float): Int {
        val col = ((x - marge) / (lCase + ecart)).toInt().coerceIn(0, 2)
        val ligne = ((y - yGrille) / (hCase + ecart)).toInt().coerceAtLeast(0)
        return (ligne * 3 + col).coerceIn(0, tuiles.size - 1)
    }

    // --- Doigt
    private val seuil = maxOf(ViewConfiguration.get(context).scaledTouchSlop.toFloat(), dp(10f))
    private var appuyee = -1
    private var curseur = 0          // 0 aucun, 1 luminosité, 2 volume
    private var departX = 0f; private var departY = 0f
    private var bouge = false
    private var longFait = false
    private val appuiLong = Runnable {
        if (appuyee >= 0 && !bouge) {
            longFait = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            ouvrirReglage(tuiles[appuyee])
            appuyee = -1; invalidate()
        }
    }
    private var lumAffichee = -1f
    private var volAffiche = -1f
    // Ce que dessine le curseur hors du doigt : il rejoint la vraie valeur en glissant, jamais d'un coup
    // (la vraie luminosité arrive de Shizuku un instant après l'ouverture ; le volume bouge aux boutons).
    private var lumDessin = -1f
    private var volDessin = -1f
    private fun rejoindre(actuel: Float, cible: Float): Float {
        if (actuel < 0f || abs(cible - actuel) < 0.002f) return cible
        postInvalidateOnAnimation()
        return actuel + (cible - actuel) * 0.22f
    }

    private fun fraction(x: Float) = ((x - marge) / (width - 2 * marge)).coerceIn(0f, 1f)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (modifier) return toucherModif(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                departX = e.x; departY = e.y; bouge = false; longFait = false
                appuyee = caseA(e.x, e.y)
                curseur = when {
                    abs(e.y - yLum) < dp(24f) -> 1
                    abs(e.y - yVol) < dp(24f) -> 2
                    else -> 0
                }
                if (appuyee >= 0) postDelayed(appuiLong, ViewConfiguration.getLongPressTimeout().toLong())
                if (curseur != 0) glisserCurseur(e.x, false)
                boutonAppuye = if (appuyee < 0 && curseur == 0) boutonA(e.y) else 0
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (!bouge && (abs(e.x - departX) > seuil || abs(e.y - departY) > seuil)) {
                    bouge = true
                    if (appuyee >= 0) { removeCallbacks(appuiLong); appuyee = -1; invalidate() }
                    if (boutonAppuye != 0) { boutonAppuye = 0; invalidate() }
                }
                if (curseur != 0) glisserCurseur(e.x, false)
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(appuiLong)
                when {
                    curseur != 0 -> glisserCurseur(e.x, true)
                    appuyee >= 0 && !bouge && !longFait -> {
                        performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                        basculer(tuiles[appuyee])
                    }
                    !bouge && boutonAppuye == 1 -> { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); ouvrirOptions() }
                    !bouge && boutonAppuye == 2 -> { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); commencerModif() }
                    !bouge && e.y < yGrille - dp(10f) -> fermer()
                    !bouge && !shizukuOk() && abs(e.y - yAlerte) < dp(24f) -> ouvrirShizuku()
                }
                appuyee = -1; curseur = 0; boutonAppuye = 0
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(appuiLong); appuyee = -1; curseur = 0; boutonAppuye = 0; invalidate() }
        }
        return true
    }

    private var reserveAppuyee = -1
    private fun toucherModif(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                departX = e.x; departY = e.y; bouge = false
                appuyee = caseA(e.x, e.y); reserveAppuyee = if (appuyee < 0) caseReserveA(e.x, e.y) else -1
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (!bouge && (abs(e.x - departX) > seuil || abs(e.y - departY) > seuil)) {
                    bouge = true
                    if (appuyee >= 0) { glisse = appuyee; performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK) }
                    reserveAppuyee = -1
                }
                if (glisse >= 0) {
                    glisseX = e.x; glisseY = e.y
                    val cible = placeA(e.x, e.y)
                    if (cible != glisse) {   // les autres cases se décalent pour lui faire place
                        tuiles.add(cible, tuiles.removeAt(glisse)); glisse = cible
                        performHapticFeedback(HapticFeedbackConstants.SEGMENT_FREQUENT_TICK)
                    }
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                when {
                    glisse >= 0 -> garder()
                    !bouge && e.y < yGrille - dp(10f) && e.x > width / 2f -> { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); finirModif() }
                    !bouge && appuyee >= 0 && tuiles.size > 1 -> {   // toucher = ranger dans la réserve (il en reste toujours une)
                        performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); tuiles.removeAt(appuyee); garder()
                    }
                    !bouge && reserveAppuyee >= 0 && tuiles.size < ChoixTuiles.MAX -> {
                        performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); tuiles += reserve[reserveAppuyee]; garder()
                    }
                }
                glisse = -1; appuyee = -1; reserveAppuyee = -1; invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { glisse = -1; appuyee = -1; reserveAppuyee = -1; garder(); invalidate() }
        }
        return true
    }

    private fun glisserCurseur(x: Float, final: Boolean) {
        val f = fraction(x)
        if (curseur == 1) { lumAffichee = f; reglages.reglerLuminosite(f, final) }
        else { volAffiche = f; reglages.reglerVolume(f) }
        if (final) { lumAffichee = -1f; volAffiche = -1f }
        invalidate()
    }

    // --- Lecteur d'écran (TalkBack) : description en coulisse, rien ne change à l'écran.
    private fun parle(t: Tuile) = when (t) {
        Tuile.WIFI -> context.getString(R.string.parle_wifi); Tuile.DONNEES -> context.getString(R.string.parle_donnees); Tuile.BLUETOOTH -> context.getString(R.string.parle_bluetooth); Tuile.AVION -> context.getString(R.string.parle_avion)
        Tuile.TORCHE -> context.getString(R.string.parle_torche); Tuile.NPD -> context.getString(R.string.parle_npd); Tuile.ROTATION -> context.getString(R.string.parle_rotation)
        Tuile.POSITION -> context.getString(R.string.parle_position); Tuile.SHAZAM -> context.getString(R.string.parle_shazam); Tuile.ECO -> context.getString(R.string.parle_eco)
        Tuile.CALCULATRICE -> context.getString(R.string.parle_calculatrice); Tuile.MINUTEUR -> context.getString(R.string.parle_minuteur)
    }
    private fun zonesAccessibles(): List<Zone> = buildList {
        val yTitre = dp(84f)
        val bandeau = RectF(0f, yTitre - dp(30f), width.toFloat(), yGrille - dp(10f))
        add(Zone(RectF(marge, bandeau.top, width / 2f, bandeau.bottom), if (modifier) context.getString(R.string.p_modifier_panneau_parle) else context.getString(R.string.p_panneau_parle), titre = true))
        if (modifier) {
            add(Zone(RectF(width / 2f, bandeau.top, width.toFloat(), bandeau.bottom), context.getString(R.string.fini_parle), toucher = { finirModif() }))
            for ((i, t) in tuiles.withIndex()) {
                add(Zone(RectF(caseX(i), caseY(i), caseX(i) + lCase, caseY(i) + hCase), context.getString(R.string.p_place, parle(t), i + 1),
                    toucher = if (tuiles.size > 1) ({ tuiles.removeAt(i); garder(); invalidate() }) else null,
                    appuiLong = if (i > 0) ({ tuiles.add(i - 1, tuiles.removeAt(i)); garder(); invalidate() }) else null,
                    nomAppuiLong = context.getString(R.string.p_avancer)))
            }
            for ((i, t) in reserve.withIndex()) {
                add(Zone(RectF(caseX(i), reserveY(i), caseX(i) + lCase, reserveY(i) + hCase), context.getString(R.string.p_reserve_parle, parle(t)),
                    toucher = if (tuiles.size < ChoixTuiles.MAX) ({ tuiles += t; garder(); invalidate() }) else null))
            }
            return@buildList
        }
        add(Zone(RectF(width / 2f, bandeau.top, width.toFloat(), bandeau.bottom), context.getString(R.string.fermer_parle), toucher = { fermer() }))
        for ((i, t) in tuiles.withIndex()) {
            val r = RectF(caseX(i), caseY(i), caseX(i) + lCase, caseY(i) + hCase)
            if (t.outil) add(Zone(r, parle(t), toucher = { basculer(t) }))
            else add(Zone(r, parle(t), toucher = { basculer(t) }, coche = reglages.lire(t),
                appuiLong = { ouvrirReglage(t) }, nomAppuiLong = context.getString(R.string.p_ouvrir_reglage)))
        }
        add(Zone(RectF(marge, yLum - dp(30f), width - marge, yLum + dp(24f)), context.getString(R.string.p_luminosite_parle), valeur = reglages.luminosite(),
            regler = { sens -> reglages.reglerLuminosite((reglages.luminosite() + sens * 0.1f).coerceIn(0f, 1f), true); invalidate() }))
        add(Zone(RectF(marge, yVol - dp(30f), width - marge, yVol + dp(24f)), context.getString(R.string.p_volume_parle), valeur = reglages.volume(),
            regler = { sens -> reglages.reglerVolume((reglages.volume() + sens * 0.1f).coerceIn(0f, 1f)); invalidate() }))
        add(Zone(RectF(marge, yBoutonOptions, width - marge, yBoutonOptions + hBouton), context.getString(R.string.p_options_parle), toucher = { ouvrirOptions() }))
        add(Zone(RectF(marge, yBoutonModifier, width - marge, yBoutonModifier + hBouton), context.getString(R.string.p_modifier_panneau_parle), toucher = { commencerModif() }))
        if (!shizukuOk()) add(Zone(RectF(marge, yAlerte - dp(24f), width - marge, yAlerte + dp(24f)), context.getString(R.string.p_shizuku_parle), toucher = { ouvrirShizuku() }))
    }
    private val acces = Accessible(this, ::zonesAccessibles)
    override fun getAccessibilityNodeProvider() = acces
    override fun dispatchHoverEvent(e: MotionEvent) = acces.survol(e) || super.dispatchHoverEvent(e)

    override fun onDraw(c: Canvas) {
        acces.dessine()
        c.drawColor(Couleurs.FOND)
        val yTitre = dp(84f)
        c.drawText(if (modifier) context.getString(R.string.p_modifier_panneau) else context.getString(R.string.p_panneau), marge, yTitre, pTitre)
        // FERMER en rouge à droite, comme les OPTIONS.
        // L'heure reste visible dans la barre d'Android, juste au-dessus.
        if (modifier) c.drawText(context.getString(R.string.fini), width - marge, yTitre, pFini) else c.drawText(context.getString(R.string.fermer), width - marge, yTitre, pFermer)
        c.drawRect(marge, yTitre + dp(18f), marge + dp(28f), yTitre + dp(20f), pTrait)
        if (modifier) { dessinerModif(c); return }

        for ((i, t) in tuiles.withIndex()) {
            val x = caseX(i); val y = caseY(i)
            val actif = reglages.lire(t)
            // Case enfoncée : légèrement réduite (0,97) autour de son centre, la case "répond" sous le doigt.
            val enfoncee = i == appuyee
            if (enfoncee) { c.save(); c.scale(0.97f, 0.97f, x + lCase / 2f, y + hCase / 2f) }
            if (i == appuyee) c.drawRect(x, y, x + lCase, y + hCase, pFond)
            pCadre.color = if (actif) Couleurs.LAQUE else Couleurs.CHARBON
            val m = pCadre.strokeWidth / 2f
            c.drawRect(x + m, y + m, x + lCase - m, y + hCase - m, pCadre)
            pNom.color = if (actif || i == appuyee) Couleurs.BLANC else Couleurs.GRIS
            c.drawText(context.getString(t.nom), x + dp(10f), y + dp(22f), pNom)
            pSous.color = if (actif) Couleurs.SELECTION else Couleurs.DISCRET
            val etat = when { t == Tuile.SHAZAM -> context.getString(R.string.p_ecouter); t.outil -> context.getString(R.string.p_ouvrir); actif -> "ON"; else -> "OFF" }
            c.drawText(etat, x + dp(10f), y + hCase - dp(12f), pSous)
            if (enfoncee) c.restore()
        }

        lumDessin = if (lumAffichee >= 0) lumAffichee else rejoindre(lumDessin, reglages.luminosite())
        volDessin = if (volAffiche >= 0) volAffiche else rejoindre(volDessin, reglages.volume())
        dessinerCurseur(c, context.getString(R.string.p_luminosite), yLum, lumDessin)
        dessinerCurseur(c, context.getString(R.string.p_volume), yVol, volDessin)
        dessinerBouton(c, context.getString(R.string.p_options), yBoutonOptions, boutonAppuye == 1)
        dessinerBouton(c, context.getString(R.string.p_modifier_panneau), yBoutonModifier, boutonAppuye == 2)

        if (!shizukuOk()) c.drawText(context.getString(R.string.p_shizuku), marge, yAlerte, pAlerte)
    }

    private val pFermer = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(12f); letterSpacing = 0.12f; color = Couleurs.SELECTION; textAlign = Paint.Align.RIGHT }
    private val pFini = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(15f); letterSpacing = 0.08f; color = Couleurs.SELECTION; textAlign = Paint.Align.RIGHT }
    private val pModifier = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(11f); letterSpacing = 0.12f; color = Couleurs.GRIS; textAlign = Paint.Align.RIGHT }
    private val pPointille = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = dp(1f); color = Couleurs.CHARBON
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(dp(4f), dp(4f)), 0f)
    }

    /** Une case en mode MODIFIER : nom seul, cadre fin (pointillé pour la réserve). */
    private fun caseModif(c: Canvas, t: Tuile, x: Float, y: Float, reserveCase: Boolean, active: Boolean) {
        val m = pCadre.strokeWidth / 2f
        if (active) c.drawRect(x, y, x + lCase, y + hCase, pFond)
        if (reserveCase) c.drawRect(x + m, y + m, x + lCase - m, y + hCase - m, pPointille)
        else { pCadre.color = if (active) Couleurs.LAQUE else Couleurs.GRIS; c.drawRect(x + m, y + m, x + lCase - m, y + hCase - m, pCadre) }
        pNom.color = if (reserveCase) Couleurs.GRIS else Couleurs.BLANC
        c.drawText(context.getString(t.nom), x + dp(10f), y + dp(22f), pNom)
        pSous.color = Couleurs.DISCRET
        c.drawText(if (reserveCase) "+" else "×", x + dp(10f), y + hCase - dp(12f), pSous)
    }

    private fun dessinerModif(c: Canvas) {
        for ((i, t) in tuiles.withIndex()) if (i != glisse) caseModif(c, t, caseX(i), caseY(i), false, i == appuyee && !bouge)
        c.drawText(context.getString(R.string.p_aide_modif), marge, yModifier, pLabel)
        c.drawText(context.getString(R.string.p_reserve), marge, yReserve - dp(16f), pLabel)
        val r = reserve
        if (r.isEmpty()) c.drawText(context.getString(R.string.p_vide), marge, yReserve + dp(20f), pModifier.apply { textAlign = Paint.Align.LEFT })
        pModifier.textAlign = Paint.Align.RIGHT
        for ((i, t) in r.withIndex()) caseModif(c, t, caseX(i), reserveY(i), true, i == reserveAppuyee)
        // La case qu'on glisse, au-dessus de tout, sous le doigt (légèrement agrandie : on la « tient »).
        if (glisse in tuiles.indices) {
            val x = glisseX - lCase / 2f; val y = glisseY - hCase / 2f
            c.save(); c.scale(1.05f, 1.05f, glisseX, glisseY)
            c.drawRect(x, y, x + lCase, y + hCase, Paint().apply { color = Couleurs.FOND })
            caseModif(c, tuiles[glisse], x, y, false, true)
            c.restore()
        }
    }

    private fun dessinerBouton(c: Canvas, texte: String, y: Float, appuye: Boolean) {
        val m = pCadre.strokeWidth / 2f
        if (appuye) { c.save(); c.scale(0.98f, 0.98f, width / 2f, y + hBouton / 2f); c.drawRect(marge, y, width - marge, y + hBouton, pFond) }
        pCadre.color = Couleurs.GRIS
        c.drawRect(marge + m, y + m, width - marge - m, y + hBouton - m, pCadre)
        pNom.color = Couleurs.BLANC
        val base = y + hBouton / 2f - (pNom.descent() + pNom.ascent()) / 2f
        c.drawText(texte, marge + dp(14f), base, pNom)
        pNom.textAlign = Paint.Align.RIGHT; pNom.color = Couleurs.SELECTION
        c.drawText("›", width - marge - dp(14f), base, pNom)
        pNom.textAlign = Paint.Align.LEFT
        if (appuye) c.restore()
    }

    private fun dessinerCurseur(c: Canvas, nom: String, y: Float, f: Float) {
        c.drawText(nom, marge, y - dp(18f), pLabel)
        val larg = width - 2 * marge
        pLigne.color = Couleurs.CHARBON; c.drawLine(marge, y, marge + larg, y, pLigne)
        pLigne.color = Couleurs.BLANC; c.drawLine(marge, y, marge + larg * f, y, pLigne)
        val cx = marge + larg * f
        c.drawRect(cx - dp(1.5f), y - dp(9f), cx + dp(1.5f), y + dp(9f), pCurseur)
    }
}
