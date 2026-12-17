package org.example.poc.service;

import java.util.List;
import java.util.Optional;

import org.example.poc.model.EventCreateRequest;
import org.example.poc.model.EventFilter;
import org.example.poc.model.EventModel;
import org.example.poc.model.EventUpdateRequest;
import org.springframework.security.access.prepost.PreAuthorize;

/**
 * Service métier des événements. Le POC n'en a qu'une implémentation simulée
 * ({@link InMemoryEventService}) ; une implémentation branchée sur la base la remplacera.
 * <p>
 * Les droits sont vérifiés ici, à chaque appel, par {@code @PreAuthorize} et les règles de
 * {@link org.example.poc.security.EventPermissions} : une écriture faite sans les droits lève
 * {@link org.springframework.security.access.AccessDeniedException}, quel que soit l'appelant (API, action
 * confirmée dans le chat…). Les annotations de l'interface valent pour toutes ses implémentations.
 */
// MOCK-CIBLE:postgres — RIEN À CHANGER dans cette interface : la nouvelle implémentation (PostgreSQL) l'implémente
// telle quelle et hérite de ses @PreAuthorize. Bloc principal : backend/src/main/java/org/example/poc/service/InMemoryEventService.java
public interface EventService {

    /** Les événements qui correspondent au filtre, triés par date, au plus {@code limit}. */
    List<EventModel> search(EventFilter filter, int limit);

    List<EventModel> findAll();

    Optional<EventModel> findById(long id);

    @PreAuthorize("@eventPermissions.canCreate(authentication)")
    EventModel create(EventCreateRequest request);

    /** @throws IllegalArgumentException si l'événement n'existe pas */
    @PreAuthorize("@eventPermissions.canModify(authentication)")
    EventModel update(long id, EventUpdateRequest request);

    /** @throws IllegalArgumentException si l'événement n'existe pas */
    @PreAuthorize("@eventPermissions.canModify(authentication)")
    EventModel delete(long id);
}
