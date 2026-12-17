package org.example.poc.model.ia;

import java.util.List;

/**
 * @param actions actions proposées par le LLM pendant ce tour, à confirmer ou annuler par l'utilisateur
 */
public record AssistantResponse(
        String conversationId,
        String messageId,
        String content,
        List<AssistantAction> actions,
        Status status
) {
    public enum Status {
        COMPLETE,
        ERROR
    }
}
