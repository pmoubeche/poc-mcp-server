package org.example.poc.config;

import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.SessionRepository;
import org.springframework.ai.session.SessionService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Mémoire des conversations (API Session de Spring AI 2.1), dans PostgreSQL : tables ai_session* (changeset 003),
 * par le JdbcSessionRepository que crée le starter spring-ai-starter-model-session-jdbc.
 * <p>
 * Chaque conversation porte la métadonnée « owner » (AssistantService.OWNER), relue à chaque message :
 * AssistantService.checkOwner refuse (404) la conversation d'un autre utilisateur.
 * Ne pas confondre avec la session HTTP de connexion (Spring Session JDBC, tables spring_session*).
 */
@Configuration
public class SessionConfig {

    private static final Logger log = LoggerFactory.getLogger(SessionConfig.class);

    /** Remplace celui du starter pour fixer la durée de vie des conversations (assistant.session-ttl). */
    @Bean
    SessionService sessionService(SessionRepository sessionRepository, AssistantProperties properties) {
        return DefaultSessionService.builder()
                .sessionRepository(sessionRepository)
                .defaultTimeToLive(properties.sessionTtl())
                .build();
    }

    /** Purge les conversations expirées, pour que les tables ne grossissent pas indéfiniment. */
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
