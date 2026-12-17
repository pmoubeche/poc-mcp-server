package org.example.poc.service.ia;

import java.util.List;

import org.example.poc.model.EventModel;
import org.example.poc.model.ia.ClientAction;
import org.example.poc.service.EventService;
import org.example.poc.service.ia.EventCommand.CreateEvent;
import org.example.poc.service.ia.EventCommand.DeleteEvent;
import org.example.poc.service.ia.EventCommand.UpdateEvent;
import org.springframework.stereotype.Component;

/**
 * Exécute une commande confirmée. Pas de contrôle de droits ici : {@link EventService} les applique, avec
 * l'utilisateur de la requête de confirmation, et lève {@code AccessDeniedException} s'il ne les a pas.
 */
@Component
class EventActionExecutor {

    record Outcome(String message, List<ClientAction> next) {
    }

    private final EventService eventService;

    EventActionExecutor(EventService eventService) {
        this.eventService = eventService;
    }

    Outcome execute(EventCommand command) {
        return switch (command) {
            case CreateEvent create -> {
                EventModel created = eventService.create(create.request());
                yield new Outcome("Événement « %s » créé (n° %d).".formatted(created.title(), created.id()),
                        List.of(ClientAction.showEvent("Voir l'événement", created.id())));
            }
            case UpdateEvent update -> {
                EventModel updated = eventService.update(update.eventId(), update.request());
                yield new Outcome("Événement « %s » modifié.".formatted(updated.title()),
                        List.of(ClientAction.showEvent("Voir l'événement", updated.id())));
            }
            case DeleteEvent delete -> {
                EventModel deleted = eventService.delete(delete.eventId());
                yield new Outcome("Événement « %s » supprimé.".formatted(deleted.title()), List.of());
            }
        };
    }
}
