package org.example.poc.service.ia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.function.Supplier;
import java.util.concurrent.CopyOnWriteArrayList;

import org.example.poc.PostgresTestConfig;
import org.example.poc.model.EventModel;
import org.example.poc.model.ia.AssistantAction;
import org.example.poc.model.ia.AssistantAction.ActionType;
import org.example.poc.model.ia.ActionResult;
import org.example.poc.model.ia.AssistantResponse;
import org.example.poc.model.ia.ClientAction;
import org.example.poc.service.EventService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

/** L'assistant face à un modèle scripté : ni llama-server, ni réseau, ni clé. */
@SpringBootTest(properties = {"spring.ai.model.chat=none", "poc.accounts.user-password=test",
        "poc.accounts.admin-password=test"})
@Import(PostgresTestConfig.class)
class AssistantServiceTest {

    static final String NEW_EVENT_TITLE = "Jazz test " + System.nanoTime();
    static final String NEW_EVENT_DATE = LocalDate.now().plusDays(3).toString();
    static final Authentication DEMO = UsernamePasswordAuthenticationToken.authenticated("demo", null,
            AuthorityUtils.createAuthorityList("ROLE_USER"));
    static final Authentication ADMIN = UsernamePasswordAuthenticationToken.authenticated("admin", null,
            AuthorityUtils.createAuthorityList("ROLE_USER", "ROLE_ADMIN"));

    /**
     * À chaque nouvelle question, demande l'outil qui correspond au premier mot
     * (« Crée », « Supprime », sinon une recherche), puis répond une fois le résultat reçu.
     */
    static class ScriptedModel implements ChatModel {
        final List<Prompt> prompts = new CopyOnWriteArrayList<>();

        @Override
        public ChatOptions getOptions() {
            return ToolCallingChatOptions.builder().build();
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            prompts.add(prompt);
            Message last = prompt.getInstructions().getLast();
            if (!(last instanceof UserMessage user)) {
                return reply(new AssistantMessage("C'est noté."));
            }
            String text = user.getText();
            String tool;
            String arguments;
            if (text.startsWith("Crée")) {
                tool = "proposeEventCreation";
                arguments = """
                        {"title": "%s", "date": "%s", "city": "Rennes", "place": "Ubu", "startTime": "21:00"}"""
                        .formatted(NEW_EVENT_TITLE, NEW_EVENT_DATE);
            } else if (text.startsWith("Supprime")) {
                tool = "proposeEventDeletion";
                arguments = "{\"eventId\": 1}";
            } else {
                tool = "searchEvents";
                arguments = "{\"city\": \"Rennes\"}";
            }
            return reply(AssistantMessage.builder()
                    .content("")
                    .toolCalls(List.of(new AssistantMessage.ToolCall("call-1", "function", tool, arguments)))
                    .build());
        }

        private static ChatResponse reply(AssistantMessage message) {
            return new ChatResponse(List.of(new Generation(message)));
        }
    }

    @TestConfiguration
    static class Config {
        @Bean
        @Primary
        ScriptedModel scriptedModel() {
            return new ScriptedModel();
        }
    }

    @Autowired
    AssistantService assistant;

    @Autowired
    PendingActionService pendingActions;

    @Autowired
    EventService events;

    @Autowired
    ScriptedModel model;

    @BeforeEach
    void reset() {
        model.prompts.clear();
    }

