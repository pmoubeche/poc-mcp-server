package org.example.poc.security;

import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;

/**
 * Comptes de connexion du chat et du serveur d'autorisation MCP (page /login commune), dans la table
 * {@code app_user} : voir {@link JdbcAccounts}.
 * <p>
 * Au démarrage, les deux comptes de {@code poc.accounts} (backend/.env) sont créés s'ils manquent :
 * « demo » (rôle USER) et « admin » (rôles USER et ADMIN). Un compte existant n'est jamais modifié : la base
 * fait foi. Pour changer un mot de passe, supprimer la ligne de {@code app_user}, puis redémarrer avec le nouveau
 * mot de passe dans backend/.env.
 */
@Configuration(proxyBeanMethods = false)
class AccountsConfig {

    @Bean
    JdbcAccounts accounts(JdbcClient jdbc) {
        return new JdbcAccounts(jdbc, PasswordEncoderFactories.createDelegatingPasswordEncoder());
    }

    @Bean
    ApplicationRunner createConfiguredAccounts(JdbcAccounts accounts, PocSecurityProperties properties) {
        return arguments -> {
            var configured = properties.accounts();
            accounts.createIfAbsent(configured.userName(), configured.userPassword(), false, "POC_OAUTH_PASSWORD");
            accounts.createIfAbsent(configured.adminName(), configured.adminPassword(), true, "POC_ADMIN_PASSWORD");
        };
    }
}
