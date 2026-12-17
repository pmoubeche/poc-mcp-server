package org.example.poc.tool;

import static org.example.poc.tool.ToolArguments.blankToNull;
import static org.example.poc.tool.ToolArguments.parseDate;
import static org.example.poc.tool.ToolArguments.parseTime;
import static org.example.poc.tool.ToolArguments.requireText;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.example.poc.model.EventCreateRequest;
import org.example.poc.model.EventModel;
import org.example.poc.model.EventUpdateRequest;
import org.example.poc.model.ia.AssistantAction;
import org.example.poc.service.EventService;
import org.example.poc.security.EventPermissions;
import org.example.poc.service.ia.ChatTurn;
import org.example.poc.service.ia.EventCommand;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/**
 * Outils d'écriture (création, modification, suppression) : ils n'exécutent jamais rien.
 * Chacun valide les arguments et enregistre une proposition que l'utilisateur confirme ou annule
 * dans la fenêtre de chat ; seul l'endpoint de confirmation l'exécute.
 * <p>
 * Ils ne fonctionnent que dans le chat de l'application, qui fournit {@link ChatTurn} par le
 * {@link ToolContext}. Ils ne sont pas exposés par le serveur MCP : un client tiers n'affiche pas nos
 * boutons de confirmation.
 * <p>
 * La proposition enregistre une {@link EventCommand} (des données vérifiées) et un libellé construit ici à partir
 * de ces données : l'utilisateur confirme exactement ce qui sera exécuté. Les droits de l'utilisateur sont
 * consultés dès la proposition ({@link EventPermissions}) ; le service les vérifie de nouveau à l'exécution.
 */
@Component
public class EventProposalTool {

    private static final Logger log = LoggerFactory.getLogger(EventProposalTool.class);

