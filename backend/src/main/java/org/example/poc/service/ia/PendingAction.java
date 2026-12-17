package org.example.poc.service.ia;

import java.time.Instant;

import org.example.poc.model.ia.AssistantAction;

/**
 * Une action proposée par le LLM et sa décision : une ligne de la future table {@code pending_action}
 * (voir {@link InMemoryPendingActionRepository}). Gardée après la décision : c'est la trace
 * « proposé par l'IA, confirmé (ou annulé) par tel utilisateur, à telle heure, avec tel résultat ».
 *
 * @param owner     l'utilisateur connecté à qui l'action a été proposée : lui seul peut décider
 * @param label     ce que l'utilisateur a vu et confirmé, construit par l'outil à partir de {@code command}
 * @param decidedAt instant de la confirmation ou de l'annulation, {@code null} tant que l'action attend
 * @param outcome   message de résultat, {@code null} tant que l'action n'est pas terminée
 */
public record PendingAction(
        String id,
        String conversationId,
        String owner,
        EventCommand command,
        String label,
        Status status,
        Instant createdAt,
        Instant expiresAt,
        Instant decidedAt,
        String outcome
) {

    public enum Status {
        /** En attente de la décision de l'utilisateur. */
        PENDING,
        /** Confirmée, en cours d'exécution. */
        CONFIRMED,
        /** Confirmée et exécutée. */
        EXECUTED,
        /** Confirmée, mais l'exécution a échoué (droits, événement disparu…). */
        FAILED,
        /** Annulée par l'utilisateur : rien n'a été exécuté. */
        CANCELLED
    }

    /** Ce que reçoit le front : identifiant, type et libellé, jamais la commande elle-même. */
    public AssistantAction toView() {
        return new AssistantAction(id, command.type(), label);
    }

    PendingAction withStatus(Status newStatus, Instant newDecidedAt, String newOutcome) {
        return new PendingAction(id, conversationId, owner, command, label, newStatus, createdAt, expiresAt,
                newDecidedAt, newOutcome);
    }
}
