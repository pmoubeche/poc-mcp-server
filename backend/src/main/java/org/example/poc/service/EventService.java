package org.example.poc.service;

import java.util.List;
import java.util.Optional;

import org.example.poc.model.EventCreateRequest;
import org.example.poc.model.EventFilter;
import org.example.poc.model.EventModel;
import org.example.poc.model.EventUpdateRequest;

/**
 * Service métier des événements. Le POC n'en a qu'une implémentation simulée
 * ({@link InMemoryEventService}) ; une implémentation branchée sur la base la remplacera.
 */
public interface EventService {

    /** Les événements qui correspondent au filtre, triés par date, au plus {@code limit}. */
    List<EventModel> search(EventFilter filter, int limit);

    List<EventModel> findAll();

    Optional<EventModel> findById(long id);

    EventModel create(EventCreateRequest request);

    /** @throws IllegalArgumentException si l'événement n'existe pas */
    EventModel update(long id, EventUpdateRequest request);

    /** @throws IllegalArgumentException si l'événement n'existe pas */
    EventModel delete(long id);
}
