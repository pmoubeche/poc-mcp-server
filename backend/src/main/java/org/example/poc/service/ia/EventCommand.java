package org.example.poc.service.ia;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import org.example.poc.model.EventCreateRequest;
import org.example.poc.model.EventUpdateRequest;
import org.example.poc.model.ia.AssistantAction.ActionType;

/**
 * Ce qu'une action confirmée exécutera : des données vérifiées par l'outil, pas du code ni du texte du LLM.
 * Comme ce sont des données, elles se rangent dans une table (colonne {@code payload}, en JSON) et
 * {@link EventActionExecutor} les rejoue à la confirmation, avec les droits de l'utilisateur connecté.
 * <p>
 * En JSON, la propriété {@code kind} désigne la commande : ne pas renommer ces valeurs, des lignes existantes
 * de {@code pending_action} les contiennent.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
@JsonSubTypes({
        @JsonSubTypes.Type(value = EventCommand.CreateEvent.class, name = "CREATE_EVENT"),
        @JsonSubTypes.Type(value = EventCommand.UpdateEvent.class, name = "UPDATE_EVENT"),
        @JsonSubTypes.Type(value = EventCommand.DeleteEvent.class, name = "DELETE_EVENT")})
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
