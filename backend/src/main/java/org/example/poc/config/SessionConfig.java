package org.example.poc.config;

import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.InMemorySessionRepository;
import org.springframework.ai.session.SessionService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Mémoire des conversations (API Session de Spring AI 2.1).
 * POC : stockage en mémoire vive, perdu au redémarrage. En production, utiliser
 * spring-ai-starter-model-session-jdbc pour stocker les sessions en base.
 */
@Configuration
public class SessionConfig {

    private static final Logger log = LoggerFactory.getLogger(SessionConfig.class);

    @Bean
    SessionService sessionService(AssistantProperties properties) {
        return DefaultSessionService.builder()
                .sessionRepository(InMemorySessionRepository.builder().build())
                .defaultTimeToLive(properties.sessionTtl())
                .build();
    }

    /** Purge les conversations expirées pour que la mémoire ne grossisse pas indéfiniment. */
    @Bean
    ExpiredSessionsCleaner expiredSessionsCleaner(SessionService sessionService) {
        return new ExpiredSessionsCleaner(sessionService);
    }

    static class ExpiredSessionsCleaner {
        private final SessionService sessionService;

        ExpiredSessionsCleaner(SessionService sessionService) {
            this.sessionService = sessionService;
        }

        @Scheduled(fixedDelayString = "PT10M", initialDelayString = "PT10M")
        void purge() {
            int deleted = sessionService.deleteExpiredSessions(Instant.now());
            if (deleted > 0) {
                log.info("{} conversation(s) expirée(s) supprimée(s)", deleted);
            }
        }
    }
}
