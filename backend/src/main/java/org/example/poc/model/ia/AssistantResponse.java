package org.example.poc.model.ia;

import java.util.List;

/**
 * @param actions actions proposées par le LLM pendant ce tour, à confirmer ou annuler par l'utilisateur
 * @param links   liens que le front exécute seul (afficher les résultats de la recherche dans la liste)
 */
public record AssistantResponse(
        String conversationId,
        String messageId,
        String content,
        List<AssistantAction> actions,
        List<ClientAction> links,
        Status status
) {
    public enum Status {
        COMPLETE,
        ERROR
    }
}
