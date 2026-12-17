package org.example.poc.service;

import java.text.Normalizer;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import org.example.poc.model.EventCreateRequest;
import org.example.poc.model.EventFilter;
import org.example.poc.model.EventModel;
import org.example.poc.model.EventUpdateRequest;
import org.springframework.stereotype.Service;

/*
 * MOCK-CIBLE:postgres — Événements simulés en mémoire
 *
 * AUJOURD'HUI    : cette classe crée au démarrage un jeu d'événements de démonstration (Rennes, Nantes, Paris), datés
 *                  à partir du jour courant, dans une liste en mémoire ; create, update et delete modifient cette liste.
 * CIBLE          : les événements réels, ceux d'event-finder, dans PostgreSQL.
 *   DÉCISION HUMAINE : la source des événements (base d'event-finder partagée, ou API d'event-finder).
 *   À VÉRIFIER AVANT DE CODER : le schéma réel des événements dans le dépôt event-finder (tables, colonnes, lieux,
 *   tags, sources). Ne pas inventer ce schéma : le lire, ou le demander.
 *   1. Créer une implémentation de EventService branchée sur ce schéma (JdbcClient, ou Spring Data JPA comme
 *      event-finder), annotée @Service.
 *   2. search(EventFilter filter, int limit) : tous les critères d'EventFilter sont optionnels (city, dateFrom, dateTo,
 *      sources, tags, places, text) ; text est cherché dans le titre et la description (to_tsvector('french', …) ou
 *      ILIKE) ; tri par date puis heure ; LIMIT :limit. Mêmes résultats attendus qu'avec cette version en mémoire.
 *   3. create, update et delete : @Transactional ; identifiant généré par la base.
 *   4. Déplacer cette classe dans backend/src/test/java (même paquet, sans @Service) : InMemoryEventServiceTest et
 *      PendingActionServiceTest l'instancient. AssistantServiceTest (@SpringBootTest) suppose ses données
 *      (ex. événement n° 1 = concert de jazz à Rennes) : la déclarer en @Bean @Primary dans une @TestConfiguration.
 * NE PAS CHANGER : - les @PreAuthorize sont sur l'interface EventService : ils s'appliquent à la nouvelle classe ;
 *                    ne pas les retirer ni les déplacer ;
 *                  - EventSearchTool, EventProposalTool, EventMcpTools et le serveur MCP (lecture seule) restent tels quels.
 * VÉRIFIER       : ./mvnw test ; ajouter un test de la recherche sur un PostgreSQL Testcontainers.
 * PLAN           : docs/migration-cible.md, étape 5.
 * QUAND C'EST FAIT : supprimer ce bloc et le renvoi « MOCK-CIBLE:postgres » d'EventService.
 */
/**
 * Service simulé : un jeu d'événements en mémoire, daté par rapport au jour de démarrage
 * pour que « ce week-end » ou « samedi » trouvent toujours quelque chose (voir le bloc MOCK-CIBLE ci-dessus).
 */
@Service
public class InMemoryEventService implements EventService {

    private static final Comparator<EventModel> BY_DATE = Comparator
            .comparing(EventModel::date)
            .thenComparing(EventModel::startTime, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(EventModel::id);

    private final Map<Long, EventModel> events = new ConcurrentHashMap<>();
    private final AtomicLong ids = new AtomicLong();

    public InMemoryEventService() {
        LocalDate today = LocalDate.now();
        LocalDate saturday = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY));
        LocalDate sunday = saturday.plusDays(1);

