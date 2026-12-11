package app.sakixi

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Les options de Saki, gardées sur le téléphone (rien ne sort). */
object Choix {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("sakixi", Context.MODE_PRIVATE)
    fun meteo(ctx: Context) = prefs(ctx).getBoolean("opt_meteo", true)
    /** Même règle que SHAZAM : Breezy absent = météo invisible, réglage compris. Le choix est gardé pour son retour. */
    fun breezy(ctx: Context) = ctx.packageManager.getLaunchIntentForPackage("org.breezyweather") != null
    fun meteoVisible(ctx: Context) = meteo(ctx) && breezy(ctx)
    fun agenda(ctx: Context) = prefs(ctx).getBoolean("opt_agenda", true)
    fun heure12(ctx: Context) = prefs(ctx).getBoolean("opt_12h", false)
    fun vibrations(ctx: Context) = prefs(ctx).getBoolean("opt_vibrations", true)
    fun lecteur(ctx: Context) = prefs(ctx).getBoolean("opt_lecteur", true)
    /** Fond d'écran noir derrière Saki : JAMAIS par défaut. */
    fun fondNoir(ctx: Context) = prefs(ctx).getBoolean("opt_fond_noir", false)
    fun changer(ctx: Context, cle: String, oui: Boolean) { prefs(ctx).edit().putBoolean(cle, oui).commit() }   // écrit tout de suite : rien de perdu si Saki est tué juste après
}

/**
 * Panneau OPTIONS de Saki (appui long sur l'horloge). Tout s'applique et s'enregistre au toucher.
 * Ce qui se modifie mieux sur place n'est pas ici : les entrées (appui long sur une entrée) et,
 * bientôt, les cases du panneau de contrôle (MODIFIER dans le panneau).
 */
