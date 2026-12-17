package org.example.poc.service.ia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.example.poc.model.EventCreateRequest;
import org.example.poc.model.EventModel;
import org.example.poc.model.ia.ActionResult;
import org.example.poc.model.ia.AssistantAction;
import org.example.poc.model.ia.ClientAction;
import org.example.poc.service.InMemoryEventService;
import org.example.poc.service.ia.PendingAction.Status;
import org.junit.jupiter.api.Test;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.InMemorySessionRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;

class PendingActionServiceTest {

    private static final String CONVERSATION = "11111111-1111-1111-1111-111111111111";
    private static final String OTHER_CONVERSATION = "22222222-2222-2222-2222-222222222222";
    private static final Authentication DEMO = user("demo");
    private static final Authentication OTHER_USER = user("autre");

    /** Le service en mémoire, qui compte les créations et refuse les suppressions comme le ferait @PreAuthorize. */
    static class CountingEvents extends InMemoryEventService {
        final AtomicInteger creations = new AtomicInteger();

        @Override
        public EventModel create(EventCreateRequest request) {
            creations.incrementAndGet();
            return super.create(request);
        }

        @Override
        public EventModel delete(long id) {
            throw new AccessDeniedException("Access Denied");
        }
    }

    private final CountingEvents events = new CountingEvents();
    private final InMemoryPendingActionRepository repository = new InMemoryPendingActionRepository();

    private static Authentication user(String name) {
        return UsernamePasswordAuthenticationToken.authenticated(name, null,
                AuthorityUtils.createAuthorityList("ROLE_USER"));
    }

    private PendingActionService service(Duration ttl) {
        var sessions = DefaultSessionService.builder()
                .sessionRepository(InMemorySessionRepository.builder().build())
                .build();
        return new PendingActionService(repository, new EventActionExecutor(events), sessions, ttl,
                Duration.ofDays(1), Clock.systemUTC());
    }

    private static AssistantAction proposeCreation(PendingActionService service) {
        var request = new EventCreateRequest("Test", null, LocalDate.now().plusDays(1), LocalTime.of(21, 0),
                "Rennes", "Ubu", List.of());
        return service.propose(CONVERSATION, DEMO.getName(), new EventCommand.CreateEvent(request), "Créer « Test »");
    }

    @Test
    void proposingExecutesNothing() {
        AssistantAction action = proposeCreation(service(Duration.ofMinutes(15)));

        assertThat(events.creations).hasValue(0);
        assertThat(repository.findById(action.id())).get().extracting(PendingAction::status).isEqualTo(Status.PENDING);
    }

    @Test
    void confirmationExecutesOnceOnlyAndKeepsTheTrace() {
        PendingActionService service = service(Duration.ofMinutes(15));
        AssistantAction action = proposeCreation(service);

        ActionResult result = service.confirm(action.id(), CONVERSATION, DEMO);

        assertThat(result.success()).isTrue();
        assertThat(result.message()).startsWith("Événement « Test » créé");
        assertThat(result.next()).singleElement().extracting(ClientAction::type).isEqualTo(ClientAction.Type.SHOW_EVENT);
        assertThat(events.creations).hasValue(1);
        assertThatThrownBy(() -> service.confirm(action.id(), CONVERSATION, DEMO))
                .isInstanceOf(ActionNotAvailableException.class);
        assertThat(events.creations).hasValue(1);
        // La trace : qui, quand, quel résultat.
        assertThat(repository.findById(action.id())).get().satisfies(trace -> {
            assertThat(trace.status()).isEqualTo(Status.EXECUTED);
            assertThat(trace.owner()).isEqualTo("demo");
            assertThat(trace.decidedAt()).isNotNull();
            assertThat(trace.outcome()).isEqualTo(result.message());
        });
    }

    @Test
    void twoSimultaneousConfirmationsExecuteOnce() throws Exception {
        PendingActionService service = service(Duration.ofMinutes(15));
        AssistantAction action = proposeCreation(service);
        CountDownLatch start = new CountDownLatch(1);
        Callable<Boolean> click = () -> {
            start.await();
            try {
                return service.confirm(action.id(), CONVERSATION, DEMO).success();
            } catch (ActionNotAvailableException e) {
                return false;
            }
        };

        List<Future<Boolean>> clicks = new ArrayList<>();
        try (ExecutorService threads = Executors.newFixedThreadPool(2)) {
            clicks.add(threads.submit(click));
            clicks.add(threads.submit(click));
            start.countDown();
        }

        assertThat(clicks.stream().filter(Future::resultNow).count()).isEqualTo(1);
        assertThat(events.creations).hasValue(1);
    }

    @Test
    void anotherConversationCannotConfirmIt() {
        PendingActionService service = service(Duration.ofMinutes(15));
        AssistantAction action = proposeCreation(service);

        assertThatThrownBy(() -> service.confirm(action.id(), OTHER_CONVERSATION, DEMO))
                .isInstanceOf(ActionNotAvailableException.class);
        assertThat(events.creations).hasValue(0);
        // L'action reste disponible pour sa propre conversation.
        assertThat(service.confirm(action.id(), CONVERSATION, DEMO).success()).isTrue();
    }

    @Test
    void anotherUserCannotDecideIt() {
        PendingActionService service = service(Duration.ofMinutes(15));
        AssistantAction action = proposeCreation(service);

        assertThatThrownBy(() -> service.confirm(action.id(), CONVERSATION, OTHER_USER))
                .isInstanceOf(ActionNotAvailableException.class);
        assertThatThrownBy(() -> service.cancel(action.id(), CONVERSATION, OTHER_USER))
                .isInstanceOf(ActionNotAvailableException.class);
        assertThat(events.creations).hasValue(0);
        assertThat(service.confirm(action.id(), CONVERSATION, DEMO).success()).isTrue();
    }

    @Test
    void cancellationExecutesNothingAndConsumesTheAction() {
        PendingActionService service = service(Duration.ofMinutes(15));
        AssistantAction action = proposeCreation(service);

        assertThat(service.cancel(action.id(), CONVERSATION, DEMO).success()).isTrue();

        assertThat(events.creations).hasValue(0);
        assertThat(repository.findById(action.id())).get().extracting(PendingAction::status).isEqualTo(Status.CANCELLED);
        assertThatThrownBy(() -> service.confirm(action.id(), CONVERSATION, DEMO))
                .isInstanceOf(ActionNotAvailableException.class);
    }

    @Test
    void anExpiredActionCannotBeConfirmed() {
        PendingActionService service = service(Duration.ZERO);
        AssistantAction action = proposeCreation(service);

        assertThatThrownBy(() -> service.confirm(action.id(), CONVERSATION, DEMO))
                .isInstanceOf(ActionNotAvailableException.class);
        assertThat(events.creations).hasValue(0);
    }

    @Test
    void aRefusedExecutionIsReportedAsAFailure() {
        PendingActionService service = service(Duration.ofMinutes(15));
        AssistantAction action = service.propose(CONVERSATION, DEMO.getName(), new EventCommand.DeleteEvent(1),
                "Supprimer « X »");

        ActionResult result = service.confirm(action.id(), CONVERSATION, DEMO);

        assertThat(result.success()).isFalse();
        assertThat(result.message()).contains("droits");
        assertThat(repository.findById(action.id())).get().extracting(PendingAction::status).isEqualTo(Status.FAILED);
    }
}
