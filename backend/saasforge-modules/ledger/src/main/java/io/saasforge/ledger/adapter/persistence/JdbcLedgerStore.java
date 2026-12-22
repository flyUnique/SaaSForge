package io.saasforge.ledger.adapter.persistence;

import io.saasforge.common.crypto.Sha256Digests;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import io.saasforge.ledger.core.LedgerModel.Snapshot;
import io.saasforge.ledger.core.LedgerModel.View;
import io.saasforge.ledger.port.LedgerStore;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import org.springframework.jdbc.core.JdbcTemplate;
import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.Optional;

public final class JdbcLedgerStore implements LedgerStore {
    private final JdbcTemplate jdbc;
    private final ReportCanonicalJson json = new ReportCanonicalJson();
    private final JsonMapper lossless = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    public JdbcLedgerStore(DataSource source) { jdbc = new JdbcTemplate(source); }

    @Override public Optional<Snapshot> findRequest(long app, long tenant, long actor, String key) {
        return snapshotQuery("select payload, payload_digest from ledger_snapshot where source_app_id=? and tenant_id=? and requested_by=? and idempotency_key=?",
                app, tenant, actor, key);
    }
    @Override public Snapshot save(Snapshot snapshot) {
        String payload = json.write(snapshot);
        jdbc.update("""
                insert into ledger_snapshot(id,source_app_id,tenant_id,requested_by,request_session_id,idempotency_key,
                    request_digest,payload,payload_digest,created_at,expires_at)
                values (?,?,?,?,?,?,?,cast(? as jsonb),?,?,?)
                on conflict (source_app_id,tenant_id,requested_by,idempotency_key) do nothing
                """, snapshot.id(), snapshot.appId(), snapshot.tenantId(), snapshot.requestedBy(), snapshot.requestSessionId(),
                snapshot.idempotencyKey(), snapshot.requestDigest(), payload, digest(payload),
                Timestamp.from(snapshot.createdAt()), Timestamp.from(snapshot.expiresAt()));
        return findRequest(snapshot.appId(), snapshot.tenantId(), snapshot.requestedBy(), snapshot.idempotencyKey()).orElseThrow();
    }
    @Override public Optional<Snapshot> snapshot(long app, long tenant, long actor, long id) {
        return snapshotQuery("select payload, payload_digest from ledger_snapshot where source_app_id=? and tenant_id=? and requested_by=? and id=?",
                app, tenant, actor, id);
    }
    @Override public View saveView(View view) {
        String payload = json.write(view);
        String path = digest(json.write(view.path()));
        jdbc.update("""
                insert into ledger_view(id,source_app_id,tenant_id,requested_by,snapshot_id,path_digest,payload,payload_digest,created_at)
                values (?,?,?,?,?,?,cast(? as jsonb),?,?)
                on conflict (source_app_id,tenant_id,requested_by,snapshot_id,path_digest) do nothing
                """, view.id(), view.appId(), view.tenantId(), view.requestedBy(), view.snapshotId(), path,
                payload, digest(payload), Timestamp.from(view.createdAt()));
        return jdbc.query("""
                select payload,payload_digest from ledger_view
                where source_app_id=? and tenant_id=? and requested_by=? and snapshot_id=? and path_digest=?
                """, (rs, row) -> decode(rs.getString(1), rs.getString(2), View.class),
                view.appId(), view.tenantId(), view.requestedBy(), view.snapshotId(), path).getFirst();
    }
    @Override public Optional<View> view(long app, long tenant, long actor, long id) {
        return jdbc.query("""
                select payload,payload_digest from ledger_view where source_app_id=? and tenant_id=? and requested_by=? and id=?
                """, (rs, row) -> decode(rs.getString(1), rs.getString(2), View.class), app, tenant, actor, id).stream().findFirst();
    }
    private Optional<Snapshot> snapshotQuery(String sql, Object... args) {
        return jdbc.query(sql, (rs, row) -> decode(rs.getString(1), rs.getString(2), Snapshot.class), args).stream().findFirst();
    }
    private <T> T decode(String payload, String expectedDigest, Class<T> type) {
        try {
            // Tree parsing must retain decimal precision before canonical digest checking and typed conversion.
            var tree = lossless.readTree(payload);
            String canonical = json.write(tree);
            if (!digest(canonical).equals(expectedDigest)) throw new IllegalStateException("LEDGER_PAYLOAD_CORRUPT");
            return json.read(tree, type);
        } catch (tools.jackson.core.JacksonException exception) {
            throw new IllegalStateException("LEDGER_PAYLOAD_CORRUPT", exception);
        }
    }
    private static String digest(String value) { return Sha256Digests.bytes(value.getBytes(StandardCharsets.UTF_8)); }
}
