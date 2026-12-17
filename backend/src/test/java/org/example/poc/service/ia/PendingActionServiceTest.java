package org.example.poc.service.ia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import org.example.poc.model.ia.ActionResult;
import org.example.poc.model.ia.AssistantAction;
import org.example.poc.model.ia.AssistantAction.ActionType;
import org.junit.jupiter.api.Test;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.InMemorySessionRepository;

class PendingActionServiceTest {

    private static final String CONVERSATION = "11111111-1111-1111-1111-111111111111";
    private static final String OTHER_CONVERSATION = "22222222-2222-2222-2222-222222222222";

    private final AtomicInteger executions = new AtomicInteger();

    private PendingActionService service(Duration ttl) {
        var sessions = DefaultSessionService.builder()
                .sessionRepository(InMemorySessionRepository.builder().build())
                .build();
        return new PendingActionService(sessions, ttl, Clock.systemUTC());
    }

    private AssistantAction propose(PendingActionService service) {
        return service.propose(CONVERSATION, ActionType.CREATE_EVENT, "Créer « Test »", () -> {
            executions.incrementAndGet();
            return "Événement « Test » créé.";
        });
    }

    @Test
    void proposingExecutesNothing() {
        propose(service(Duration.ofMinutes(15)));

        assertThat(executions).hasValue(0);
    }

    @Test
    void confirmationExecutesOnceOnly() {
        PendingActionService service = service(Duration.ofMinutes(15));
        AssistantAction action = propose(service);

        ActionResult result = service.confirm(action.id(), CONVERSATION);

        assertThat(result.success()).isTrue();
        assertThat(result.message()).isEqualTo("Événement « Test » créé.");
        assertThat(executions).hasValue(1);
        assertThatThrownBy(() -> service.confirm(action.id(), CONVERSATION))
                .isInstanceOf(ActionNotAvailableException.class);
        assertThat(executions).hasValue(1);
    }

    @Test
    void anotherConversationCannotConfirmIt() {
        PendingActionService service = service(Duration.ofMinutes(15));
        AssistantAction action = propose(service);

        assertThatThrownBy(() -> service.confirm(action.id(), OTHER_CONVERSATION))
                .isInstanceOf(ActionNotAvailableException.class);
        assertThat(executions).hasValue(0);

        // L'action reste disponible pour sa propre conversation.
        assertThat(service.confirm(action.id(), CONVERSATION).success()).isTrue();
    }

    @Test
    void cancellationExecutesNothingAndConsumesTheAction() {
        PendingActionService service = service(Duration.ofMinutes(15));
        AssistantAction action = propose(service);

        assertThat(service.cancel(action.id(), CONVERSATION).success()).isTrue();

        assertThat(executions).hasValue(0);
        assertThatThrownBy(() -> service.confirm(action.id(), CONVERSATION))
                .isInstanceOf(ActionNotAvailableException.class);
    }

    @Test
    void anExpiredActionCannotBeConfirmed() {
        PendingActionService service = service(Duration.ZERO);
        AssistantAction action = propose(service);

        assertThatThrownBy(() -> service.confirm(action.id(), CONVERSATION))
                .isInstanceOf(ActionNotAvailableException.class);
        assertThat(executions).hasValue(0);
    }

    @Test
    void aFailingExecutionIsReportedAsAFailure() {
        PendingActionService service = service(Duration.ofMinutes(15));
        AssistantAction action = service.propose(CONVERSATION, ActionType.DELETE_EVENT, "Supprimer « X »", () -> {
            throw new IllegalArgumentException("L'événement n°42 n'existe plus");
        });

        ActionResult result = service.confirm(action.id(), CONVERSATION);

        assertThat(result.success()).isFalse();
        assertThat(result.message()).contains("n'existe plus");
    }
}
