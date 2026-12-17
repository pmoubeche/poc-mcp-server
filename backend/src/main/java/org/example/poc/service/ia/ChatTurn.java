package org.example.poc.service.ia;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.example.poc.model.ia.AssistantAction;
import org.example.poc.model.ia.ClientAction;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.security.core.Authentication;

/**
 * Un tour de conversation, vu par les outils : qui parle, et ce que les outils produisent pour l'IHM
 * (actions à confirmer, liens de navigation). Passé aux outils par le {@link ToolContext} de Spring AI,
 * qui n'est jamais envoyé au modèle.
 */
public final class ChatTurn {

    public static final String TOOL_CONTEXT_KEY = "chatTurn";

    private final String conversationId;
    private final Authentication user;
    private final PendingActionService pendingActions;
    private final List<AssistantAction> actions = new ArrayList<>();
    private final List<ClientAction> links = new ArrayList<>();

    ChatTurn(String conversationId, Authentication user, PendingActionService pendingActions) {
        this.conversationId = conversationId;
        this.user = user;
        this.pendingActions = pendingActions;
    }

    /** Pour les outils d'écriture, qui n'ont de sens que dans le chat de l'application. */
    public static ChatTurn from(ToolContext toolContext) {
        return find(toolContext).orElseThrow(() ->
                new IllegalStateException("Cet outil ne peut être appelé que depuis le chat de l'application"));
    }

    /** Vide hors du chat : un appel par le serveur MCP, par exemple. */
    public static Optional<ChatTurn> find(ToolContext toolContext) {
        Object value = toolContext == null ? null : toolContext.getContext().get(TOOL_CONTEXT_KEY);
        return value instanceof ChatTurn turn ? Optional.of(turn) : Optional.empty();
    }

    /** L'utilisateur connecté : ses droits décident de ce que les outils peuvent proposer. */
    public Authentication user() {
        return user;
    }

    /** Enregistre l'action sans l'exécuter ; une même action proposée deux fois dans le tour n'est gardée qu'une fois. */
    public synchronized AssistantAction propose(EventCommand command, String label) {
        for (AssistantAction existing : actions) {
            if (existing.type() == command.type() && existing.label().equals(label)) {
                return existing;
            }
        }
        AssistantAction action = pendingActions.propose(conversationId, user.getName(), command, label);
        actions.add(action);
        return action;
    }

    /** Ajoute un lien de navigation ; un lien du même type remplace le précédent (seule la dernière recherche compte). */
    public synchronized void link(ClientAction link) {
        links.removeIf(existing -> existing.type() == link.type());
        links.add(link);
    }

    synchronized List<AssistantAction> actions() {
        return List.copyOf(actions);
    }

    synchronized List<ClientAction> links() {
        return List.copyOf(links);
    }
}
