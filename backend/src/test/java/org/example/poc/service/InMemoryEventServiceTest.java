package org.example.poc.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;

import org.example.poc.model.EventCreateRequest;
import org.example.poc.model.EventFilter;
import org.example.poc.model.EventModel;
import org.junit.jupiter.api.Test;

class InMemoryEventServiceTest {

    private final InMemoryEventService service = new InMemoryEventService();

    @Test
    void filtersByCityIgnoringCaseAndAccents() {
        List<EventModel> events = service.search(new EventFilter("rénnes", null, null, null, null, null, null), 50);

        assertThat(events).isNotEmpty().allMatch(e -> e.city().equals("Rennes"));
    }

    @Test
    void filtersByDateRangeAndTag() {
        LocalDate today = LocalDate.now();
        List<EventModel> events = service.search(
                new EventFilter(null, today, today, null, List.of("jazz"), null, null), 50);

        assertThat(events).extracting(EventModel::title).containsExactly("Concert jazz au Jardin Moderne");
    }

    @Test
    void findsAnEventByWordsOfItsTitle() {
        List<EventModel> events = service.search(
                new EventFilter(null, null, null, null, null, null, "soiree ELECTRO"), 50);

        assertThat(events).extracting(EventModel::title).containsExactly("Soirée électro");
    }

    @Test
    void limitsAndSortsTheResults() {
        List<EventModel> events = service.search(new EventFilter(null, null, null, null, null, null, null), 3);

        assertThat(events).hasSize(3);
        assertThat(events).isSortedAccordingTo((a, b) -> a.date().compareTo(b.date()));
    }

    @Test
    void createdEventsCanBeFound() {
        LocalDate date = LocalDate.now().plusDays(30);
        EventModel created = service.create(new EventCreateRequest(
                "Concert test", null, date, null, "Brest", "La Carène", List.of("concert")));

        assertThat(created.id()).isNotNull();
        assertThat(created.source()).isEqualTo("assistant");
        assertThat(service.search(new EventFilter("Brest", null, null, null, null, null, null), 10))
                .containsExactly(created);
    }
}
