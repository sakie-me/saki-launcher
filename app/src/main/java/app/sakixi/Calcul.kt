package app.sakixi

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * Petite calculatrice de la recherche : "12*4", "3,5 x 2", "(10+5)/3", "2^10", "15%".
 * Rend null si le texte n'est pas un calcul (pas d'opération, lettres, erreur) : la recherche reste normale.
 */
object Calcul {
    private val permis = Regex("^[0-9+\\-*/×x÷^%(),. ]+$")

    fun evaluer(texte: String): String? {
        val t = texte.trim().lowercase(Locale.ROOT)
        if (t.isEmpty() || !permis.matches(t) || t.none { it.isDigit() }) return null
        if (t.none { it in "+-*/×x÷^%" } || t.trimStart('-').none { it in "+-*/×x÷^%" }) return null
        val e = t.replace('×', '*').replace('x', '*').replace('÷', '/').replace(',', '.').replace(" ", "")
        val v = runCatching { Lecteur(e).tout() }.getOrNull() ?: return null
        if (v.isNaN() || v.isInfinite()) return null
        val f = DecimalFormat("#,##0.########", DecimalFormatSymbols(Locale.getDefault()))
        return f.format(v)
    }

    private class Lecteur(val s: String) {
        var i = 0
        fun tout(): Double { val v = somme(); require(i == s.length); return v }
        fun somme(): Double {
            var v = produit()
            while (i < s.length && (s[i] == '+' || s[i] == '-')) { val op = s[i++]; val d = produit(); v = if (op == '+') v + d else v - d }
            return v
        }
        fun produit(): Double {
            var v = puissance()
            while (i < s.length && (s[i] == '*' || s[i] == '/')) { val op = s[i++]; val d = puissance(); v = if (op == '*') v * d else v / d }
            return v
        }
        fun puissance(): Double {
            val b = unaire()
            if (i < s.length && s[i] == '^') { i++; return Math.pow(b, puissance()) }
            return b
        }
        fun unaire(): Double {
            if (i < s.length && s[i] == '-') { i++; return -unaire() }
            if (i < s.length && s[i] == '+') { i++; return unaire() }
            var v = atome()
            while (i < s.length && s[i] == '%') { i++; v /= 100.0 }
            return v
        }
        fun atome(): Double {
            if (i < s.length && s[i] == '(') { i++; val v = somme(); require(i < s.length && s[i] == ')'); i++; return v }
            val d = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            require(i > d)
            return s.substring(d, i).toDouble()
        }
    }
}
