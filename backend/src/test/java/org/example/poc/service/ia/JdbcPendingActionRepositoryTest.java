package org.example.poc.service.ia;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.example.poc.PostgresTestConfig;
import org.example.poc.model.EventCreateRequest;
import org.example.poc.model.EventUpdateRequest;
import org.example.poc.service.ia.PendingAction.Status;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Le dépôt sur un vrai PostgreSQL (Testcontainers), avec les changesets Liquibase.
 * Sans transaction de test : les écritures doivent être visibles des autres connexions (clics simultanés).
 */
@JdbcTest
@Import({JdbcPendingActionRepository.class, PostgresTestConfig.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class JdbcPendingActionRepositoryTest {

    /** PostgreSQL garde les instants à la microseconde près. */
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);

    @Autowired
    JdbcPendingActionRepository repository;

    private static PendingAction pending(EventCommand command, Instant createdAt, Duration ttl) {
        return new PendingAction(UUID.randomUUID().toString(), UUID.randomUUID().toString(), "demo", command,
                "Libellé montré à l'utilisateur", Status.PENDING, createdAt, createdAt.plus(ttl), null, null);
    }

    private static PendingAction pending(EventCommand command) {
        return pending(command, NOW, Duration.ofMinutes(15));
    }

    private static EventCommand creation() {
        return new EventCommand.CreateEvent(new EventCreateRequest("Concert", "Description",
                LocalDate.of(2027, 1, 15), LocalTime.of(20, 30), "Rennes", "Ubu", List.of("jazz", "concert")));
    }

    @Test
    void eachCommandIsReadBackAsSaved() {
        List<EventCommand> commands = List.of(
                creation(),
                new EventCommand.UpdateEvent(7, new EventUpdateRequest(null, null, LocalDate.of(2027, 2, 1),
                        null, null, "Le Liberté")),
                new EventCommand.DeleteEvent(3));

        for (EventCommand command : commands) {
            PendingAction action = pending(command);
            repository.save(action);

            assertThat(repository.findById(action.id())).contains(action);
        }
    }

    @Test
    void anUnknownActionIsNotFound() {
        assertThat(repository.findById(UUID.randomUUID().toString())).isEmpty();
        assertThat(repository.findById("pas-un-uuid")).isEmpty();
        assertThat(repository.decide("pas-un-uuid", Status.CONFIRMED, NOW)).isFalse();
    }

    @Test
    void anActionIsDecidedOnceAndKeepsItsTrace() {
        PendingAction action = pending(creation());
        repository.save(action);

        assertThat(repository.decide(action.id(), Status.CONFIRMED, NOW.plusSeconds(1))).isTrue();
        assertThat(repository.decide(action.id(), Status.CONFIRMED, NOW.plusSeconds(2))).isFalse();
        assertThat(repository.decide(action.id(), Status.CANCELLED, NOW.plusSeconds(2))).isFalse();

        repository.recordOutcome(action.id(), Status.EXECUTED, "Événement créé");

        assertThat(repository.findById(action.id())).get().satisfies(trace -> {
            assertThat(trace.status()).isEqualTo(Status.EXECUTED);
            assertThat(trace.decidedAt()).isEqualTo(NOW.plusSeconds(1));
            assertThat(trace.outcome()).isEqualTo("Événement créé");
        });
    }

    @Test
    void anExpiredActionCannotBeDecided() {
        PendingAction action = pending(creation(), NOW, Duration.ofMinutes(15));
        repository.save(action);

        assertThat(repository.decide(action.id(), Status.CONFIRMED, NOW.plus(Duration.ofMinutes(15)))).isFalse();
        assertThat(repository.findById(action.id())).get().extracting(PendingAction::status)
                .isEqualTo(Status.PENDING);
    }

    @Test
    void twoSimultaneousDecisionsHaveOneWinner() throws Exception {
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 20; round++) {
                PendingAction action = pending(creation());
                repository.save(action);
                CountDownLatch start = new CountDownLatch(1);
                Callable<Boolean> click = () -> {
                    start.await();
                    return repository.decide(action.id(), Status.CONFIRMED, NOW.plusSeconds(1));
                };
                List<Future<Boolean>> clicks = new ArrayList<>();
                clicks.add(threads.submit(click));
                clicks.add(threads.submit(click));
                start.countDown();

                int winners = 0;
                for (Future<Boolean> result : clicks) {
                    winners += result.get() ? 1 : 0;
                }
                assertThat(winners).as("gagnants du tour %d", round).isEqualTo(1);
            }
        } finally {
            threads.shutdownNow();
        }
    }

    @Test
    void thePurgeDeletesOnlyOldActions() {
        Instant longAgo = Instant.parse("2000-01-01T00:00:00Z");
        PendingAction old = pending(creation(), longAgo, Duration.ofMinutes(15));
        PendingAction recent = pending(creation());
        repository.save(old);
        repository.save(recent);

        assertThat(repository.deleteCreatedBefore(longAgo.plus(Duration.ofDays(1)))).isEqualTo(1);
        assertThat(repository.findById(old.id())).isEmpty();
        assertThat(repository.findById(recent.id())).isPresent();
    }
}
