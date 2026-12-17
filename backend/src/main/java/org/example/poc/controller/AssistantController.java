package org.example.poc.controller;

import jakarta.validation.Valid;
import org.example.poc.model.ia.ActionDecisionRequest;
import org.example.poc.model.ia.ActionResult;
import org.example.poc.model.ia.AssistantResponse;
import org.example.poc.model.ia.ChatRequest;
import org.example.poc.service.ia.AssistantService;
import org.example.poc.service.ia.PendingActionService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/assistant")
public class AssistantController {

    private final AssistantService assistantService;
    private final PendingActionService pendingActions;

    public AssistantController(AssistantService assistantService, PendingActionService pendingActions) {
        this.assistantService = assistantService;
        this.pendingActions = pendingActions;
    }

    @PostMapping("/chat")
    public AssistantResponse chat(@Valid @RequestBody ChatRequest request, Authentication user) {
        return assistantService.chat(request.conversationId(), request.message(), user);
    }

    /**
     * L'utilisateur confirme une action proposée par le LLM : c'est le seul chemin qui l'exécute.
     * Le navigateur n'envoie que l'identifiant ; le contenu de l'action est relu côté serveur, et exécuté avec
     * les droits de l'utilisateur connecté.
     */
    @PostMapping("/actions/{actionId}/confirm")
    public ActionResult confirm(@PathVariable String actionId, @Valid @RequestBody ActionDecisionRequest request,
                                Authentication user) {
        return pendingActions.confirm(actionId, request.conversationId(), user);
    }

    @PostMapping("/actions/{actionId}/cancel")
    public ActionResult cancel(@PathVariable String actionId, @Valid @RequestBody ActionDecisionRequest request,
                               Authentication user) {
        return pendingActions.cancel(actionId, request.conversationId(), user);
    }
}
