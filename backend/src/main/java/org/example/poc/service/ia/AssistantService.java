package org.example.poc.service.ia;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.example.poc.config.AssistantProperties;
import org.example.poc.model.ia.AssistantAction;
import org.example.poc.model.ia.AssistantResponse;
import org.example.poc.tool.EventProposalTool;
import org.example.poc.tool.EventSearchTool;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.session.EventFilter;
import org.springframework.ai.session.CreateSessionRequest;
import org.springframework.ai.session.Session;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

/**
 * L'assistant : le ChatClient de Spring AI appelle le LLM (llama-server, API compatible OpenAI)
 * et exécute lui-même les outils que le modèle demande, jusqu'à la réponse finale.
 */
@Service
public class AssistantService {

    private static final Logger log = LoggerFactory.getLogger(AssistantService.class);

    private static final DateTimeFormatter WEEKDAY = DateTimeFormatter.ofPattern("EEEE", Locale.FRENCH);

    /**
     * Pas d'accolades dans ce texte : Spring AI le traite comme un template.
     * Les dates sont précalculées : un petit modèle se trompe souvent en calculant « samedi » ou « ce week-end ».
     */
    private static final String INSTRUCTIONS = """
            Tu es l'assistant d'une application qui recense des événements : concerts, expositions, soirées, spectacles.
            Calendrier des 7 prochains jours (format yyyy-MM-dd) : %s.
            Ce week-end = du %s au %s.
            Pour trouver des événements, utilise l'outil searchEvents avec les dates de ce calendrier. Pour un jour plus lointain, calcule la date à partir d'aujourd'hui.
            Tu ne peux rien créer, modifier ni supprimer toi-même. Les outils proposeEventCreation, proposeEventUpdate et proposeEventDeletion ne font que proposer l'action : l'utilisateur la confirme ou l'annule avec les boutons de la fenêtre de chat. Ne dis jamais qu'une action est faite tant que l'utilisateur ne l'a pas confirmée.
            Pour modifier ou supprimer, trouve d'abord l'identifiant de l'événement avec searchEvents. Pour créer, il faut le titre, la date, la ville et le lieu : demande ce qui manque.
            N'invente jamais d'événement : ne cite que ceux renvoyés par les outils. Si aucun ne correspond, dis-le.
            Réponds en français, de façon concise.""";

    /** Métadonnée de la conversation : l'utilisateur à qui elle appartient (voir {@link #checkOwner}). */
    // MOCK-CIBLE:spring-ai-session — RIEN À CHANGER ici : avec le dépôt JDBC, la métadonnée est stockée en base avec
    // la conversation ; elle permet aussi de lister « mes conversations » (findByMetadata). Bloc principal : backend/src/main/java/org/example/poc/config/SessionConfig.java
    static final String OWNER = "owner";

    private static final String DEFAULT_PROPOSAL_TEXT = "Voici ce que je propose. Vérifiez, puis confirmez ou annulez :";

    private final ChatClient chatClient;
    private final Semaphore llmSlots;
    private final AssistantProperties properties;
    private final PendingActionService pendingActions;
    private final SessionService sessions;

    public AssistantService(ChatClient.Builder builder, EventSearchTool searchTool, EventProposalTool proposalTool,
                            SessionService sessions,
                            PendingActionService pendingActions, AssistantProperties properties) {
        this.properties = properties;
        this.pendingActions = pendingActions;
        this.sessions = sessions;
        this.llmSlots = new Semaphore(properties.maxConcurrentRequests(), true);
        // Construit une seule fois : le ChatClient est thread-safe et réutilisable.
        this.chatClient = builder
                .defaultTools(searchTool, proposalTool)
                .defaultAdvisors(SessionAdvisors.builder(sessions)
                        // Fenêtre glissante : le prompt ne grossit pas indéfiniment au fil de la conversation.
                        .memory(memory -> memory.eventFilter(EventFilter.lastN(properties.historySize())))
                        .build())
                .build();
    }

