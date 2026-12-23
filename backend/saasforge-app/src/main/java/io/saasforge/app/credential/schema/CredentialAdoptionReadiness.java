package io.saasforge.app.credential.schema;

import io.saasforge.credential.core.model.CredentialConsumerRef;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** Synchronous startup gate for an owning Provider factory, checked before constructing clients or consumers. */
public final class CredentialAdoptionReadiness {
    public enum Status { MISSING, LEGACY_CONFIGURED, UNVERIFIED, VERIFIED_EMPTY, CUTOVER }

    public static final String BASELINE_SEED_VERSION = "20261222223000";
    public static final String BASELINE_SEED_SCRIPT = "V20261222223000__complete_platform_schema.sql";

    private final JdbcTemplate jdbc;

    public CredentialAdoptionReadiness(DataSource source) {
        jdbc = new JdbcTemplate(source);
    }

    public Status status(String batch, String expectedStage, boolean legacyConfigured) {
        CredentialConsumerRef.requireType(batch);
        if (expectedStage == null || !expectedStage.matches("[0-9]{14}")) {
            throw new IllegalArgumentException("CREDENTIAL_ADOPTION_SCHEMA_STAGE_INVALID");
        }
        if (legacyConfigured) return Status.LEGACY_CONFIGURED;
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                select to_regclass('credential_adoption_batch') is not null
                    and to_regclass('flyway_schema_history') is not null
                """, Boolean.class))) {
            return Status.MISSING;
        }
        return jdbc.query("""
                select case
                    when b.stage_version is distinct from ? or not exists(select 1 from flyway_schema_history h
                        where h.success and h.version=? and h.type='SQL' and h.script=?) then 'UNVERIFIED'
                    when b.state='VERIFIED_EMPTY' and b.last_failed_at > coalesce(b.verified_at,b.staged_at)
                        then 'UNVERIFIED'
                    when b.state in ('VERIFIED_EMPTY','CUTOVER') then b.state
                    else 'UNVERIFIED'
                end
                from credential_adoption_batch b where b.batch_code=? and b.execution_scope='PLATFORM'
                    and b.superseded_by_attempt_id is null
                """, (rs, row) -> Status.valueOf(rs.getString(1)), expectedStage, BASELINE_SEED_VERSION, BASELINE_SEED_SCRIPT, batch)
                .stream().findFirst().orElse(Status.MISSING);
    }

    public static Status statusOnConnection(Connection connection, String batch, String expectedStage) {
        return new CredentialAdoptionReadiness(new SingleConnectionDataSource(connection, true)).status(batch, expectedStage, false);
    }

    public void requireReady(String batch, String expectedStage, boolean legacyConfigured) {
        var current = status(batch, expectedStage, legacyConfigured);
        if (current != Status.CUTOVER && current != Status.VERIFIED_EMPTY) {
            throw new IllegalStateException("CREDENTIAL_ADOPTION_" + current.name());
        }
    }
}
