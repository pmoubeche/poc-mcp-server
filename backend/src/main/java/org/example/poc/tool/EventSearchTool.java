package org.example.poc.tool;

import static org.example.poc.tool.ToolArguments.blankToNull;
import static org.example.poc.tool.ToolArguments.parseDate;

import java.util.List;

import org.example.poc.model.EventFilter;
import org.example.poc.model.EventModel;
import org.example.poc.model.ia.ClientAction;
import org.example.poc.service.EventService;
import org.example.poc.service.ia.ChatTurn;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/**
 * Outil de lecture : exécuté directement, sans confirmation. C'est le seul outil que le serveur MCP
 * expose aussi à des clients IA tiers (voir {@code EventMcpTools}).
 * <p>
 * Pas de logique métier ici : l'outil traduit les arguments du modèle et délègue à {@link EventService}.
 * Si un outil lève une exception, Spring AI renvoie son message au modèle, qui peut corriger son appel.
 * <p>
 * Dans le chat, la recherche ajoute aussi un lien « Afficher dans la liste » : le front filtre sa liste sur les
 * événements trouvés, sans que le LLM ait à le demander.
 */
@Component
public class EventSearchTool {

    private static final Logger log = LoggerFactory.getLogger(EventSearchTool.class);

    /** Borne la taille du résultat renvoyé au modèle : chaque événement consomme du contexte. */
    static final int MAX_RESULTS = 10;

    private final EventService eventService;

    public EventSearchTool(EventService eventService) {
        this.eventService = eventService;
    }

    @Tool(description = """
            Recherche des événements selon une ville, une période, des mots du titre, des tags, des lieux et/ou des sources.
            Utilise cet outil dès qu'un utilisateur cherche des événements, et pour trouver l'identifiant d'un événement à modifier ou supprimer.
            Tous les critères sont optionnels : ne renseigne que ceux que l'utilisateur a donnés.
            Renvoie au plus 10 événements, triés par date, avec leur identifiant (id).""")
    public List<EventModel> searchEvents(
            @ToolParam(required = false, description = "Ville recherchée, par exemple Rennes") String city,
            @ToolParam(required = false, description = "Première date incluse, au format yyyy-MM-dd") String dateFrom,
            @ToolParam(required = false, description = "Dernière date incluse, au format yyyy-MM-dd. Pour un seul jour, la même date que dateFrom") String dateTo,
            @ToolParam(required = false, description = "Mots du titre de l'événement, par exemple Jazz au sous-sol") String text,
            @ToolParam(required = false, description = "Tags recherchés, par exemple concert, jazz, expo, famille") List<String> tags,
            @ToolParam(required = false, description = "Noms des lieux, seulement si l'utilisateur en cite un") List<String> places,
            @ToolParam(required = false, description = "Sources (shotgun, instagram), seulement si l'utilisateur en cite une") List<String> sources,
            ToolContext toolContext
    ) {
        log.info("Outil searchEvents(city={}, dateFrom={}, dateTo={}, text={}, tags={}, places={}, sources={})",
                city, dateFrom, dateTo, text, tags, places, sources);
        EventFilter filter = new EventFilter(
                city, parseDate(dateFrom), parseDate(dateTo), sources, tags, places, blankToNull(text));
        List<EventModel> found = eventService.search(filter, MAX_RESULTS);
        if (!found.isEmpty()) {
            ChatTurn.find(toolContext).ifPresent(turn -> turn.link(ClientAction.showEvents(
                    found.size() == 1 ? "Afficher dans la liste" : "Afficher ces " + found.size() + " événements dans la liste",
                    found.stream().map(EventModel::id).toList())));
        }
        return found;
    }
}
