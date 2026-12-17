package org.example.poc.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.session.jdbc.PostgreSqlJdbcIndexedSessionRepositoryCustomizer;

/**
 * Session HTTP de connexion (chat et page /login) dans PostgreSQL, par Spring Session JDBC : cookie SESSION,
 * tables spring_session* (changeset 001). Elle survit au redémarrage du back et se partage entre instances.
 * <p>
 * Ce qui est rangé en session doit être Serializable (le contexte de sécurité l'est). Le jeton CSRF n'y est pas :
 * il reste dans le cookie XSRF-TOKEN (voir WebSecurityConfig).
 */
@Configuration(proxyBeanMethods = false)
class HttpSessionConfig {

    /** Écrit les attributs de session en « upsert » : pas d'erreur de clé quand deux requêtes arrivent ensemble. */
    @Bean
    PostgreSqlJdbcIndexedSessionRepositoryCustomizer postgreSqlSessionCustomizer() {
        return new PostgreSqlJdbcIndexedSessionRepositoryCustomizer();
    }
}
