--liquibase formatted sql

--changeset poc:006-oauth2
-- Serveur d'autorisation OAuth intégré (clients MCP : Claude, ChatGPT, Mistral…) : clients enregistrés dynamiquement,
-- autorisations et jetons émis, consentements. Les clients MCP restent connectés après un redémarrage du back.
-- Copie des 3 scripts de spring-security-oauth2-authorization-server 7.2.0, adaptés à PostgreSQL comme ces scripts
-- le demandent : blob → text, timestamp → timestamptz.
--   org/springframework/security/oauth2/server/authorization/client/oauth2-registered-client-schema.sql
--   org/springframework/security/oauth2/server/authorization/oauth2-authorization-schema.sql
--   org/springframework/security/oauth2/server/authorization/oauth2-authorization-consent-schema.sql
CREATE TABLE oauth2_registered_client (
    id varchar(100) NOT NULL,
    client_id varchar(100) NOT NULL,
    client_id_issued_at timestamptz DEFAULT CURRENT_TIMESTAMP NOT NULL,
    client_secret varchar(200) DEFAULT NULL,
    client_secret_expires_at timestamptz DEFAULT NULL,
    client_name varchar(200) NOT NULL,
    client_authentication_methods varchar(1000) NOT NULL,
    authorization_grant_types varchar(1000) NOT NULL,
    redirect_uris varchar(1000) DEFAULT NULL,
    post_logout_redirect_uris varchar(1000) DEFAULT NULL,
    scopes varchar(1000) NOT NULL,
    client_settings varchar(2000) NOT NULL,
    token_settings varchar(2000) NOT NULL,
    PRIMARY KEY (id)
);

CREATE TABLE oauth2_authorization (
    id varchar(100) NOT NULL,
    registered_client_id varchar(100) NOT NULL,
    principal_name varchar(200) NOT NULL,
    authorization_grant_type varchar(100) NOT NULL,
    authorized_scopes varchar(1000) DEFAULT NULL,
    attributes text DEFAULT NULL,
    state varchar(500) DEFAULT NULL,
    authorization_code_value text DEFAULT NULL,
    authorization_code_issued_at timestamptz DEFAULT NULL,
    authorization_code_expires_at timestamptz DEFAULT NULL,
    authorization_code_metadata text DEFAULT NULL,
    access_token_value text DEFAULT NULL,
    access_token_issued_at timestamptz DEFAULT NULL,
    access_token_expires_at timestamptz DEFAULT NULL,
    access_token_metadata text DEFAULT NULL,
    access_token_type varchar(100) DEFAULT NULL,
    access_token_scopes varchar(1000) DEFAULT NULL,
    oidc_id_token_value text DEFAULT NULL,
    oidc_id_token_issued_at timestamptz DEFAULT NULL,
    oidc_id_token_expires_at timestamptz DEFAULT NULL,
    oidc_id_token_metadata text DEFAULT NULL,
    refresh_token_value text DEFAULT NULL,
    refresh_token_issued_at timestamptz DEFAULT NULL,
    refresh_token_expires_at timestamptz DEFAULT NULL,
    refresh_token_metadata text DEFAULT NULL,
    user_code_value text DEFAULT NULL,
    user_code_issued_at timestamptz DEFAULT NULL,
    user_code_expires_at timestamptz DEFAULT NULL,
    user_code_metadata text DEFAULT NULL,
    device_code_value text DEFAULT NULL,
    device_code_issued_at timestamptz DEFAULT NULL,
    device_code_expires_at timestamptz DEFAULT NULL,
    device_code_metadata text DEFAULT NULL,
    PRIMARY KEY (id)
);

CREATE TABLE oauth2_authorization_consent (
    registered_client_id varchar(100) NOT NULL,
    principal_name varchar(200) NOT NULL,
    authorities varchar(1000) NOT NULL,
    PRIMARY KEY (registered_client_id, principal_name)
);

-- Purge des autorisations expirées (AuthorizationServerConfig.purgeExpiredAuthorizations).
CREATE INDEX idx_oauth2_authorization_expiry ON oauth2_authorization
    (GREATEST(authorization_code_expires_at, access_token_expires_at, refresh_token_expires_at));

-- Clé RSA qui signe les jetons : les jetons déjà émis restent valides après un redémarrage, et toutes les instances
-- du back signent avec la même clé. Partie privée chiffrée (AES-GCM, mot de passe POC_OAUTH_KEY_PASSWORD de
-- backend/.env) : une copie de la base ne suffit pas à forger des jetons.
CREATE TABLE oauth2_signing_key (
    -- Identifiant de la clé (en-tête kid des jetons) : empreinte RFC 7638 de la clé publique.
    id          VARCHAR(100) NOT NULL PRIMARY KEY,
    -- Clé publique, X.509 en base 64 (pas secrète : publiée par /oauth2/jwks).
    public_key  TEXT         NOT NULL,
    -- Clé privée PKCS#8, chiffrée puis en hexadécimal.
    private_key TEXT         NOT NULL,
    -- Sel du chiffrement, en hexadécimal.
    salt        VARCHAR(64)  NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);
