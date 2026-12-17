package org.example.poc.mcp;

import java.util.List;

import org.example.poc.model.EventModel;
import org.example.poc.tool.EventSearchTool;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * Les outils exposés par le serveur MCP (endpoint {@code /mcp}) à des clients IA tiers :
 * Claude, ChatGPT, Le Chat, un IDE ou un autre agent.
 * <p>
 * Lecture seule, volontairement : les outils d'écriture ({@code EventProposalTool}) restent réservés au
 * chat de l'application, le seul à afficher les boutons de confirmation. Un client tiers les appellerait
 * avec sa propre interface, que nous ne contrôlons pas.
 * <p>
 * Les descriptions sont écrites pour un modèle qui ne voit pas nos instructions système : elles doivent
 * se suffire à elles-mêmes. La recherche elle-même est déléguée à {@link EventSearchTool}, comme dans le chat.
 */
@Component
public class EventMcpTools {

    private final EventSearchTool searchTool;

    public EventMcpTools(EventSearchTool searchTool) {
        this.searchTool = searchTool;
    }

    @McpTool(name = "searchEvents",
            title = "Rechercher des événements",
            description = """
                    Recherche des événements culturels (concerts, expositions, soirées, spectacles) en France.
                    Tous les critères sont optionnels ; ne renseigne que ceux donnés par l'utilisateur.
                    Les dates sont au format yyyy-MM-dd : calcule-les à partir de la date du jour.
                    Renvoie au plus 10 événements, triés par date. Lecture seule : ne modifie rien.""",
            annotations = @McpAnnotations(
                    title = "Rechercher des événements",
                    readOnlyHint = true,
                    destructiveHint = false,
                    idempotentHint = true,
                    openWorldHint = false))
    public List<EventModel> searchEvents(
            @McpToolParam(required = false, description = "Ville, par exemple Rennes") String city,
            @McpToolParam(required = false, description = "Première date incluse, format yyyy-MM-dd") String dateFrom,
            @McpToolParam(required = false, description = "Dernière date incluse, format yyyy-MM-dd ; pour un seul jour, la même date que dateFrom") String dateTo,
            @McpToolParam(required = false, description = "Mots du titre, par exemple Jazz au sous-sol") String text,
            @McpToolParam(required = false, description = "Tags, par exemple concert, jazz, expo, famille") List<String> tags,
            @McpToolParam(required = false, description = "Noms de lieux, par exemple Ubu") List<String> places,
            @McpToolParam(required = false, description = "Sources : shotgun ou instagram") List<String> sources
    ) {
        // Pas de ToolContext : hors du chat, aucun lien de navigation n'est produit.
        return searchTool.searchEvents(city, dateFrom, dateTo, text, tags, places, sources, null);
    }
}
