package app.sakixi;

// Petit service qui tourne dans le processus Shizuku (droits "shell") et exécute une commande.
interface IShell {
    String exec(String commande) = 1;
    // Luminosité directe (0..1 en échelle "curseur"). finale=false : temporaire, instantané, sans rampe.
    boolean luminosite(float curseur, boolean finale) = 2;
    void destroy() = 16777114; // numéro imposé par Shizuku pour arrêter le service
}
