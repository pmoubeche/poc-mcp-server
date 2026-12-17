package org.example.poc.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.util.StringUtils;

/** Les comptes de la table {@code app_user} (changeset 004). */
class JdbcAccounts implements UserDetailsService {

    private static final Logger log = LoggerFactory.getLogger(JdbcAccounts.class);

    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;

    JdbcAccounts(JdbcClient jdbc, PasswordEncoder encoder) {
        this.jdbc = jdbc;
        this.encoder = encoder;
    }

    @Override
    public UserDetails loadUserByUsername(String username) {
        return jdbc.sql("SELECT username, password_hash, admin, enabled FROM app_user WHERE username = :username")
                .param("username", username)
                .query((row, rowNumber) -> User.withUsername(row.getString("username"))
                        .password(row.getString("password_hash"))
                        .roles(row.getBoolean("admin") ? new String[] {"USER", "ADMIN"} : new String[] {"USER"})
                        .disabled(!row.getBoolean("enabled"))
                        .build())
                .optional()
                .orElseThrow(() -> new UsernameNotFoundException("Compte inconnu"));
    }

    /**
     * Crée le compte s'il n'existe pas ; un compte existant n'est pas modifié, même si le mot de passe a changé.
     *
     * @param variable variable de backend/.env qui fournit le mot de passe, citée si elle est vide
     * @return vrai si le compte vient d'être créé
     */
    boolean createIfAbsent(String username, String password, boolean admin, String variable) {
        boolean exists = jdbc.sql("SELECT count(*) FROM app_user WHERE username = :username")
                .param("username", username)
                .query(Integer.class)
                .single() > 0;
        if (exists) {
            return false;
        }
        if (!StringUtils.hasText(password)) {
            throw new IllegalStateException(variable + " est vide : renseignez-le dans backend/.env (mot de passe du "
                    + "compte « " + username + " », créé au premier démarrage).");
        }
        boolean created = jdbc.sql("""
                        INSERT INTO app_user (username, password_hash, admin) VALUES (:username, :hash, :admin)
                        ON CONFLICT (username) DO NOTHING""")
                .param("username", username)
                .param("hash", encoder.encode(password))
                .param("admin", admin)
                .update() == 1;
        if (created) {
            log.info("Compte « {} » créé{}", username, admin ? " (administrateur)" : "");
        }
        return created;
    }
}
