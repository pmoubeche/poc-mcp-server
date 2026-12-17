package org.example.poc.controller;

import java.util.List;

import org.example.poc.model.EventModel;
import org.example.poc.service.EventService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Liste des événements du service simulé, pour que l'IHM montre l'effet des outils. */
@RestController
@RequestMapping("/api/events")
public class EventController {

    private final EventService eventService;

    public EventController(EventService eventService) {
        this.eventService = eventService;
    }

    @GetMapping
    public List<EventModel> findAll() {
        return eventService.findAll();
    }
}
