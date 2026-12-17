package org.example.poc.model.ia;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** Seule la conversation est transmise : l'action elle-même est relue côté serveur. */
public record ActionDecisionRequest(
        @NotBlank
        @Pattern(regexp = "^[0-9a-fA-F-]{36}$", message = "conversationId doit être un UUID")
        String conversationId
) {
}
