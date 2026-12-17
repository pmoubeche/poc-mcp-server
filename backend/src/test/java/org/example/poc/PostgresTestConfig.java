package org.example.poc;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Un PostgreSQL jetable par contexte de test (Docker requis), à la place de la base du port 5433 :
 * {@code @ServiceConnection} remplace l'URL et les identifiants lus dans backend/.env.
 * <p>
 * Même version majeure que la base réelle ; Liquibase y joue tous les changesets au démarrage.
 */
@TestConfiguration(proxyBeanMethods = false)
public class PostgresTestConfig {

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer("postgres:17-alpine");
    }
}
