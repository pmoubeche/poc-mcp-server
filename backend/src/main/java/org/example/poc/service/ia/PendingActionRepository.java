package org.example.poc.service.ia;

import java.time.Instant;
import java.util.Optional;

import org.example.poc.service.ia.PendingAction.Status;

/**
 * Stockage des actions proposées : table {@code pending_action} ({@link JdbcPendingActionRepository}).
 * Le contrat de {@link #decide} (vrai pour un seul appelant) doit tenir avec plusieurs instances du back.
 */
public interface PendingActionRepository {

    void save(PendingAction action);

    Optional<PendingAction> findById(String id);

    /**
     * Prend la décision : fait passer l'action de {@link Status#PENDING} à {@code decision}
     * ({@link Status#CONFIRMED} ou {@link Status#CANCELLED}), seulement si elle attend encore et n'a pas expiré.
     *
     * @return vrai pour un seul appelant, même si deux clics arrivent en même temps : c'est l'usage unique
     */
    boolean decide(String id, Status decision, Instant now);

    /** Enregistre le résultat d'une action confirmée : {@link Status#EXECUTED} ou {@link Status#FAILED}. */
    void recordOutcome(String id, Status status, String outcome);

    /** Supprime les actions créées avant {@code before} ; renvoie le nombre supprimé. */
    int deleteCreatedBefore(Instant before);
}