    /** Comme dans une requête HTTP : le service vérifie les droits de l'utilisateur du contexte de sécurité. */
    private static <T> T as(Authentication user, Supplier<T> call) {
        SecurityContextHolder.getContext().setAuthentication(user);
        try {
            return call.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private String lastToolResult(int promptIndex) {
        Message message = model.prompts.get(promptIndex).getInstructions().getLast();
        assertThat(message).isInstanceOf(ToolResponseMessage.class);
        return ((ToolResponseMessage) message).getResponses().getFirst().responseData();
    }

    @Test
    void callsTheSearchToolOnTheMockedServiceAndKeepsTheConversation() {
        AssistantResponse first = assistant.chat(null, "Qu'est-ce qu'il y a à Rennes ?", DEMO);

        assertThat(first.conversationId()).isNotBlank();
        assertThat(first.content()).isEqualTo("C'est noté.");
        assertThat(first.actions()).isEmpty();
        assertThat(lastToolResult(1)).contains("Jardin Moderne", "Ubu").doesNotContain("Nantes", "Paris");
        // Le front reçoit de quoi afficher ces résultats dans sa liste, sans que le LLM l'ait demandé.
        assertThat(first.links()).singleElement().satisfies(link -> {
            assertThat(link.type()).isEqualTo(ClientAction.Type.SHOW_EVENTS);
            assertThat(link.eventIds()).isNotEmpty()
                    .allSatisfy(id -> assertThat(events.findById(id)).get().extracting(EventModel::city).isEqualTo("Rennes"));
        });

        // La question de suivi envoie l'échange précédent au modèle.
        assistant.chat(first.conversationId(), "Et le plus tôt ?", DEMO);
        assertThat(model.prompts.get(2).getInstructions())
                .anyMatch(m -> m.getText() != null && m.getText().contains("Qu'est-ce qu'il y a à Rennes ?"));
    }

    @Test
    void conversationsDoNotShareTheirHistory() {
        assistant.chat(null, "Première conversation", DEMO);
        assistant.chat(null, "Seconde conversation", DEMO);

        assertThat(model.prompts.get(2).getInstructions())
                .noneMatch(m -> m.getText() != null && m.getText().contains("Première conversation"));
    }

    @Test
    void aCreationIsOnlyProposedUntilTheUserConfirmsIt() {
        AssistantResponse response = assistant.chat(null, "Crée un concert de jazz à l'Ubu", DEMO);

        // Le LLM n'a fait que proposer : rien n'est créé, et il le sait.
        assertThat(response.actions()).singleElement().satisfies(action -> {
            assertThat(action.type()).isEqualTo(ActionType.CREATE_EVENT);
            assertThat(action.label()).contains(NEW_EVENT_TITLE, "Ubu", "Rennes");
        });
        assertThat(lastToolResult(1)).contains("PAS encore exécutée");
        assertThat(events.findAll()).extracting(EventModel::title).doesNotContain(NEW_EVENT_TITLE);

        // L'utilisateur confirme : l'événement est créé, une seule fois.
        AssistantAction action = response.actions().getFirst();
        ActionResult result = as(DEMO, () -> pendingActions.confirm(action.id(), response.conversationId(), DEMO));
        assertThat(result.success()).isTrue();
        assertThat(events.findAll()).extracting(EventModel::title).containsOnlyOnce(NEW_EVENT_TITLE);
        // Lien de suite : « Voir l'événement » créé.
        assertThat(result.next()).singleElement().satisfies(link -> {
            assertThat(link.type()).isEqualTo(ClientAction.Type.SHOW_EVENT);
            assertThat(events.findById(link.eventIds().getFirst())).get().extracting(EventModel::title)
                    .isEqualTo(NEW_EVENT_TITLE);
        });
        assertThatThrownBy(() -> as(DEMO, () -> pendingActions.confirm(action.id(), response.conversationId(), DEMO)))
                .isInstanceOf(ActionNotAvailableException.class);

        // Le modèle apprend la décision au tour suivant.
        assistant.chat(response.conversationId(), "C'est fait ?", DEMO);
        assertThat(model.prompts.get(2).getInstructions())
                .anyMatch(m -> m.getText() != null && m.getText().contains("L'utilisateur a confirmé"));
    }

    @Test
    void aCancelledDeletionDeletesNothing() {
        AssistantResponse response = assistant.chat(null, "Supprime le concert de jazz", ADMIN);

        AssistantAction action = response.actions().getFirst();
        assertThat(action.type()).isEqualTo(ActionType.DELETE_EVENT);
        assertThat(events.findById(1)).isPresent();

        as(ADMIN, () -> pendingActions.cancel(action.id(), response.conversationId(), ADMIN));

        assertThat(events.findById(1)).isPresent();
    }

    @Test
    void aDeletionIsNotEvenProposedToAUserWithoutTheRight() {
        AssistantResponse response = assistant.chat(null, "Supprime le concert de jazz", DEMO);

        assertThat(response.actions()).isEmpty();
        // Le modèle reçoit le refus, pour l'expliquer à l'utilisateur.
        assertThat(lastToolResult(1)).contains("pas le droit de supprimer", "administrateurs");
        assertThat(events.findById(1)).isPresent();
    }

    @Test
    void theServiceItselfRefusesAModificationWithoutTheRight() {
        // Le dernier rempart, quel que soit l'appelant : @PreAuthorize sur EventService.
        assertThatThrownBy(() -> as(DEMO, () -> events.delete(1)))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(events.findById(1)).isPresent();
    }

    @Test
    void aConversationBelongsToItsUser() {
        AssistantResponse response = assistant.chat(null, "Conversation de demo", DEMO);

        assertThatThrownBy(() -> assistant.chat(response.conversationId(), "Montre-moi son historique", ADMIN))
                .isInstanceOf(ConversationNotFoundException.class);
    }

    @Test
    void acceptsBracesInTheUserMessage() {
        AssistantResponse response = assistant.chat(null, "Un JSON {\"ville\": \"Rennes\"} ou {ville} ?", DEMO);

        assertThat(response.content()).isEqualTo("C'est noté.");
    }
}
