package org.example.poc.service.ia;

import org.example.poc.model.EventCreateRequest;
import org.example.poc.model.EventUpdateRequest;
import org.example.poc.model.ia.AssistantAction.ActionType;

/**
 * Ce qu'une action confirmée exécutera : des données vérifiées par l'outil, pas du code ni du texte du LLM.
 * Comme ce sont des données, elles se rangent dans une table (colonne {@code payload}, en JSON) et
 * {@link EventActionExecutor} les rejoue à la confirmation, avec les droits de l'utilisateur connecté.
 */
public sealed interface EventCommand {

    ActionType type();

    record CreateEvent(EventCreateRequest request) implements EventCommand {
        @Override
        public ActionType type() {
            return ActionType.CREATE_EVENT;
        }
    }

    record UpdateEvent(long eventId, EventUpdateRequest request) implements EventCommand {
        @Override
        public ActionType type() {
            return ActionType.UPDATE_EVENT;
        }
    }

    record DeleteEvent(long eventId) implements EventCommand {
        @Override
        public ActionType type() {
            return ActionType.DELETE_EVENT;
        }
    }
}