    /**
     * Un tour de conversation pour l'utilisateur connecté.
     *
     * @throws ConversationNotFoundException si la conversation appartient à un autre utilisateur
     */
    public AssistantResponse chat(String conversationId, String message, Authentication user) {
        String id = conversationId != null ? conversationId : UUID.randomUUID().toString();
        checkOwner(id, user);
        acquireSlot();
        long start = System.nanoTime();
        // Les outils y lisent l'utilisateur et y déposent leurs propositions et liens ; le ToolContext n'est jamais
        // envoyé au modèle.
        ChatTurn turn = new ChatTurn(id, user, pendingActions);
        try {
            ChatResponse response = chatClient.prompt()
                    .system(instructions(LocalDate.now()))
                    .user(message)
                    .advisors(SessionAdvisors.session(id))
                    .toolContext(Map.of(ChatTurn.TOOL_CONTEXT_KEY, turn))
                    .call()
                    .chatResponse();
            logUsage(id, response, start);
            List<AssistantAction> actions = turn.actions();
            String content = response != null && response.getResult() != null
                    ? response.getResult().getOutput().getText()
                    : null;
            if (content == null || content.isBlank()) {
                if (actions.isEmpty()) {
                    throw new IllegalStateException("Réponse vide du modèle");
                }
                content = DEFAULT_PROPOSAL_TEXT;
            }
            return new AssistantResponse(id, UUID.randomUUID().toString(), content, actions, turn.links(),
                    AssistantResponse.Status.COMPLETE);
        } catch (RuntimeException e) {
            log.warn("Échec de l'appel au LLM (conversation {}) : {}", id, e.toString());
            throw new LlmUnavailableException(e);
        } finally {
            llmSlots.release();
        }
    }

    /**
     * Crée la conversation au nom de l'utilisateur, ou vérifie qu'elle est bien la sienne : un identifiant de
     * conversation ne suffit pas pour lire l'historique d'un autre.
     */
    private void checkOwner(String conversationId, Authentication user) {
        Session session = sessions.findOrCreate(CreateSessionRequest.builder()
                .id(conversationId)
                .metadata(OWNER, user.getName())
                .build());
        if (!user.getName().equals(session.metadata().get(OWNER))) {
            log.warn("{} a demandé la conversation {}, qui ne lui appartient pas", user.getName(), conversationId);
            throw new ConversationNotFoundException();
        }
    }

    static String instructions(LocalDate today) {
        LocalDate saturday = today.getDayOfWeek() == DayOfWeek.SUNDAY
                ? today.minusDays(1)
                : today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY));
        String calendar = IntStream.range(0, 7)
                .mapToObj(i -> {
                    LocalDate day = today.plusDays(i);
                    String label = day.format(WEEKDAY) + " " + day;
                    return switch (i) {
                        case 0 -> label + " (aujourd'hui)";
                        case 1 -> label + " (demain)";
                        default -> label;
                    };
                })
                .collect(Collectors.joining(", "));
        return INSTRUCTIONS.formatted(calendar, saturday, saturday.plusDays(1));
    }

    /** Durée et tokens consommés : à surveiller, le contexte de llama-server est limité (option -c). */
    private static void logUsage(String conversationId, ChatResponse response, long start) {
        long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        Usage usage = response != null ? response.getMetadata().getUsage() : null;
        log.info("Réponse du LLM en {} ms (conversation {}) : {} tokens de prompt, {} tokens générés",
                millis, conversationId,
                usage != null ? usage.getPromptTokens() : "?",
                usage != null ? usage.getCompletionTokens() : "?");
    }

    /** llama-server traite un nombre fixe de requêtes en parallèle (ses slots) : on n'en envoie pas plus. */
    private void acquireSlot() {
        try {
            if (!llmSlots.tryAcquire(properties.queueTimeout().toMillis(), TimeUnit.MILLISECONDS)) {
                throw new AssistantBusyException();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssistantBusyException();
        }
    }
}
