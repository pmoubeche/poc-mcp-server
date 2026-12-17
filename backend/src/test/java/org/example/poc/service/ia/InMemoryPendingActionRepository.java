package org.example.poc.service.ia;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.example.poc.service.ia.PendingAction.Status;

/**
 * Dépôt en mémoire pour les tests unitaires de {@link PendingActionService} ; l'application utilise
 * {@link JdbcPendingActionRepository}, testé sur PostgreSQL par JdbcPendingActionRepositoryTest.
 */
class InMemoryPendingActionRepository implements PendingActionRepository {

    private final Map<String, PendingAction> actions = new ConcurrentHashMap<>();

    @Override
    public void save(PendingAction action) {
        actions.put(action.id(), action);
    }

    @Override
    public Optional<PendingAction> findById(String id) {
        return Optional.ofNullable(actions.get(id));
    }

    @Override
    public boolean decide(String id, Status decision, Instant now) {
        // computeIfPresent est atomique par clé : l'équivalent du UPDATE ... WHERE status = 'PENDING'.
        AtomicBoolean decided = new AtomicBoolean();
        actions.computeIfPresent(id, (key, action) -> {
            if (action.status() != Status.PENDING || !now.isBefore(action.expiresAt())) {
                return action;
            }
            decided.set(true);
            return action.withStatus(decision, now, null);
        });
        return decided.get();
    }

    @Override
    public void recordOutcome(String id, Status status, String outcome) {
        actions.computeIfPresent(id, (key, action) -> action.withStatus(status, action.decidedAt(), outcome));
    }

    @Override
    public int deleteCreatedBefore(Instant before) {
        int size = actions.size();
        actions.values().removeIf(action -> action.createdAt().isBefore(before));
        return size - actions.size();
    }
}
