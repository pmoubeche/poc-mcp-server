package org.example.poc.service.ia;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.example.poc.service.ia.PendingAction.Status;
import org.springframework.stereotype.Repository;

/*
 * MOCK-CIBLE:postgres — Actions en attente (propositions du LLM à confirmer) gardées en mémoire
 *
 * AUJOURD'HUI    : cette classe garde les PendingAction dans une ConcurrentHashMap : perdues au redémarrage et
 *                  propres à une instance du back. L'usage unique repose sur computeIfPresent (atomique en mémoire).
 * CIBLE          : une table PostgreSQL et une nouvelle classe JdbcPendingActionRepository.
 *   1. Créer backend/src/main/resources/db/migration/V2__pending_action.sql :
 *        CREATE TABLE pending_action (
 *            id              uuid         PRIMARY KEY,
 *            conversation_id uuid         NOT NULL,
 *            owner           varchar(100) NOT NULL,  -- Authentication.getName() de l'utilisateur
 *            type            varchar(30)  NOT NULL,  -- EventCommand.type() : CREATE_EVENT, UPDATE_EVENT, DELETE_EVENT
 *            payload         jsonb        NOT NULL,  -- l'EventCommand sérialisée en JSON
 *            label           text         NOT NULL,  -- texte montré à l'utilisateur et confirmé par lui
 *            status          varchar(20)  NOT NULL,  -- PendingAction.Status : PENDING, CONFIRMED, EXECUTED, FAILED, CANCELLED
 *            created_at      timestamptz  NOT NULL,
 *            expires_at      timestamptz  NOT NULL,
 *            decided_at      timestamptz,
 *            outcome         text                    -- message de résultat ou d'erreur
 *        );
 *        CREATE INDEX pending_action_created_at_idx ON pending_action (created_at);
 *   2. Créer backend/src/main/java/org/example/poc/service/ia/JdbcPendingActionRepository.java :
 *      @Repository, implements PendingActionRepository, avec JdbcClient. Une requête par méthode :
 *        save                : INSERT INTO pending_action (id, conversation_id, owner, type, payload, label, status,
 *                              created_at, expires_at) VALUES (...)
 *        findById            : SELECT * FROM pending_action WHERE id = :id          → Optional.empty() si absente
 *        decide              : UPDATE pending_action SET status = :decision, decided_at = :now
 *                              WHERE id = :id AND status = 'PENDING' AND expires_at > :now
 *                              → return (nombre de lignes modifiées) == 1;
 *        recordOutcome       : UPDATE pending_action SET status = :status, outcome = :outcome WHERE id = :id
 *        deleteCreatedBefore : DELETE FROM pending_action WHERE created_at < :before  → nombre de lignes supprimées
 *      Les identifiants sont des String dans le record PendingAction : UUID.fromString(...) pour écrire,
 *      toString() pour relire.
 *   3. Colonne payload : EventCommand (même paquet) est une interface scellée de 3 records. Ajouter sur l'interface :
 *        @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
 *        @JsonSubTypes({@JsonSubTypes.Type(value = EventCommand.CreateEvent.class, name = "CREATE_EVENT"),
 *                       @JsonSubTypes.Type(value = EventCommand.UpdateEvent.class, name = "UPDATE_EVENT"),
 *                       @JsonSubTypes.Type(value = EventCommand.DeleteEvent.class, name = "DELETE_EVENT")})
 *      puis sérialiser et relire avec le mapper JSON (Jackson) injecté par Spring.
 *   4. Déplacer cette classe dans backend/src/test/java (même paquet) et retirer son @Repository :
 *      PendingActionServiceTest l'instancie directement et doit continuer à passer.
 * DÉCISION HUMAINE : durée de conservation de la trace (PendingActionService.RETENTION, 24 h aujourd'hui).
 * NE PAS CHANGER : - decide() reste UNE seule requête UPDATE conditionnelle, jamais un SELECT suivi d'un UPDATE :
 *                    c'est elle qui garantit l'usage unique, même avec deux clics simultanés et plusieurs instances ;
 *                  - PendingActionService et l'interface PendingActionRepository n'ont pas à changer.
 * VÉRIFIER       : ./mvnw test (PendingActionServiceTest) ; ajouter JdbcPendingActionRepositoryTest, sur un PostgreSQL
 *                  Testcontainers, qui rejoue les mêmes cas, dont deux decide() simultanés → un seul renvoie true.
 * PLAN           : docs/migration-cible.md, étape 2.
 * QUAND C'EST FAIT : supprimer ce bloc et les renvois « MOCK-CIBLE:postgres » de PendingActionRepository et
 *                  PendingActionService.
 */
/**
 * Dépôt des actions en attente, en mémoire (simulé : voir le bloc MOCK-CIBLE ci-dessus).
 */
@Repository
public class InMemoryPendingActionRepository implements PendingActionRepository {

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
