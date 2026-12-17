package org.example.poc.model.ia;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Message envoyé par l'IHM.
 *
 * @param conversationId absent au premier message ; ensuite, celui renvoyé par le back-end
 * @param message        texte de l'utilisateur, borné pour ne pas saturer le contexte du modèle
 */
public record ChatRequest(
        @Pattern(regexp = "^[0-9a-fA-F-]{36}$", message = "conversationId doit être un UUID")
        String conversationId,
        @NotBlank @Size(max = 2000) String message
) {
}
