package org.example.poc.service.ia;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import org.example.poc.model.ia.AssistantAction;
import org.example.poc.model.ia.AssistantAction.ActionType;
import org.springframework.ai.chat.model.ToolContext;

/**
 * Collecte les actions proposées par les outils pendant un tour de conversation.
 * Passé aux outils par le ToolContext de Spring AI, qui n'est jamais envoyé au modèle.
 */
public final class ProposedActions {

    public static final String TOOL_CONTEXT_KEY = "proposedActions";

    private final String conversationId;
    private final PendingActionService pendingActions;
    private final List<AssistantAction> actions = new ArrayList<>();

    ProposedActions(String conversationId, PendingActionService pendingActions) {
        this.conversationId = conversationId;
        this.pendingActions = pendingActions;
    }

    public static ProposedActions from(ToolContext toolContext) {
        Object value = toolContext == null ? null : toolContext.getContext().get(TOOL_CONTEXT_KEY);
        if (value instanceof ProposedActions proposed) {
            return proposed;
        }
        throw new IllegalStateException("Cet outil ne peut être appelé que depuis le chat de l'application");
    }

    /** Enregistre l'action sans l'exécuter ; une même action proposée deux fois dans le tour n'est gardée qu'une fois. */
    public synchronized AssistantAction propose(ActionType type, String label, Supplier<String> execution) {
        for (AssistantAction existing : actions) {
            if (existing.type() == type && existing.label().equals(label)) {
                return existing;
            }
        }
        AssistantAction action = pendingActions.propose(conversationId, type, label, execution);
        actions.add(action);
        return action;
    }

    synchronized List<AssistantAction> actions() {
        return List.copyOf(actions);
    }
}
