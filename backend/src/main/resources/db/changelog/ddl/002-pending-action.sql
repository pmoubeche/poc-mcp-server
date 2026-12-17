--liquibase formatted sql

--changeset poc:002-pending-action
-- Actions d'écriture proposées par le LLM, en attente de la décision de l'utilisateur, puis gardées comme trace :
-- « proposé par l'IA, confirmé (ou annulé) par tel utilisateur, à telle heure, avec tel résultat ».
-- Usage unique : JdbcPendingActionRepository.decide() fait passer status de PENDING à CONFIRMED ou CANCELLED par un
-- seul UPDATE conditionnel ; deux clics simultanés, même sur deux instances du back, n'en gagnent qu'un.
-- Pas de clé étrangère vers ai_session : la trace survit à la conversation (assistant.action-retention).
CREATE TABLE pending_action (
    id              VARCHAR(36)  NOT NULL PRIMARY KEY,
    conversation_id VARCHAR(255) NOT NULL,
    -- Authentication.getName() de l'utilisateur à qui l'action a été proposée : lui seul peut décider.
    owner           VARCHAR(100) NOT NULL,
    type            VARCHAR(30)  NOT NULL,
    -- L'EventCommand vérifiée par l'outil, en JSON : ce que la confirmation exécutera, rien d'autre.
    payload         JSONB        NOT NULL,
    -- Ce que l'utilisateur a vu et confirmé.
    label           TEXT         NOT NULL,
    status          VARCHAR(20)  NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL,
    expires_at      TIMESTAMPTZ  NOT NULL,
    decided_at      TIMESTAMPTZ,
    outcome         TEXT,
    CONSTRAINT ck_pending_action_type
        CHECK (type IN ('CREATE_EVENT', 'UPDATE_EVENT', 'DELETE_EVENT')),
    CONSTRAINT ck_pending_action_status
        CHECK (status IN ('PENDING', 'CONFIRMED', 'EXECUTED', 'FAILED', 'CANCELLED'))
);

-- Purge de la trace ancienne (PendingActionService.purgeOldActions).
CREATE INDEX idx_pending_action_created_at ON pending_action (created_at);
