package org.example.poc.security;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Optional;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.RSAKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.codec.Hex;
import org.springframework.security.crypto.encrypt.BytesEncryptor;
import org.springframework.security.crypto.encrypt.Encryptors;
import org.springframework.security.crypto.keygen.KeyGenerators;
import org.springframework.util.StringUtils;

/**
 * La clé RSA qui signe les jetons du serveur d'autorisation, dans la table {@code oauth2_signing_key}
 * (changeset 006), partie privée chiffrée avec le mot de passe {@code POC_OAUTH_KEY_PASSWORD} de backend/.env.
 * <p>
 * Créée au premier démarrage ; ensuite relue, pour que les jetons déjà émis restent valides après un redémarrage
 * et que toutes les instances du back signent avec la même clé. Sans mot de passe, la clé est temporaire
 * (régénérée à chaque démarrage), comme avant le passage à PostgreSQL.
 */
class SigningKeyStore {

    private static final Logger log = LoggerFactory.getLogger(SigningKeyStore.class);

    private final JdbcClient jdbc;
    private final String password;

    SigningKeyStore(JdbcClient jdbc, String password) {
        this.jdbc = jdbc;
        this.password = password;
    }

    RSAKey loadOrCreate() {
        if (!StringUtils.hasText(password)) {
            log.warn("POC_OAUTH_KEY_PASSWORD est vide : clé de signature temporaire, les clients MCP devront se "
                    + "reconnecter après chaque redémarrage du back.");
            return generate();
        }
        return load().orElseGet(() -> {
            save(generate());
            // Relue en base : si deux instances démarrent ensemble, elles retiennent la même (la plus ancienne).
            return load().orElseThrow();
        });
    }

    private Optional<RSAKey> load() {
        return jdbc.sql("SELECT id, public_key, private_key, salt FROM oauth2_signing_key ORDER BY created_at, id LIMIT 1")
                .query((row, rowNumber) -> toKey(row.getString("id"), row.getString("public_key"),
                        row.getString("private_key"), row.getString("salt")))
                .optional();
    }

    private void save(RSAKey key) {
        String salt = KeyGenerators.string().generateKey();
        try {
            byte[] privateKey = key.toRSAPrivateKey().getEncoded();
            jdbc.sql("""
                            INSERT INTO oauth2_signing_key (id, public_key, private_key, salt)
                            VALUES (:id, :publicKey, :privateKey, :salt) ON CONFLICT (id) DO NOTHING""")
                    .param("id", key.getKeyID())
                    .param("publicKey", Base64.getEncoder().encodeToString(key.toRSAPublicKey().getEncoded()))
                    .param("privateKey", new String(Hex.encode(encryptor(salt).encrypt(privateKey))))
                    .param("salt", salt)
                    .update();
        } catch (JOSEException e) {
            throw new IllegalStateException("Clé de signature illisible", e);
        }
        log.info("Clé de signature des jetons OAuth créée ({})", key.getKeyID());
    }

    private RSAKey toKey(String id, String publicKey, String encryptedPrivateKey, String salt) {
        byte[] privateKey;
        try {
            privateKey = encryptor(salt).decrypt(Hex.decode(encryptedPrivateKey));
        } catch (RuntimeException e) {
            throw new IllegalStateException("Impossible de déchiffrer la clé de signature " + id + " : "
                    + "POC_OAUTH_KEY_PASSWORD a-t-il changé ? Remettre l'ancien, ou supprimer la ligne de "
                    + "oauth2_signing_key (les clients MCP devront se reconnecter).", e);
        }
        try {
            KeyFactory rsa = KeyFactory.getInstance("RSA");
            return new RSAKey.Builder((RSAPublicKey) rsa.generatePublic(
                            new X509EncodedKeySpec(Base64.getDecoder().decode(publicKey))))
                    .privateKey((RSAPrivateKey) rsa.generatePrivate(new PKCS8EncodedKeySpec(privateKey)))
                    .keyID(id)
                    .build();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Clé de signature " + id + " illisible", e);
        }
    }

    private BytesEncryptor encryptor(String salt) {
        return Encryptors.stronger(password, salt);
    }

    private static RSAKey generate() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            return new RSAKey.Builder((RSAPublicKey) pair.getPublic())
                    .privateKey((RSAPrivateKey) pair.getPrivate())
                    .keyIDFromThumbprint()
                    .build();
        } catch (GeneralSecurityException | JOSEException e) {
            throw new IllegalStateException("Impossible de générer la clé de signature", e);
        }
    }
}
