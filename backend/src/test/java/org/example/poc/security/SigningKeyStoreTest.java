package org.example.poc.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;

import com.nimbusds.jose.jwk.RSAKey;
import org.example.poc.PostgresTestConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/** La clé de signature des jetons, sur un vrai PostgreSQL (Testcontainers) ; chaque test est annulé à la fin. */
@JdbcTest
@Import(PostgresTestConfig.class)
class SigningKeyStoreTest {

    @Autowired
    JdbcClient jdbc;

    private int storedKeys() {
        return jdbc.sql("SELECT count(*) FROM oauth2_signing_key").query(Integer.class).single();
    }

    @Test
    void theKeyIsCreatedOnceThenReadBack() throws Exception {
        RSAKey created = new SigningKeyStore(jdbc, "mot-de-passe").loadOrCreate();
        RSAKey reloaded = new SigningKeyStore(jdbc, "mot-de-passe").loadOrCreate();

        assertThat(storedKeys()).isEqualTo(1);
        assertThat(reloaded.getKeyID()).isEqualTo(created.getKeyID()).isEqualTo(created.computeThumbprint().toString());
        assertThat(reloaded.toRSAPrivateKey().getEncoded()).isEqualTo(created.toRSAPrivateKey().getEncoded());
        assertThat(reloaded.toRSAPublicKey()).isEqualTo(created.toRSAPublicKey());
    }

    @Test
    void thePrivateKeyIsStoredEncrypted() throws Exception {
        RSAKey key = new SigningKeyStore(jdbc, "mot-de-passe").loadOrCreate();
        String stored = jdbc.sql("SELECT private_key FROM oauth2_signing_key").query(String.class).single();

        byte[] privateKey = key.toRSAPrivateKey().getEncoded();
        assertThat(stored).doesNotContain(Base64.getEncoder().encodeToString(privateKey))
                .doesNotContain(new String(org.springframework.security.crypto.codec.Hex.encode(privateKey)));
    }

    @Test
    void anotherPasswordCannotReadTheKey() {
        new SigningKeyStore(jdbc, "mot-de-passe").loadOrCreate();

        assertThatThrownBy(() -> new SigningKeyStore(jdbc, "autre").loadOrCreate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("POC_OAUTH_KEY_PASSWORD");
    }

    @Test
    void withoutPasswordTheKeyIsTemporary() {
        RSAKey first = new SigningKeyStore(jdbc, "").loadOrCreate();
        RSAKey second = new SigningKeyStore(jdbc, null).loadOrCreate();

        assertThat(storedKeys()).isZero();
        assertThat(second.getKeyID()).isNotEqualTo(first.getKeyID());
    }
}
