package org.example.poc.service.ia;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.example.poc.config.AssistantProperties;
import org.example.poc.model.ia.ActionResult;
import org.example.poc.model.ia.AssistantAction;
import org.example.poc.model.ia.AssistantAction.ActionType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.session.EventType;
import org.springframework.ai.session.SessionEvent;
import org.springframework.ai.session.SessionService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Les actions d'écriture proposées par le LLM, en attente de la décision de l'utilisateur.
 * <ul>
 *   <li>Le LLM ne peut que proposer : seule {@link #confirm} exécute, et seul l'utilisateur l'appelle.</li>
 *   <li>Le contenu de l'action est gardé ici, côté serveur ; le navigateur n'envoie que son identifiant.</li>
 *   <li>Une action est liée à sa conversation, à usage unique, et expire.</li>
 * </ul>
 * POC : stockage en mémoire vive ; en production, une table (et l'utilisateur authentifié comme propriétaire).
 */
@Service
public class PendingActionService {

    private static final Logger log = LoggerFactory.getLogger(PendingActionService.class);

    private record PendingAction(String conversationId, AssistantAction action,
                                 Supplier<String> execution, Instant expiresAt) {
    }

    private final Map<String, PendingAction> pending = new ConcurrentHashMap<>();
    private final SessionService sessions;
    private final Duration ttl;
    private final Clock clock;

    @Autowired
    public PendingActionService(SessionService sessions, AssistantProperties properties) {
        this(sessions, properties.actionTtl(), Clock.systemUTC());
    }

    PendingActionService(SessionService sessions, Duration ttl, Clock clock) {
        this.sessions = sessions;
        this.ttl = ttl;
        this.clock = clock;
    }

    /**
     * Enregistre une action sans l'exécuter.
     *
     * @param execution ce que fera la confirmation ; renvoie le message de résultat
     */
    public AssistantAction propose(String conversationId, ActionType type, String label, Supplier<String> execution) {
        AssistantAction action = new AssistantAction(UUID.randomUUID().toString(), type, label);
        pending.put(action.id(), new PendingAction(conversationId, action, execution, clock.instant().plus(ttl)));
        log.info("Action proposée {} (conversation {}) : {}", action.id(), conversationId, label);
        return action;
    }

    /** Exécute l'action, une seule fois, si elle appartient bien à cette conversation et n'a pas expiré. */
    public ActionResult confirm(String actionId, String conversationId) {
        PendingAction entry = take(actionId, conversationId);
        String message;
        boolean success;
        try {
            message = entry.execution().get();
            success = true;
        } catch (RuntimeException e) {
            message = "L'action n'a pas pu être exécutée : " + e.getMessage();
            success = false;
        }
        log.info("Action {} confirmée (conversation {}) : {}", actionId, conversationId, message);
        remember(conversationId, "L'utilisateur a confirmé l'action « " + entry.action().label() + " ». Résultat : " + message);
        return new ActionResult(success, message);
    }

    public ActionResult cancel(String actionId, String conversationId) {
        PendingAction entry = take(actionId, conversationId);
        log.info("Action {} annulée (conversation {})", actionId, conversationId);
        remember(conversationId, "L'utilisateur a annulé l'action « " + entry.action().label() + " ». Rien n'a été modifié.");
        return new ActionResult(true, "Action annulée : rien n'a été modifié.");
    }

    /** Retire l'action de la liste : un second clic, même simultané, ne la retrouve plus. */
    private PendingAction take(String actionId, String conversationId) {
        PendingAction entry = pending.get(actionId);
        if (entry == null || !entry.conversationId().equals(conversationId) || !pending.remove(actionId, entry)) {
            throw new ActionNotAvailableException();
        }
        if (!clock.instant().isBefore(entry.expiresAt())) {
            throw new ActionNotAvailableException();
        }
        return entry;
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

    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT5M")
    void purgeExpired() {
        Instant now = clock.instant();
        pending.values().removeIf(entry -> !now.isBefore(entry.expiresAt()));
    }
}
