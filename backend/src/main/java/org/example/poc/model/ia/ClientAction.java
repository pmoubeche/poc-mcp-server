package org.example.poc.model.ia;

import java.util.List;

/**
 * Lien que le front exécute seul, sans appel au back ni confirmation : il ne fait qu'afficher.
 * Repris d'event-finder ({@code NAVIGATE_TO_SEARCH}, {@code NAVIGATE_TO_EVENT}), mais construit par le back
 * à partir de ce que les outils ont réellement fait, jamais rédigé par le LLM.
 *
 * @param type     ce que fait le front
 * @param label    texte du bouton
 * @param eventIds les événements concernés : ceux à garder dans la liste, ou celui à montrer
 */
public record ClientAction(
        Type type,
        String label,
        List<Long> eventIds
) {

    public enum Type {
        /** Ne garde dans la liste que ces événements (les résultats d'une recherche). */
        SHOW_EVENTS,
        /** Fait défiler la liste jusqu'à cet événement et le met en évidence. */
        SHOW_EVENT
    }

    public static ClientAction showEvents(String label, List<Long> eventIds) {
        return new ClientAction(Type.SHOW_EVENTS, label, List.copyOf(eventIds));
    }

    public static ClientAction showEvent(String label, long eventId) {
        return new ClientAction(Type.SHOW_EVENT, label, List.of(eventId));
    }
}
