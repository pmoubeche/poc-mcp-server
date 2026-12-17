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

/*
 * MOCK-CIBLE:spring-ai-session — Conversations du chat gardées en mémoire
 *
 * AUJOURD'HUI    : sessionService() construit un DefaultSessionService sur un InMemorySessionRepository : l'historique
 *                  des conversations est perdu au redémarrage (le front reçoit alors 404 et en ouvre une nouvelle) et
 *                  propre à une instance du back. Chaque conversation porte la métadonnée « owner »
 *                  (AssistantService.OWNER = nom de l'utilisateur), posée à sa création par AssistantService.checkOwner.
 * CIBLE          : le dépôt JDBC des sessions Spring AI, sur PostgreSQL.
 *   À VÉRIFIER AVANT DE CODER : nom exact de la classe du dépôt JDBC, du script SQL PostgreSQL et des propriétés de
 *   configuration, dans le jar org.springframework.ai:spring-ai-session-jdbc (version de spring-ai-bom, 2.1.x) ou dans
 *   la documentation Spring AI « Session ». Ils n'ont pas pu être lus en écrivant ce commentaire : ne pas les deviner.
 *   1. backend/pom.xml : décommenter spring-ai-starter-model-session-jdbc dans le bloc « MOCK-CIBLE ».
 *   2. Créer backend/src/main/resources/db/migration/V3__spring_ai_session.sql : copier le script PostgreSQL fourni par
 *      spring-ai-session-jdbc, et désactiver la création automatique du schéma si le starter en propose une.
 *   3. Dans sessionService() ci-dessous : remplacer InMemorySessionRepository.builder().build() par le dépôt JDBC du
 *      starter (injecté en paramètre de la méthode). Si l'autoconfiguration du starter crée déjà un SessionService,
 *      supprimer plutôt ce bean, à condition de garder la durée de vie assistant.session-ttl.
 *   4. Garder ExpiredSessionsCleaner (purge des conversations expirées), sauf si le starter purge déjà.
 * NE PAS CHANGER : - la métadonnée owner doit être enregistrée en base et relue par session.metadata() :
 *                    AssistantService.checkOwner refuse (404) la conversation d'un autre utilisateur ;
 *                  - AssistantService (ChatClient, SessionAdvisors) n'a pas à changer.
 * VÉRIFIER       : ./mvnw test (AssistantServiceTest.aConversationBelongsToItsUser et
 *                  conversationsDoNotShareTheirHistory). À la main : discuter, redémarrer le back, continuer la même
 *                  conversation : le modèle se souvient de l'échange précédent.
 * PLAN           : docs/migration-cible.md, étape 3.
 * QUAND C'EST FAIT : supprimer ce bloc et les renvois « MOCK-CIBLE:spring-ai-session ».
 * NE PAS CONFONDRE avec MOCK-CIBLE:spring-session (AccountsConfig) : la session HTTP de connexion, dans d'autres tables.
 */
/**
 * Mémoire des conversations (API Session de Spring AI 2.1), simulée en mémoire : voir le bloc MOCK-CIBLE ci-dessus.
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
