--liquibase formatted sql

--changeset poc:004-app-user
-- Comptes de connexion du chat et du serveur d'autorisation MCP (page /login commune).
-- Rôles : USER pour tous, ADMIN en plus si admin = true (même principe qu'event-finder) ; EventPermissions s'appuie
-- sur ROLE_USER et ROLE_ADMIN.
-- Les comptes de poc.accounts (backend/.env) sont créés au démarrage s'ils manquent (AccountsConfig) ; un compte
-- existant n'est jamais modifié par le démarrage.
CREATE TABLE app_user (
    -- Authentication.getName() : propriétaire des actions (pending_action.owner) et des conversations
    -- (métadonnée owner). Ne jamais renommer un compte existant.
    username      VARCHAR(100) NOT NULL PRIMARY KEY,
    -- Haché par le DelegatingPasswordEncoder de Spring Security ({bcrypt}…), jamais en clair.
    password_hash VARCHAR(255) NOT NULL,
    admin         BOOLEAN      NOT NULL DEFAULT FALSE,
    enabled       BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);
