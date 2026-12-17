package org.example.poc.service.ia;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.example.poc.config.AssistantProperties;
import org.example.poc.model.ia.ActionResult;
import org.example.poc.model.ia.AssistantAction;
import org.example.poc.model.ia.ClientAction;
import org.example.poc.service.ia.EventActionExecutor.Outcome;
import org.example.poc.service.ia.PendingAction.Status;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.session.EventType;
import org.springframework.ai.session.SessionEvent;
import org.springframework.ai.session.SessionService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

/**
 * Les actions d'écriture proposées par le LLM, en attente de la décision de l'utilisateur.
 * <ul>
 *   <li>Le LLM ne peut que proposer : seule {@link #confirm} exécute, et seul l'utilisateur l'appelle.</li>
 *   <li>Ce qui est exécuté est la commande vérifiée par l'outil et gardée côté serveur ; le navigateur n'envoie
 *       que l'identifiant de l'action.</li>
 *   <li>Une action appartient à un utilisateur et à une conversation, sert une seule fois et expire.</li>
 *   <li>L'exécution se fait avec les droits de l'utilisateur qui confirme : le service métier les vérifie.</li>
 *   <li>L'action et sa décision sont gardées : c'est la trace de ce que l'IA a proposé et de qui l'a confirmé.</li>
 * </ul>
 * Stockage : {@link PendingActionRepository} (en mémoire dans le POC, table PostgreSQL dans la cible) ;
 * cette classe ne change pas lors du passage à PostgreSQL.
 */
@Service
public class PendingActionService {

    private static final Logger log = LoggerFactory.getLogger(PendingActionService.class);

    /** Durée de conservation de la trace des actions (proposées, confirmées, annulées, en échec). */
    // MOCK-CIBLE:postgres — DÉCISION HUMAINE : durée légale de conservation (RGPD, audit), sans doute des mois.
    // Puis la rendre configurable : propriété assistant.action-retention dans AssistantProperties et application.yml.
    // Bloc principal : backend/src/main/java/org/example/poc/service/ia/InMemoryPendingActionRepository.java
    static final Duration RETENTION = Duration.ofHours(24);

    private final PendingActionRepository repository;
    private final EventActionExecutor executor;
    private final SessionService sessions;
    private final Duration ttl;
    private final Clock clock;

    @Autowired
    public PendingActionService(PendingActionRepository repository, EventActionExecutor executor,
                                SessionService sessions, AssistantProperties properties) {
        this(repository, executor, sessions, properties.actionTtl(), Clock.systemUTC());
    }

    PendingActionService(PendingActionRepository repository, EventActionExecutor executor, SessionService sessions,
                         Duration ttl, Clock clock) {
        this.repository = repository;
        this.executor = executor;
        this.sessions = sessions;
        this.ttl = ttl;
        this.clock = clock;
    }

    /** Enregistre l'action sans l'exécuter. */
    public AssistantAction propose(String conversationId, String owner, EventCommand command, String label) {
        Instant now = clock.instant();
        PendingAction action = new PendingAction(UUID.randomUUID().toString(), conversationId, owner, command, label,
                Status.PENDING, now, now.plus(ttl), null, null);
        repository.save(action);
        log.info("Action proposée {} à {} (conversation {}) : {}", action.id(), owner, conversationId, label);
        return action.toView();
    }

    /**
     * Exécute l'action, une seule fois, si elle appartient à cet utilisateur et à cette conversation et n'a pas
     * expiré. À appeler dans la requête de l'utilisateur : ses droits sont vérifiés pendant l'exécution.
     */
    public ActionResult confirm(String actionId, String conversationId, Authentication user) {
        PendingAction action = decide(actionId, conversationId, user, Status.CONFIRMED);
        Status status;
        String message;
        List<ClientAction> next = List.of();
        try {
            Outcome outcome = executor.execute(action.command());
            status = Status.EXECUTED;
            message = outcome.message();
            next = outcome.next();
        } catch (AccessDeniedException e) {
            status = Status.FAILED;
            message = "Vous n'avez pas les droits pour cette action : elle est réservée aux administrateurs.";
        } catch (RuntimeException e) {
            status = Status.FAILED;
            message = "L'action n'a pas pu être exécutée : " + e.getMessage();
        }
        repository.recordOutcome(actionId, status, message);
        log.info("Action {} confirmée par {} (conversation {}) : {} - {}", actionId, user.getName(), conversationId,
                status, message);
        remember(conversationId, "L'utilisateur a confirmé l'action « " + action.label() + " ». Résultat : " + message);
        return new ActionResult(status == Status.EXECUTED, message, next);
    }

    public ActionResult cancel(String actionId, String conversationId, Authentication user) {
        PendingAction action = decide(actionId, conversationId, user, Status.CANCELLED);
        repository.recordOutcome(actionId, Status.CANCELLED, "Annulée : rien n'a été modifié.");
        log.info("Action {} annulée par {} (conversation {})", actionId, user.getName(), conversationId);
        remember(conversationId, "L'utilisateur a annulé l'action « " + action.label() + " ». Rien n'a été modifié.");
        return new ActionResult(true, "Action annulée : rien n'a été modifié.");
    }

    /**
     * Vérifie que l'action est bien celle de cet utilisateur et de cette conversation, puis prend la décision :
     * un second clic, même simultané, échoue. Les refus sont indistincts (409), pour ne rien révéler des actions
     * des autres utilisateurs.
     */
    private PendingAction decide(String actionId, String conversationId, Authentication user, Status decision) {
        PendingAction action = repository.findById(actionId)
                .filter(found -> found.conversationId().equals(conversationId))
                .filter(found -> found.owner().equals(user.getName()))
                .orElseThrow(ActionNotAvailableException::new);
        if (!repository.decide(actionId, decision, clock.instant())) {
            throw new ActionNotAvailableException();
        }
        return action;
    }

    /** Ajoute la décision à l'historique de la conversation, pour que le LLM sache ce qui a été fait. */
    private void remember(String conversationId, String text) {
        try {
            sessions.appendEvent(SessionEvent.builder()
                    .id(UUID.randomUUID().toString())
                    .sessionId(conversationId)
                    .timestamp(clock.instant())
                    .type(EventType.MESSAGE)
                    .message(new AssistantMessage(text))
                    .build());
        } catch (RuntimeException e) {
            log.warn("Décision non ajoutée à l'historique de la conversation {} : {}", conversationId, e.toString());
        }
    }

    // MOCK-CIBLE:postgres — RIEN À CHANGER pour que ça marche : avec plusieurs instances du back, chacune lance cette
    // purge, ce qui est sans danger (DELETE idempotent). Option : une seule exécution avec ShedLock.
    // Bloc principal : backend/src/main/java/org/example/poc/service/ia/InMemoryPendingActionRepository.java
    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT1H")
    void purgeOldActions() {
        int deleted = repository.deleteCreatedBefore(clock.instant().minus(RETENTION));
        if (deleted > 0) {
            log.info("{} action(s) de plus de {} supprimée(s)", deleted, RETENTION);
        }
    }
}
