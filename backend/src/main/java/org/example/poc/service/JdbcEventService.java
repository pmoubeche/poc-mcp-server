package org.example.poc.service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.example.poc.model.EventCreateRequest;
import org.example.poc.model.EventFilter;
import org.example.poc.model.EventModel;
import org.example.poc.model.EventUpdateRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Les événements de la table {@code event} (changesets 005 et dml-001).
 * <p>
 * Recherche souple, faite par PostgreSQL : casse et accents ignorés (extension unaccent), sous-chaînes ; tous les
 * critères du filtre sont facultatifs. Les droits sont vérifiés par les {@code @PreAuthorize} de {@link EventService}.
 */
@Service
public class JdbcEventService implements EventService {

    private static final String COLUMNS = "id, title, description, event_date, start_time, city, place, source, tags";
    private static final String ORDER = " ORDER BY event_date, start_time NULLS LAST, id";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JdbcClient jdbc;

    public JdbcEventService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<EventModel> search(EventFilter filter, int limit) {
        Conditions where = new Conditions();
        where.contains("city", filter.city());
        if (filter.dateFrom() != null) {
            where.add("event_date >= :dateFrom", "dateFrom", filter.dateFrom());
        }
        if (filter.dateTo() != null) {
            where.add("event_date <= :dateTo", "dateTo", filter.dateTo());
        }
        where.containsAny("source", filter.sources());
        where.containsAny("place", filter.places());
        where.containsAny("tag", filter.tags(), "EXISTS (SELECT 1 FROM jsonb_array_elements_text(tags) AS tag WHERE ", ")");
        where.containsWords("title || ' ' || coalesce(description, '')", filter.text());
        where.params.put("limit", limit);
        return jdbc.sql("SELECT " + COLUMNS + " FROM event" + where.sql() + ORDER + " LIMIT :limit")
                .params(where.params)
                .query(JdbcEventService::toEvent)
                .list();
    }

    @Override
    public List<EventModel> findAll() {
        return jdbc.sql("SELECT " + COLUMNS + " FROM event" + ORDER).query(JdbcEventService::toEvent).list();
    }

    @Override
    public Optional<EventModel> findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM event WHERE id = :id")
                .param("id", id)
                .query(JdbcEventService::toEvent)
                .optional();
    }

    @Override
    public EventModel create(EventCreateRequest request) {
        return jdbc.sql("""
                        INSERT INTO event (source, title, description, event_date, start_time, city, place, tags)
                        VALUES ('assistant', :title, :description, :date, :startTime, :city, :place, CAST(:tags AS jsonb))
                        RETURNING\s""" + COLUMNS)
                .param("title", request.title())
                .param("description", request.description())
                .param("date", request.date())
                .param("startTime", request.startTime())
                .param("city", request.city())
                .param("place", request.place())
                .param("tags", JSON.writeValueAsString(request.tags() == null ? List.of() : request.tags()))
                .query(JdbcEventService::toEvent)
                .single();
    }

    /** Un champ null de la requête garde la valeur en base. */
    @Override
    public EventModel update(long id, EventUpdateRequest request) {
        return jdbc.sql("""
                        UPDATE event SET title       = COALESCE(:title, title),
                                         description = COALESCE(:description, description),
                                         event_date  = COALESCE(:date, event_date),
                                         start_time  = COALESCE(:startTime, start_time),
                                         city        = COALESCE(:city, city),
                                         place       = COALESCE(:place, place)
                        WHERE id = :id
                        RETURNING\s""" + COLUMNS)
                .param("title", request.title())
                .param("description", request.description())
                .param("date", request.date())
                .param("startTime", request.startTime())
                .param("city", request.city())
                .param("place", request.place())
                .param("id", id)
                .query(JdbcEventService::toEvent)
                .optional()
                .orElseThrow(() -> gone(id));
    }

    @Override
    public EventModel delete(long id) {
        return jdbc.sql("DELETE FROM event WHERE id = :id RETURNING " + COLUMNS)
                .param("id", id)
                .query(JdbcEventService::toEvent)
                .optional()
                .orElseThrow(() -> gone(id));
    }

    private static IllegalArgumentException gone(long id) {
        return new IllegalArgumentException("L'événement n°" + id + " n'existe plus");
    }

    private static EventModel toEvent(ResultSet row, int rowNumber) throws SQLException {
        return new EventModel(
                row.getLong("id"),
                row.getString("title"),
                row.getString("description"),
                row.getObject("event_date", LocalDate.class),
                row.getObject("start_time", LocalTime.class),
                row.getString("city"),
                row.getString("place"),
                row.getString("source"),
                List.of(JSON.readValue(row.getString("tags"), String[].class)));
    }

    /** Les conditions de la recherche et leurs paramètres nommés. */
    private static final class Conditions {
        private final List<String> clauses = new ArrayList<>();
        private final Map<String, Object> params = new HashMap<>();

        void add(String clause, String name, Object value) {
            clauses.add(clause);
            params.put(name, value);
        }

        /** {@code column} contient {@code wanted}, sans tenir compte de la casse ni des accents. */
        void contains(String column, String wanted) {
            if (wanted != null && !wanted.isBlank()) {
                clauses.add(like(column, param(wanted)));
            }
        }

        /** {@code column} contient au moins une des valeurs ; {@code prefix} et {@code suffix} entourent le OU. */
        void containsAny(String column, List<String> wanted, String prefix, String suffix) {
            List<String> values = wanted == null ? List.of() : wanted.stream().filter(v -> v != null && !v.isBlank()).toList();
            if (!values.isEmpty()) {
                List<String> alternatives = values.stream().map(value -> like(column, param(value))).toList();
                clauses.add(prefix + "(" + String.join(" OR ", alternatives) + ")" + suffix);
            }
        }

        void containsAny(String column, List<String> wanted) {
            containsAny(column, wanted, "", "");
        }

        /**
         * Tous les mots significatifs (4 lettres et plus) doivent apparaître : « le concert de jazz » trouve
         * « Concert jazz au Jardin Moderne ». Sans mot de 4 lettres, le texte entier est cherché.
         */
        void containsWords(String expression, String text) {
            if (text == null || text.isBlank()) {
                return;
            }
            String normalized = normalize(text);
            List<String> words = Arrays.stream(normalized.split("[^\\p{L}\\p{N}]+"))
                    .filter(word -> word.length() >= 4)
                    .toList();
            for (String word : words.isEmpty() ? List.of(normalized.strip()) : words) {
                clauses.add(like(expression, param(word)));
            }
        }

        String sql() {
            return clauses.isEmpty() ? "" : " WHERE " + String.join(" AND ", clauses);
        }

        /** Ajoute la valeur, échappée pour LIKE (% et _ cherchés tels quels), et renvoie le nom du paramètre. */
        private String param(String value) {
            String name = "p" + params.size();
            params.put(name, value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_"));
            return name;
        }

        private static String like(String expression, String param) {
            return "lower(unaccent(" + expression + ")) LIKE '%' || lower(unaccent(:" + param + ")) || '%'";
        }

        private static String normalize(String value) {
            return Normalizer.normalize(value, Normalizer.Form.NFD)
                    .replaceAll("\\p{M}", "")
                    .toLowerCase(Locale.ROOT);
        }
    }
}
