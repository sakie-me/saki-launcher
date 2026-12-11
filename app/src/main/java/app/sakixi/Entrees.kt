package app.sakixi

/** Une ligne de l'accueil : le mot affiché, et l'appli qu'il ouvre. */
class Entree(val mot: String, val paquet: String, val enfants: MutableList<Entree>? = null) {
    /** Un dossier (ex. BANQUES) : une ligne qui ouvre une sous-liste au lieu d'une appli. */
    val estDossier get() = enfants != null
}

/**
 * Les entrées de la liste. Deux façons de les modifier :
 *  - au doigt dans le lanceur (appui long, + AJOUTER) ;
 *  - sur le PC, dans Lanceur/entrees.txt, envoyé par `appli/entrees.sh envoyer`.
 * Le téléphone garde sa copie dans  Android/data/app.sakixi/files/entrees.txt  :
 * il la réécrit à chaque changement fait au doigt, et la relit si le PC l'a remplacée.
 * Format : une ligne "MOT = paquet", dans l'ordre ; les lignes qui commencent par # sont ignorées.
 */
class Carnet(private val context: android.content.Context) {
    private val prefs = context.getSharedPreferences("sakixi", android.content.Context.MODE_PRIVATE)
    private val fichier get() = java.io.File(context.getExternalFilesDir(null), "entrees.txt")
    val liste: MutableList<Entree> = mutableListOf()

    init {
        val brut = prefs.getString("entrees", null)
        liste += if (brut == null) Depart.liste(context) else lire(brut)   // premier lancement : liste générée (Depart.kt)
        ordonner()
        relireSiChange()
        if (!fichier.exists()) ecrireFichier()
    }

    /** Le PC a envoyé un nouveau fichier ? On le prend. Renvoie true si la liste a changé. */
    fun relireSiChange(): Boolean {
        val f = fichier
        if (!f.exists() || f.lastModified() == prefs.getLong("entrees_date", 0L)) return false
        val nouvelle = runCatching { lire(f.readText()) }.getOrNull() ?: return false
        if (nouvelle.isEmpty()) return false // fichier vide ou illisible : on garde l'ancienne liste
        liste.clear(); liste += nouvelle
        ordonner()
        ecrireFichier()   // le fichier reprend l'ordre imposé (dossiers alphabétiques), le PC le récupère tel quel
        return true
    }

    /**
     * Règle : liste principale = les entrées dans l'ordre choisi, PUIS les dossiers par ordre
     * alphabétique. Appliquée à chaque enregistrement et à chaque lecture du fichier du PC.
     * (L'ordre à l'intérieur d'un dossier reste le sien.)
     */
    fun ordonner() {
        val (dossiers, autres) = liste.partition { it.estDossier }
        val cle = { e: Entree -> java.text.Normalizer.normalize(e.mot, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "") }
        liste.clear(); liste += autres; liste += dossiers.sortedBy(cle)
    }

    /** Nombre d'entrées avant les dossiers (dernier numéro qu'une entrée peut prendre). */
    val nbEntrees get() = liste.count { !it.estDossier }

    fun enregistrer() {
        ordonner()
        ecrireFichier()
    }

    private fun ecrireFichier() {
        val f = fichier
        runCatching { f.parentFile?.mkdirs(); f.writeText(texte()) }
        prefs.edit().putString("entrees", texte()).putLong("entrees_date", f.lastModified()).apply()
    }

    private fun texte() = buildString {
        append("# SAKIΞ : une entrée par ligne, dans l'ordre.  MOT = nom du paquet Android\n")
        append("# Dossier : une ligne \"NOM >\", puis son contenu en lignes décalées (espaces au début).\n")
        append("# Noms des paquets : voir applis.txt (toutes les applis installées).\n")
        for (e in liste) {
            if (e.estDossier) {
                append("${e.mot} >\n")
                for (f in e.enfants!!) append("    ${f.mot} = ${f.paquet}\n")
            } else append("${e.mot} = ${e.paquet}\n")
        }
    }

    private fun lire(t: String): List<Entree> {
        val res = mutableListOf<Entree>()
        var dossier: Entree? = null
        for (l in t.lines()) {
            val x = l.trim()
            if (x.isEmpty() || x.startsWith("#")) continue
            val decale = l.first().isWhitespace()
            if (x.endsWith(">") && !x.contains('=')) {          // "BANQUES >" : début d'un dossier
                val nom = x.dropLast(1).trim().uppercase(java.util.Locale.FRENCH)
                if (nom.isEmpty()) continue
                dossier = Entree(nom, "", mutableListOf()); res += dossier; continue
            }
            val i = x.lastIndexOf('=')
            if (i <= 0) continue
            val mot = x.substring(0, i).trim().uppercase(java.util.Locale.FRENCH)
            val paquet = x.substring(i + 1).trim()
            if (mot.isEmpty() || paquet.isEmpty()) continue
            val e = Entree(mot, paquet)
            if (decale && dossier != null) dossier.enfants!! += e else { dossier = null; res += e }
        }
        return res
    }

    /** Toutes les applis de la liste, dossiers compris (pour ne pas proposer deux fois la même). */
    fun tousLesPaquets(): Set<String> =
        liste.flatMap { if (it.estDossier) it.enfants!!.map { f -> f.paquet } else listOf(it.paquet) }.toSet()

    /** Liste de toutes les applis lançables, pour l'aide-mémoire du PC. */
    fun ecrireApplis(applis: List<Pair<String, String>>) {
        runCatching {
            java.io.File(context.getExternalFilesDir(null), "applis.txt").writeText(
                "# Toutes les applis installées : NOM = paquet (à recopier dans entrees.txt)\n" +
                applis.joinToString("") { "${it.first.uppercase(java.util.Locale.FRENCH)} = ${it.second}\n" })
        }
    }
}