    private static final DateTimeFormatter LABEL_DATE = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRENCH);

    private static final String PROPOSED = """
            Action proposée à l'utilisateur, PAS encore exécutée : « %s ». \
            Dis-lui de la vérifier puis de cliquer sur Confirmer ou Annuler dans la fenêtre de chat. \
            N'affirme jamais qu'elle est faite.""";

    private final EventService eventService;
    private final EventPermissions permissions;

    public EventProposalTool(EventService eventService, EventPermissions permissions) {
        this.eventService = eventService;
        this.permissions = permissions;
    }

    @Tool(description = """
            Propose à l'utilisateur de créer un événement. Ne crée rien : l'utilisateur confirme ensuite dans le chat.
            N'appelle cet outil que si l'utilisateur demande de créer un événement et que tu connais titre, date, ville et lieu.""")
    public String proposeEventCreation(
            @ToolParam(description = "Titre de l'événement") String title,
            @ToolParam(description = "Date, au format yyyy-MM-dd") String date,
            @ToolParam(description = "Ville") String city,
            @ToolParam(description = "Nom du lieu") String place,
            @ToolParam(required = false, description = "Heure de début, au format HH:mm") String startTime,
            @ToolParam(required = false, description = "Courte description") String description,
            @ToolParam(required = false, description = "Tags, par exemple concert, jazz") List<String> tags,
            ToolContext toolContext
    ) {
        log.info("Outil proposeEventCreation(title={}, date={}, city={}, place={})", title, date, city, place);
        ChatTurn turn = ChatTurn.from(toolContext);
        requireRight(permissions.canCreate(turn.user()), "créer un événement");
        requireText(title, "title");
        requireText(city, "city");
        requireText(place, "place");
        LocalDate parsedDate = parseDate(date);
        if (parsedDate == null) {
            throw new IllegalArgumentException("La date est obligatoire, au format yyyy-MM-dd");
        }
        EventCreateRequest request = new EventCreateRequest(
                title.strip(), description, parsedDate, parseTime(startTime), city.strip(), place.strip(), tags);

        String label = "Créer « %s » le %s, %s (%s)".formatted(
                request.title(), when(request.date(), request.startTime()), request.place(), request.city());
        AssistantAction action = turn.propose(new EventCommand.CreateEvent(request), label);
        return PROPOSED.formatted(action.label());
    }

    @Tool(description = """
            Propose à l'utilisateur de modifier un événement existant. Ne modifie rien : l'utilisateur confirme ensuite dans le chat.
            Trouve d'abord l'identifiant avec searchEvents. Ne renseigne que les champs à changer.""")
    public String proposeEventUpdate(
            @ToolParam(description = "Identifiant (id) de l'événement, renvoyé par searchEvents") Long eventId,
            @ToolParam(required = false, description = "Nouveau titre") String title,
            @ToolParam(required = false, description = "Nouvelle date, au format yyyy-MM-dd") String date,
            @ToolParam(required = false, description = "Nouvelle heure de début, au format HH:mm") String startTime,
            @ToolParam(required = false, description = "Nouvelle ville") String city,
            @ToolParam(required = false, description = "Nouveau lieu") String place,
            @ToolParam(required = false, description = "Nouvelle description") String description,
            ToolContext toolContext
    ) {
        log.info("Outil proposeEventUpdate(eventId={}, title={}, date={}, startTime={}, city={}, place={})",
                eventId, title, date, startTime, city, place);
        ChatTurn turn = ChatTurn.from(toolContext);
        requireRight(permissions.canModify(turn.user()), "modifier un événement (réservé aux administrateurs)");
        EventModel event = existing(eventId);
        EventUpdateRequest request = new EventUpdateRequest(
                blankToNull(title), blankToNull(description), parseDate(date), parseTime(startTime),
                blankToNull(city), blankToNull(place));
        if (request.isEmpty()) {
            throw new IllegalArgumentException("Indique au moins un champ à modifier");
        }

        List<String> changes = new ArrayList<>();
        if (request.title() != null) changes.add("titre → « " + request.title() + " »");
        if (request.date() != null) changes.add("date → " + request.date().format(LABEL_DATE));
        if (request.startTime() != null) changes.add("heure → " + request.startTime());
        if (request.place() != null) changes.add("lieu → " + request.place());
        if (request.city() != null) changes.add("ville → " + request.city());
        if (request.description() != null) changes.add("description mise à jour");
        String label = "Modifier « %s » (n° %d) : %s".formatted(event.title(), event.id(), String.join(", ", changes));

        AssistantAction action = turn.propose(new EventCommand.UpdateEvent(event.id(), request), label);
        return PROPOSED.formatted(action.label());
    }

    @Tool(description = """
            Propose à l'utilisateur de supprimer un événement. Ne supprime rien : l'utilisateur confirme ensuite dans le chat.
            Trouve d'abord l'identifiant avec searchEvents.""")
    public String proposeEventDeletion(
            @ToolParam(description = "Identifiant (id) de l'événement, renvoyé par searchEvents") Long eventId,
            ToolContext toolContext
    ) {
        log.info("Outil proposeEventDeletion(eventId={})", eventId);
        ChatTurn turn = ChatTurn.from(toolContext);
        requireRight(permissions.canModify(turn.user()), "supprimer un événement (réservé aux administrateurs)");
        EventModel event = existing(eventId);
        String label = "Supprimer « %s » du %s, %s (%s)".formatted(
                event.title(), when(event.date(), event.startTime()), event.place(), event.city());
        AssistantAction action = turn.propose(new EventCommand.DeleteEvent(event.id()), label);
        return PROPOSED.formatted(action.label());
    }

    /** Le message est renvoyé au modèle, qui l'explique à l'utilisateur au lieu de proposer l'action. */
    private static void requireRight(boolean allowed, String what) {
        if (!allowed) {
            throw new IllegalStateException("L'utilisateur connecté n'a pas le droit de " + what
                    + ". Ne propose pas l'action : explique-le-lui.");
        }
    }

    private EventModel existing(Long eventId) {
        if (eventId == null) {
            throw new IllegalArgumentException("L'identifiant eventId est obligatoire ; utilise searchEvents pour le trouver");
        }
        return eventService.findById(eventId).orElseThrow(() -> new IllegalArgumentException(
                "Aucun événement n° " + eventId + " ; utilise searchEvents pour trouver le bon identifiant"));
    }

    private static String when(LocalDate date, LocalTime time) {
        return date.format(LABEL_DATE) + (time != null ? " à " + time : "");
    }
}
