package org.example.poc.model.ia;

/**
 * Action proposée par le LLM, en attente de la décision de l'utilisateur.
 * Le navigateur ne reçoit que l'identifiant et le libellé : le contenu exact de l'action reste
 * côté serveur, il ne peut donc pas être modifié avant confirmation.
 */
public record AssistantAction(
        String id,
        ActionType type,
        String label
) {
    public enum ActionType {
        CREATE_EVENT,
        UPDATE_EVENT,
        DELETE_EVENT
    }
}