@SuppressLint("ViewConstructor")
class Options(ctx: Context, private val mono: Typeface, private val monoLeger: Typeface,
              private val fermerDemande: () -> Unit, private val change: () -> Unit) : LinearLayout(ctx) {
    private lateinit var ligneMeteo: View
    private lateinit var ligneNotifs: View
    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()
    val ouvert get() = visibility == VISIBLE
    private val etats = ArrayList<() -> Unit>()

    private fun etiquette(t: String) = TextView(context).apply {
        text = t; typeface = mono; textSize = 12f; letterSpacing = 0.12f; setTextColor(Couleurs.GRIS)
    }
    private fun note(t: String) = TextView(context).apply {
        text = t; typeface = mono; textSize = 11f; letterSpacing = 0.08f; setTextColor(Couleurs.GRIS); setLineSpacing(0f, 1.3f)
    }
    private fun lien(t: String, couleur: Int, faire: (() -> Unit)?) = TextView(context).apply {
        text = t; typeface = mono; textSize = 12f; letterSpacing = 0.12f; setTextColor(couleur)
        setPadding(0, dp(12f), 0, dp(12f))
        faire?.let { f -> setOnClickListener { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); f() } }
    }

    /** Une ligne « intitulé … OUI / NON » : toute la ligne bascule. */
    private fun interrupteur(intitule: String, lire: () -> Boolean, ecrire: (Boolean) -> Unit): View {
        val etat = TextView(context).apply { typeface = mono; textSize = 12f; letterSpacing = 0.12f }
        val maj = { val oui = lire(); etat.text = if (oui) "ON" else "OFF"; etat.setTextColor(if (oui) Couleurs.SELECTION else Couleurs.GRIS) }
        etats += maj
        return LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12f), 0, dp(12f))
            addView(TextView(context).apply { text = intitule; typeface = monoLeger; textSize = 18f; setTextColor(Couleurs.BLANC) }, LayoutParams(0, -2, 1f))
            addView(etat)
            setOnClickListener { ecrire(!lire()); maj(); change(); performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK) }
        }
    }

    private lateinit var chibi: android.widget.ImageView
    private lateinit var defile: ScrollView

    init {
        orientation = VERTICAL
        setBackgroundColor(Couleurs.FOND)
        isClickable = true
        visibility = GONE
        // Pas de marge en bas : l'illustration est plaquée contre le bord de l'écran, sous la barre de gestes.
        setPadding(dp(28f), dp(72f), dp(28f), 0)
        // En-tête comme le panneau de contrôle et MODIFIER : le titre à gauche (blanc, trait rouge dessous),
        // l'action à droite en rouge. « OPTIONS » gris à droite donnait envie de toucher.
        val haut = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        haut.addView(TextView(ctx).apply { text = context.getString(R.string.opt_titre); typeface = mono; textSize = 15f; letterSpacing = 0.08f; setTextColor(Couleurs.BLANC) })
        haut.addView(View(ctx), LayoutParams(0, 1, 1f))
        haut.addView(lien(context.getString(R.string.fermer), Couleurs.SELECTION) { fermerDemande() })
        addView(haut)
        addView(View(ctx).apply { setBackgroundColor(Couleurs.LAQUE) }, LayoutParams(dp(28f), dp(2f)).apply { topMargin = dp(2f) })

        val corps = LinearLayout(ctx).apply { orientation = VERTICAL }
        corps.addView(etiquette(context.getString(R.string.opt_accueil)).apply { setPadding(0, dp(32f), 0, 0) })
        ligneMeteo = interrupteur(context.getString(R.string.opt_meteo), { Choix.meteo(context) }) { Choix.changer(context, "opt_meteo", it) }
        corps.addView(ligneMeteo)
        corps.addView(interrupteur(context.getString(R.string.opt_agenda), { Choix.agenda(context) }) { Choix.changer(context, "opt_agenda", it) })
        corps.addView(interrupteur(context.getString(R.string.opt_lecteur), { Choix.lecteur(context) }) { Choix.changer(context, "opt_lecteur", it) })
        corps.addView(interrupteur(context.getString(R.string.opt_12h), { Choix.heure12(context) }) { Choix.changer(context, "opt_12h", it) })
        // Accès aux notifications pas encore accordé : proposé ici, jamais au démarrage. Disparaît une fois accordé.
        ligneNotifs = LinearLayout(ctx).apply {
            orientation = VERTICAL
            addView(lien(context.getString(R.string.opt_notifs), Couleurs.SELECTION) {
                runCatching {
                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                            android.content.ComponentName(context, Ecouteur::class.java).flattenToString()))
                }
            })
            addView(note(context.getString(R.string.opt_notifs_note)))
        }
        corps.addView(ligneNotifs)

        corps.addView(etiquette(context.getString(R.string.opt_confort)).apply { setPadding(0, dp(36f), 0, 0) })
        corps.addView(interrupteur(context.getString(R.string.opt_vibrations), { Choix.vibrations(context) }) { Choix.changer(context, "opt_vibrations", it) })

        // Fond d'écran noir : explication d'abord, puis deux touchers pour l'activer (l'ancienne image est perdue).
        corps.addView(etiquette(context.getString(R.string.opt_fond)).apply { setPadding(0, dp(36f), 0, 0) })
        corps.addView(fondNoir())
        corps.addView(note(context.getString(R.string.opt_fond_note)))

        corps.addView(etiquette(context.getString(R.string.opt_gestes)).apply { setPadding(0, dp(36f), 0, dp(8f)) })
        corps.addView(lignesGestes(context, mono, listOf(
            context.getString(R.string.g_tirer_liste) to context.getString(R.string.g_chercher),
            context.getString(R.string.g_long_entree) to context.getString(R.string.g_modifier),
            context.getString(R.string.g_long_heure) to context.getString(R.string.opt_titre),
            context.getString(R.string.g_toucher_icones) to context.getString(R.string.g_panneau),
            context.getString(R.string.g_toucher_heure) to context.getString(R.string.g_horloge),
            context.getString(R.string.g_toucher_date) to context.getString(R.string.g_agenda),
        )))

        // LANGUE : relues d'abord, puis AUTOMATIQUE.
        corps.addView(etiquette(context.getString(R.string.opt_langue)).apply { setPadding(0, dp(36f), 0, 0) })
        corps.addView(ligneLangue(context, mono, monoLeger, context.getString(R.string.langue_auto)))

        corps.addView(etiquette(context.getString(R.string.opt_apropos)).apply { setPadding(0, dp(36f), 0, dp(4f)) })
        val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty()
        corps.addView(TextView(ctx).apply {
            text = "Saki" + if (version.isNotEmpty()) "  ·  $version" else ""
            typeface = monoLeger; textSize = 18f; setTextColor(Couleurs.BLANC); setPadding(0, dp(8f), 0, dp(4f))
        })
        corps.addView(lien(context.getString(R.string.opt_par), Couleurs.GRIS) {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://sakie.me")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        })
        corps.addView(note(context.getString(R.string.opt_credits)).apply { setPadding(0, dp(4f), 0, dp(32f)) })

        // Illustration statique, coupée au milieu du short, posée tout en bas
        // du contenu : quand on arrive en bas, elle sort du bord de l'écran.
        // Le petit mot de l'autrice, juste au-dessus de l'illustration.
        corps.addView(TextView(ctx).apply {
            text = "Made with care, curiosity,\nand a little stubbornness.\nThank you for using Saki-Launcher ღ\n\n- Sakuya"
            typeface = monoLeger; textSize = 14f; setTextColor(Couleurs.BLANC); gravity = Gravity.CENTER
            setLineSpacing(dp(6f).toFloat(), 1f); setPadding(0, dp(8f), 0, dp(28f))
        }, LayoutParams(-1, -2))
        chibi = android.widget.ImageView(ctx).apply {
            setImageResource(R.drawable.chibi); adjustViewBounds = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        corps.addView(chibi, LayoutParams((resources.displayMetrics.widthPixels * 0.62f).toInt(), -2).apply { gravity = Gravity.CENTER_HORIZONTAL })

        defile = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER; addView(corps) }
        addView(defile, LayoutParams(-1, 0, 1f))
    }

    private var fondArme = false
    private fun fondNoir(): View {
        val etat = TextView(context).apply { typeface = mono; textSize = 12f; letterSpacing = 0.12f }
        val maj = {
            when {
                fondArme -> { etat.text = context.getString(R.string.confirmer); etat.setTextColor(Couleurs.SELECTION) }
                Choix.fondNoir(context) -> { etat.text = "ON"; etat.setTextColor(Couleurs.SELECTION) }
                else -> { etat.text = "OFF"; etat.setTextColor(Couleurs.GRIS) }
            }
        }
        etats += { fondArme = false; maj() }
        return LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12f), 0, dp(12f))
            addView(TextView(context).apply { text = context.getString(R.string.opt_fond_noir); typeface = monoLeger; textSize = 18f; setTextColor(Couleurs.BLANC) }, LayoutParams(0, -2, 1f))
            addView(etat)
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                if (Choix.fondNoir(context)) {
                    // Éteindre : on ne peut pas rendre l'ancienne image ; on ouvre le choix du fond d'écran d'Android.
                    Choix.changer(context, "opt_fond_noir", false); maj()
                    runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), context.getString(R.string.fond_choix)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                } else if (!fondArme) { fondArme = true; maj() }
                else {
                    fondArme = false
                    val ok = FondEcran.noir(context)
                    if (ok) Choix.changer(context, "opt_fond_noir", true)
                    maj()
                    if (!ok) android.widget.Toast.makeText(context, context.getString(R.string.fond_refus), android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }


    fun ouvrir() {
        ligneMeteo.visibility = if (Choix.breezy(context)) View.VISIBLE else View.GONE
        ligneNotifs.visibility = if (Notifs.autorise(context)) View.GONE else View.VISIBLE
        etats.forEach { it() }
        defile.scrollTo(0, 0)   // toujours depuis le haut
        visibility = VISIBLE
        alpha = 0f; translationY = dp(16f).toFloat()
        animate().alpha(1f).translationY(0f).setDuration(200).setInterpolator(COURBE).start()
    }

    fun fermer() {
        animate().cancel()
        animate().alpha(0f).setDuration(130).setInterpolator(COURBE).withEndAction { visibility = GONE }.start()
    }
}

/** Le fond d'écran d'accueil d'Android, peint du noir de Saki. Jamais l'écran verrouillé. */
object FondEcran {
    fun noir(ctx: Context): Boolean = runCatching {
        val m = ctx.resources.displayMetrics
        val b = android.graphics.Bitmap.createBitmap(m.widthPixels.coerceAtLeast(1), m.heightPixels.coerceAtLeast(1), android.graphics.Bitmap.Config.RGB_565)
        b.eraseColor(Couleurs.FOND)
        android.app.WallpaperManager.getInstance(ctx).setBitmap(b, null, true, android.app.WallpaperManager.FLAG_SYSTEM)
        true
    }.getOrDefault(false)
}
