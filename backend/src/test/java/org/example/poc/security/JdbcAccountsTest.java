package org.example.poc.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.example.poc.PostgresTestConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Les comptes de la table app_user, sur un vrai PostgreSQL (Testcontainers) ; chaque test est annulé à la fin. */
@JdbcTest
@Import(PostgresTestConfig.class)
class JdbcAccountsTest {

    private final PasswordEncoder encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();

    @Autowired
    JdbcClient jdbc;

    private JdbcAccounts accounts() {
        return new JdbcAccounts(jdbc, encoder);
    }

    private static String[] roles(UserDetails user) {
        return user.getAuthorities().stream().map(GrantedAuthority::getAuthority).sorted().toArray(String[]::new);
    }

    @Test
    void aMissingAccountIsCreatedWithAHashedPassword() {
        assertThat(accounts().createIfAbsent("lea", "secret-lea", false, "VAR")).isTrue();

        UserDetails lea = accounts().loadUserByUsername("lea");
        assertThat(lea.getPassword()).startsWith("{bcrypt}").doesNotContain("secret-lea");
        assertThat(encoder.matches("secret-lea", lea.getPassword())).isTrue();
        assertThat(roles(lea)).containsExactly("ROLE_USER");
        assertThat(lea.isEnabled()).isTrue();
    }

    @Test
    void anAdministratorIsAlsoAUser() {
        accounts().createIfAbsent("chef", "secret-chef", true, "VAR");

        assertThat(roles(accounts().loadUserByUsername("chef"))).containsExactly("ROLE_ADMIN", "ROLE_USER");
    }

    @Test
    void anExistingAccountIsNeverChangedAtStartup() {
        accounts().createIfAbsent("lea", "premier", false, "VAR");

        assertThat(accounts().createIfAbsent("lea", "second", true, "VAR")).isFalse();
        // Mot de passe vide : sans importance pour un compte qui existe déjà.
        assertThat(accounts().createIfAbsent("lea", "", false, "VAR")).isFalse();

        UserDetails lea = accounts().loadUserByUsername("lea");
        assertThat(encoder.matches("premier", lea.getPassword())).isTrue();
        assertThat(roles(lea)).containsExactly("ROLE_USER");
    }

    @Test
    void aNewAccountNeedsAPassword() {
        assertThatThrownBy(() -> accounts().createIfAbsent("lea", " ", false, "POC_OAUTH_PASSWORD"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("POC_OAUTH_PASSWORD");
    }

    @Test
    void aDisabledAccountIsReportedAsSuch() {
        accounts().createIfAbsent("lea", "secret-lea", false, "VAR");
        jdbc.sql("UPDATE app_user SET enabled = false WHERE username = 'lea'").update();

        assertThat(accounts().loadUserByUsername("lea").isEnabled()).isFalse();
    }

    @Test
    void anUnknownAccountIsRefused() {
        assertThatThrownBy(() -> accounts().loadUserByUsername("inconnu"))
                .isInstanceOf(UsernameNotFoundException.class);
    }
}
