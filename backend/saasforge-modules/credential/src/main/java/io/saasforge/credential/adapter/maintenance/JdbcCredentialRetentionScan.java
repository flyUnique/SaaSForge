package io.saasforge.credential.adapter.maintenance;

import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.port.CredentialRetentionScanPort;
import io.saasforge.metadata.MetadataScope;
import org.springframework.jdbc.core.JdbcTemplate;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Scoped keyset scan of secret deadlines; never returns ciphertext or provider content. */
public final class JdbcCredentialRetentionScan implements CredentialRetentionScanPort {
    private static final String LONG_TERM_FROM = " FROM credential_secret s JOIN credential r ON r.id=s.credential_id AND "
            + CredentialOwnerPredicate.SAME_OWNER + " WHERE s.material_state='AVAILABLE' AND ";
    private static final List<String> OAUTH_SOURCES = List.of(
            "SELECT credential_id,expires_at AS due FROM oauth_token_set WHERE app_id=? AND tenant_id=? AND state='AVAILABLE'",
            "SELECT c.credential_id,g.expires_at AS due FROM oauth_refresh_grant g JOIN oauth_connection c ON c.id=g.connection_id AND c.app_id=g.app_id AND c.tenant_id=g.tenant_id WHERE g.app_id=? AND g.tenant_id=? AND g.state='READY' AND g.expires_at IS NOT NULL",
            "SELECT credential_id,COALESCE(exchange_deadline,expires_at) AS due FROM oauth_authorization_attempt WHERE app_id=? AND tenant_id=? AND status IN ('PENDING','CALLBACK_RECEIVED','ACCEPTED') AND (verifier_ciphertext IS NOT NULL OR callback_ciphertext IS NOT NULL)",
            "SELECT credential_id,COALESCE(execution_deadline,deadline) AS due FROM oauth_token_operation WHERE app_id=? AND tenant_id=? AND status IN ('PREPARED','DISPATCHED')",
            "SELECT credential_id,returned_at+INTERVAL '24 hours' AS due FROM oauth_token_operation WHERE app_id=? AND tenant_id=? AND status='RETURNED'"
    );
    private final JdbcTemplate jdbc;
    public JdbcCredentialRetentionScan(JdbcTemplate jdbc) {this.jdbc=java.util.Objects.requireNonNull(jdbc);}
    @Override
    public List<Candidate> scan(CredentialScope scope, Instant now, Instant afterTime, Long afterId, int limit) {
        var owner = CredentialOwnerPredicate.forAlias(scope, "s");
        return scan(owner, scope.ownerScope() == MetadataScope.TENANT ? scope : null, now, afterTime, afterId, limit);
    }

    @Override
    public List<Candidate> scanAppOwners(Instant now, Instant afterTime, Long afterId, int limit) {
        return scan(new CredentialOwnerPredicate("s.owner_scope='APP' AND s.app_id IS NOT NULL AND s.tenant_id IS NULL",
                List.of()), null, now, afterTime, afterId, limit);
    }

    @Override
    public Optional<CredentialScope> findAppOwner(Long credentialId) {
        // Ownership is durable even if an App can no longer admit executions.
        return jdbc.query("""
                SELECT app_id FROM credential
                WHERE id=? AND owner_scope='APP' AND app_id IS NOT NULL AND tenant_id IS NULL
                """, (rs, row) -> CredentialScope.app(rs.getLong("app_id")), credentialId).stream().findFirst();
    }

    private List<Candidate> scan(CredentialOwnerPredicate owner, CredentialScope tenantScope, Instant now,
            Instant afterTime, Long afterId, int limit) {
        if (limit < 1 || limit > 1000 || (afterTime == null) != (afterId == null)) {
            throw new IllegalArgumentException("CREDENTIAL_RETENTION_CURSOR_INVALID");
        }
        var sources = new ArrayList<>(List.of(
                "SELECT s.credential_id,s.destroy_after AS due" + LONG_TERM_FROM + owner.sql()
                        + " AND s.material_version<>r.current_version AND s.destroy_after<=?",
                "SELECT s.credential_id,r.updated_at+INTERVAL '24 hours' AS due" + LONG_TERM_FROM + owner.sql()
                        + " AND r.status='REVOKED' AND r.updated_at<=?",
                "SELECT s.credential_id,r.expires_at+INTERVAL '24 hours' AS due" + LONG_TERM_FROM + owner.sql()
                        + " AND r.expires_at<=?"
        ));
        var parameters = new ArrayList<Object>();
        var cutoff = Timestamp.from(now);
        var longTermGraceCutoff = Timestamp.from(now.minusSeconds(86400));
        for (var due : List.of(cutoff, longTermGraceCutoff, longTermGraceCutoff)) {
            parameters.addAll(owner.ids());
            parameters.add(due);
        }
        if (tenantScope != null) {
            sources.addAll(OAUTH_SOURCES);
            for (int i = 0; i < OAUTH_SOURCES.size(); i++) {
                parameters.add(tenantScope.appId());
                parameters.add(tenantScope.tenantId());
            }
        }
        String sql = "SELECT credential_id,eligible_at FROM (SELECT credential_id,min(due) AS eligible_at FROM ("
                + String.join(" UNION ALL ", sources) + ") deadlines WHERE due<=? GROUP BY credential_id) candidates";
        parameters.add(Timestamp.from(now));
        if (afterTime != null) {
            sql += " WHERE (eligible_at,credential_id)>(?,?)";
            parameters.add(Timestamp.from(afterTime));
            parameters.add(afterId);
        }
        sql += " ORDER BY eligible_at,credential_id LIMIT ?";
        parameters.add(limit);
        return jdbc.query(sql, (rs, row) -> new Candidate(rs.getLong("credential_id"),
                rs.getTimestamp("eligible_at").toInstant()), parameters.toArray());
    }
}
