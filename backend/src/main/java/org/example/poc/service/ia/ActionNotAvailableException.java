package org.example.poc.service.ia;

/** Action inconnue, d'une autre conversation, déjà traitée ou expirée. */
public class ActionNotAvailableException extends RuntimeException {

    public ActionNotAvailableException() {
        super("Cette action n'est plus disponible : elle a déjà été traitée, annulée ou a expiré.");
    }
}