        seed("Concert jazz au Jardin Moderne", "Quartet de jazz manouche, entrée libre.", today, "20:30",
                "Rennes", "Jardin Moderne", "shotgun", "concert", "jazz");
        seed("Soirée électro", "DJ sets techno et house jusqu'à 4 h.", saturday, "23:00",
                "Rennes", "Ubu", "shotgun", "soirée", "électro");
        seed("Marché de créateurs", "Artisans locaux, food trucks et ateliers pour enfants.", sunday, "10:00",
                "Rennes", "Halle Martenot", "instagram", "marché", "famille");
        seed("Expo photo « Bretagne sauvage »", "Tirages grand format, visite guidée à 15 h.", today.plusDays(2), "14:00",
                "Rennes", "Les Champs Libres", "instagram", "expo", "photo");
        seed("Concert pop-rock : Les Ondes", "Release party du premier album, première partie locale.", saturday, "20:30",
                "Rennes", "L'Étage", "shotgun", "concert", "pop", "rock");
        seed("Stand-up : plateau d'humoristes", "Cinq humoristes de la scène locale.", saturday, "20:00",
                "Rennes", "Le Diapason", "shotgun", "humour", "spectacle");
        seed("Concert rock", "Trois groupes de rock indé.", saturday, "21:00",
                "Nantes", "Le Ferrailleur", "shotgun", "concert", "rock");
        seed("Festival de courts-métrages", "Sélection de films courts européens.", sunday, "16:00",
                "Nantes", "Cinéma Katorza", "instagram", "cinéma", "festival");
        seed("Visite nocturne du château", "Visite contée à la lampe torche.", today.plusDays(5), "21:30",
                "Nantes", "Château des ducs de Bretagne", "instagram", "visite", "famille");
        seed("Jam session blues", "Scène ouverte, venez avec votre instrument.", today.plusDays(1), "21:00",
                "Paris", "Caveau de la Huchette", "shotgun", "concert", "blues");
        seed("Salon du vinyle", "Disquaires et collectionneurs.", sunday, "11:00",
                "Paris", "La Bellevilloise", "instagram", "salon", "musique");
    }

    @Override
    public List<EventModel> search(EventFilter filter, int limit) {
        return events.values().stream()
                .filter(e -> matches(filter.city(), e.city()))
                .filter(e -> filter.dateFrom() == null || !e.date().isBefore(filter.dateFrom()))
                .filter(e -> filter.dateTo() == null || !e.date().isAfter(filter.dateTo()))
                .filter(e -> matchesAny(filter.sources(), List.of(e.source())))
                .filter(e -> matchesAny(filter.tags(), e.tags()))
                .filter(e -> matchesAny(filter.places(), List.of(e.place())))
                .filter(e -> matchesWords(filter.text(), e.title() + " " + e.description()))
                .sorted(BY_DATE)
                .limit(limit)
                .toList();
    }

    @Override
    public List<EventModel> findAll() {
        return events.values().stream().sorted(BY_DATE).toList();
    }

    @Override
    public Optional<EventModel> findById(long id) {
        return Optional.ofNullable(events.get(id));
    }

    @Override
    public EventModel update(long id, EventUpdateRequest request) {
        EventModel updated = events.computeIfPresent(id, (key, e) -> new EventModel(
                e.id(),
                request.title() != null ? request.title() : e.title(),
                request.description() != null ? request.description() : e.description(),
                request.date() != null ? request.date() : e.date(),
                request.startTime() != null ? request.startTime() : e.startTime(),
                request.city() != null ? request.city() : e.city(),
                request.place() != null ? request.place() : e.place(),
                e.source(),
                e.tags()));
        if (updated == null) {
            throw new IllegalArgumentException("L'événement n°" + id + " n'existe plus");
        }
        return updated;
    }

    @Override
    public EventModel delete(long id) {
        EventModel removed = events.remove(id);
        if (removed == null) {
            throw new IllegalArgumentException("L'événement n°" + id + " n'existe plus");
        }
        return removed;
    }

    @Override
    public EventModel create(EventCreateRequest request) {
        long id = ids.incrementAndGet();
        EventModel event = new EventModel(id, request.title(), request.description(), request.date(),
                request.startTime(), request.city(), request.place(), "assistant",
                request.tags() == null ? List.of() : List.copyOf(request.tags()));
        events.put(id, event);
        return event;
    }

    private void seed(String title, String description, LocalDate date, String time,
                      String city, String place, String source, String... tags) {
        long id = ids.incrementAndGet();
        events.put(id, new EventModel(id, title, description, date, LocalTime.parse(time),
                city, place, source, List.of(tags)));
    }

    /** Comparaison souple : casse et accents ignorés, recherche par sous-chaîne. */
    private static boolean matches(String wanted, String actual) {
        return wanted == null || wanted.isBlank() || normalize(actual).contains(normalize(wanted));
    }

    /**
     * Tous les mots significatifs (4 lettres et plus) du texte doivent apparaître :
     * « le concert de jazz » trouve « Concert jazz au Jardin Moderne ».
     */
    private static boolean matchesWords(String wanted, String actual) {
        if (wanted == null || wanted.isBlank()) {
            return true;
        }
        String haystack = normalize(actual);
        List<String> words = Arrays.stream(normalize(wanted).split("[^\\p{L}\\p{N}]+"))
                .filter(word -> word.length() >= 4)
                .toList();
        return words.isEmpty()
                ? haystack.contains(normalize(wanted).strip())
                : words.stream().allMatch(haystack::contains);
    }

    private static boolean matchesAny(Collection<String> wanted, Collection<String> actual) {
        if (wanted == null || wanted.isEmpty()) {
            return true;
        }
        return wanted.stream().anyMatch(w -> actual.stream().anyMatch(a -> matches(w, a)));
    }

    private static String normalize(String value) {
        if (value == null) {
            return "";
        }
        return Normalizer.normalize(value, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .trim();
    }
}
