package app.sakixi

/**
 * Règle : une entrée dont l'appli n'est pas installée N'EXISTE PAS à l'écran.
 * Elle reste dans le carnet (et dans entrees.txt) et revient à sa place si l'appli revient (même règle que SHAZAM).
 * Cette vue montre seulement les entrées visibles d'une liste ; lire, écrire, insérer ou retirer par sa position
 * agit sur la vraie liste, à la bonne place, sans toucher aux entrées cachées.
 * Un dossier est visible s'il contient au moins une entrée visible.
 */
class Vue(val fond: MutableList<Entree>, private val visible: (Entree) -> Boolean) : AbstractMutableList<Entree>() {
    private fun vrais(): List<Int> = fond.indices.filter { visible(fond[it]) }
    override val size get() = fond.count(visible)
    override fun get(index: Int): Entree = fond[vrais()[index]]
    override fun set(index: Int, element: Entree): Entree = fond.set(vrais()[index], element)
    override fun removeAt(index: Int): Entree = fond.removeAt(vrais()[index])
    override fun add(index: Int, element: Entree) {
        val v = vrais()
        // Avant l'entrée visible qui occupe cette place ; à la fin : juste après la dernière visible.
        val i = if (index < v.size) v[index] else if (v.isEmpty()) fond.size else v.last() + 1
        fond.add(i, element)
    }
}
