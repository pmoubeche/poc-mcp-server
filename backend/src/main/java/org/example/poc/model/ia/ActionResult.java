package org.example.poc.model.ia;

import java.util.List;

/**
 * Résultat d'une décision de l'utilisateur sur une action proposée.
 *
 * @param success faux si l'action a échoué (droits insuffisants, événement disparu…)
 * @param message texte affiché dans le chat
 * @param next    liens de suite exécutés par le front, par exemple « Voir l'événement » après une création
 */
public record ActionResult(
        boolean success,
        String message,
        List<ClientAction> next
) {

    public ActionResult(boolean success, String message) {
        this(success, message, List.of());
    }
}
