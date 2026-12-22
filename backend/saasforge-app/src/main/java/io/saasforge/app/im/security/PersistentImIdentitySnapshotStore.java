package io.saasforge.app.im.security;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImRules;
import org.springframework.jdbc.core.JdbcTemplate;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Objects;
import java.util.function.Supplier;

/** Immutable cross-module identity snapshot; no bearer token or credential material is retained. */
public final class PersistentImIdentitySnapshotStore implements ImIdentitySnapshotStore {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final Supplier<Long> ids;
    private final Clock clock;
    public PersistentImIdentitySnapshotStore(JdbcTemplate jdbc, ObjectMapper json, Supplier<Long> ids, Clock clock) {
        this.jdbc = Objects.requireNonNull(jdbc); this.json = Objects.requireNonNull(json);
        this.ids = Objects.requireNonNull(ids); this.clock = Objects.requireNonNull(clock);
    }
    @Override public String save(AgentRunIdentitySnapshot snapshot) {
        Long id = ids.get(); ImRules.id(id);
        try {
            jdbc.update("""
                    insert into im_identity_snapshot(id, tenant_id, source_app_id, principal_id, session_id,
                    snapshot_payload, captured_by, captured_at) values (?, ?, ?, ?, ?, cast(? as jsonb), ?, ?)
                    """, id, snapshot.tenantId(), snapshot.sourceAppId(), snapshot.principalId(), snapshot.sessionId(),
                    json.writeValueAsString(snapshot), snapshot.principalId(), Timestamp.from(clock.instant()));
            return id.toString();
        } catch (JacksonException failure) { throw new ImException("IM_IDENTITY_ENCODING_FAILED"); }
    }
    @Override public AgentRunIdentitySnapshot load(ImExecutionIdentity identity) {
        ImRules.require(identity.reference().matches("[1-9][0-9]{0,18}"), "IM_IDENTITY_UNAVAILABLE");
        long id;
        try { id = Long.parseLong(identity.reference()); }
        catch (NumberFormatException failure) { throw new ImException("IM_IDENTITY_UNAVAILABLE"); }
        return jdbc.query("""
                select snapshot_payload::text from im_identity_snapshot where id=? and tenant_id=?
                and source_app_id=? and principal_id=? and session_id=?
                """, (row, index) -> decode(row.getString(1)), id, identity.scope().tenantId(), identity.scope().sourceAppId(),
                identity.principalId(), identity.sessionId()).stream().findFirst().orElse(null);
    }
    private AgentRunIdentitySnapshot decode(String encoded) {
        try { return json.readValue(encoded, AgentRunIdentitySnapshot.class); }
        catch (JacksonException failure) { throw new ImException("IM_IDENTITY_UNAVAILABLE"); }
    }
}
