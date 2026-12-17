package org.example.poc.service.ia;

/** Conversation inconnue ou appartenant à un autre utilisateur : les deux cas sont indistincts. */
public class ConversationNotFoundException extends RuntimeException {

    public ConversationNotFoundException() {
        super("Conversation introuvable : démarrez-en une nouvelle.");
    }
}
