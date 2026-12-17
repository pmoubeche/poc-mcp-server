package org.example.poc.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

import org.example.poc.PostgresTestConfig;
import org.example.poc.model.EventCreateRequest;
import org.example.poc.model.EventFilter;
import org.example.poc.model.EventModel;
import org.example.poc.model.EventUpdateRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;

/**
 * La recherche et les écritures sur un vrai PostgreSQL (Testcontainers), avec les 11 événements de démonstration
 * du changeset dml-001 ; chaque test est annulé à la fin. Les droits ({@code @PreAuthorize}) sont testés ailleurs.
 */
@JdbcTest
@Import({JdbcEventService.class, PostgresTestConfig.class})
class JdbcEventServiceTest {

    /** Le changeset date les événements de démonstration à l'heure de Paris. */
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Europe/Paris"));

    @Autowired
    JdbcEventService service;

    private static EventFilter text(String text) {
        return new EventFilter(null, null, null, null, null, null, text);
    }

    @Test
    void theDemoEventsAreThere() {
        assertThat(service.findAll()).hasSize(11);
        assertThat(service.findById(1)).get().satisfies(jazz -> {
            assertThat(jazz.title()).isEqualTo("Concert jazz au Jardin Moderne");
            assertThat(jazz.date()).isEqualTo(TODAY);
            assertThat(jazz.startTime()).isEqualTo(LocalTime.of(20, 30));
            assertThat(jazz.tags()).containsExactly("concert", "jazz");
        });
    }

    @Test
    void filtersByCityIgnoringCaseAndAccents() {
        List<EventModel> events = service.search(new EventFilter("rénnes", null, null, null, null, null, null), 50);

        assertThat(events).hasSize(6).allMatch(e -> e.city().equals("Rennes"));
    }

    @Test
    void filtersByDateRangeAndTag() {
        List<EventModel> events = service.search(
                new EventFilter(null, TODAY, TODAY, null, List.of("JAZZ"), null, null), 50);

        assertThat(events).extracting(EventModel::title).containsExactly("Concert jazz au Jardin Moderne");
    }

    @Test
    void filtersBySourceAndPlace() {
        assertThat(service.search(new EventFilter(null, null, null, List.of("instagram"), null, null, null), 50))
                .hasSize(5).allMatch(e -> e.source().equals("instagram"));
        assertThat(service.search(new EventFilter(null, null, null, null, null, List.of("etage", "ubu"), null), 50))
                .extracting(EventModel::place).containsExactlyInAnyOrder("L'Étage", "Ubu");
    }

    @Test
    void findsAnEventByWordsOfItsTitleOrDescription() {
        assertThat(service.search(text("soiree ELECTRO"), 50)).extracting(EventModel::title)
                .containsExactly("Soirée électro");
        assertThat(service.search(text("le concert de jazz"), 50)).extracting(EventModel::title)
                .containsExactly("Concert jazz au Jardin Moderne");
        assertThat(service.search(text("lampe torche"), 50)).extracting(EventModel::title)
                .containsExactly("Visite nocturne du château");
    }

    @Test
    void likeWildcardsAreSearchedLiterally() {
        assertThat(service.search(text("%"), 50)).isEmpty();
        assertThat(service.search(new EventFilter("_", null, null, null, null, null, null), 50)).isEmpty();
    }

    @Test
    void limitsAndSortsTheResults() {
        List<EventModel> events = service.search(new EventFilter(null, null, null, null, null, null, null), 3);

        assertThat(events).hasSize(3);
        assertThat(service.findAll()).isSortedAccordingTo((a, b) -> a.date().compareTo(b.date()));
    }

    @Test
    void createdEventsCanBeFound() {
        EventModel created = service.create(new EventCreateRequest(
                "Concert test", null, TODAY.plusDays(30), null, "Brest", "La Carène", List.of("concert")));

        assertThat(created.id()).isEqualTo(12);
        assertThat(created.source()).isEqualTo("assistant");
        assertThat(created.startTime()).isNull();
        assertThat(service.search(new EventFilter("Brest", null, null, null, List.of("concert"), null, null), 10))
                .containsExactly(created);
    }

    @Test
    void anUpdateChangesOnlyTheGivenFields() {
        EventModel updated = service.update(2, new EventUpdateRequest(null, null, null, LocalTime.of(22, 0), null,
                "Antipode"));

        assertThat(updated.title()).isEqualTo("Soirée électro");
        assertThat(updated.startTime()).isEqualTo(LocalTime.of(22, 0));
        assertThat(updated.place()).isEqualTo("Antipode");
        assertThat(service.findById(2)).contains(updated);
    }

    @Test
    void aDeletedEventIsGone() {
        EventModel deleted = service.delete(3);

        assertThat(deleted.title()).isEqualTo("Marché de créateurs");
        assertThat(service.findById(3)).isEmpty();
        assertThatThrownBy(() -> service.delete(3)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.update(3, new EventUpdateRequest("x", null, null, null, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
