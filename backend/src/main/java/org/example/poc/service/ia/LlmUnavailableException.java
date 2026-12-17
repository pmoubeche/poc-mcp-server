package org.example.poc.service.ia;

/** Le LLM n'a pas répondu correctement (réseau, clé API, timeout, réponse illisible...). */
public class LlmUnavailableException extends RuntimeException {

    public LlmUnavailableException(Throwable cause) {
        super("Le modèle de langage est indisponible", cause);
    }
}
