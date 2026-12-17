package org.example.poc.service.ia;

/** Tous les slots du LLM sont occupés et aucun ne s'est libéré à temps. */
public class AssistantBusyException extends RuntimeException {

    public AssistantBusyException() {
        super("L'assistant est occupé, réessayez dans un instant");
    }
}
