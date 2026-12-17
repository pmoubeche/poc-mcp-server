package org.example.poc.service.ia;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import org.example.poc.service.ia.PendingAction.Status;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/**
 * Les actions proposées, dans la table {@code pending_action} (changeset 002).
 * <p>
 * La commande est rangée en JSON (colonne {@code payload}) par un mapper propre à ce dépôt : le format stocké ne
 * dépend pas des réglages JSON de l'API web.
 */
@Repository
class JdbcPendingActionRepository implements PendingActionRepository {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JdbcClient jdbc;

    JdbcPendingActionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void save(PendingAction action) {
        jdbc.sql("""
                        INSERT INTO pending_action (id, conversation_id, owner, type, payload, label, status,
                                                    created_at, expires_at, decided_at, outcome)
                        VALUES (:id, :conversationId, :owner, :type, CAST(:payload AS jsonb), :label, :status,
                                :createdAt, :expiresAt, :decidedAt, :outcome)""")
                .param("id", action.id())
                .param("conversationId", action.conversationId())
                .param("owner", action.owner())
                .param("type", action.command().type().name())
                .param("payload", JSON.writeValueAsString(action.command()))
                .param("label", action.label())
                .param("status", action.status().name())
                .param("createdAt", utc(action.createdAt()))
                .param("expiresAt", utc(action.expiresAt()))
                .param("decidedAt", utc(action.decidedAt()))
                .param("outcome", action.outcome())
                .update();
    }

    @Override
    public Optional<PendingAction> findById(String id) {
        return jdbc.sql("SELECT * FROM pending_action WHERE id = :id")
                .param("id", id)
                .query(JdbcPendingActionRepository::toAction)
                .optional();
    }

    /** Une seule requête : sous verrou de ligne, le second UPDATE relit status et ne modifie plus rien. */
    @Override
    public boolean decide(String id, Status decision, Instant now) {
        return jdbc.sql("""
                        UPDATE pending_action SET status = :decision, decided_at = :now
                        WHERE id = :id AND status = 'PENDING' AND expires_at > :now""")
                .param("decision", decision.name())
                .param("now", utc(now))
                .param("id", id)
                .update() == 1;
    }

    @Override
    public void recordOutcome(String id, Status status, String outcome) {
        jdbc.sql("UPDATE pending_action SET status = :status, outcome = :outcome WHERE id = :id")
                .param("status", status.name())
                .param("outcome", outcome)
                .param("id", id)
                .update();
    }

    @Override
    public int deleteCreatedBefore(Instant before) {
        return jdbc.sql("DELETE FROM pending_action WHERE created_at < :before")
                .param("before", utc(before))
                .update();
    }

    private static PendingAction toAction(ResultSet row, int rowNumber) throws SQLException {
        return new PendingAction(
                row.getString("id"),
                row.getString("conversation_id"),
                row.getString("owner"),
                JSON.readValue(row.getString("payload"), EventCommand.class),
                row.getString("label"),
                Status.valueOf(row.getString("status")),
                instant(row, "created_at"),
                instant(row, "expires_at"),
                instant(row, "decided_at"),
                row.getString("outcome"));
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        OffsetDateTime value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
