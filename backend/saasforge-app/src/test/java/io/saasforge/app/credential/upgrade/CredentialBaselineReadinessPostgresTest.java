package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.fileparsing.FileParseDeliveryCutover;
import io.saasforge.app.credential.payment.WechatLegacyGateFixture;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static io.saasforge.app.credential.schema.CredentialAdoptionReadiness.Status.LEGACY_CONFIGURED;
import static io.saasforge.app.credential.schema.CredentialAdoptionReadiness.Status.MISSING;
import static io.saasforge.app.credential.schema.CredentialAdoptionReadiness.Status.UNVERIFIED;
import static io.saasforge.app.credential.schema.CredentialAdoptionReadiness.Status.VERIFIED_EMPTY;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class CredentialBaselineReadinessPostgresTest {
    private static final String SCHEMA_VERSION = "20261117102500";
    private static final String SEED_VERSION = "20261117102501";
    private static final String SEED_SCRIPT = "V20261117102501__seed_platform.sql";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void requiresExactSuccessfulSeedAndTheExpectedActiveBatch() {
        var database = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        var schema = Flyway.configure().dataSource(database).target(SCHEMA_VERSION).load();
        schema.migrate();
        var readiness = new CredentialAdoptionReadiness(database);
        var jdbc = new JdbcTemplate(database);
        String batch = FileParseDeliveryCutover.BATCH;
        String stage = FileParseDeliveryCutover.STAGE;

        assertThat(readiness.status(batch, stage, false)).isEqualTo(MISSING);
        Flyway.configure().dataSource(database).load().migrate();
        WechatLegacyGateFixture.gate(database).requireAvailable();
        assertThat(readiness.status(batch, stage, false)).isEqualTo(VERIFIED_EMPTY);
        assertThat(readiness.status(batch, stage, true)).isEqualTo(LEGACY_CONFIGURED);
        assertThat(readiness.status(batch, "20261117102500", false)).isEqualTo(UNVERIFIED);

        jdbc.update("update flyway_schema_history set script='different_seed.sql' where version=?", SEED_VERSION);
        assertThat(readiness.status(batch, stage, false)).isEqualTo(UNVERIFIED);
        jdbc.update("update flyway_schema_history set script=?, success=false where version=?", SEED_SCRIPT, SEED_VERSION);
        assertThat(readiness.status(batch, stage, false)).isEqualTo(UNVERIFIED);
        jdbc.update("update flyway_schema_history set success=true where version=?", SEED_VERSION);
        jdbc.update("""
                update credential_adoption_batch set last_failed_at=staged_at + interval '1 second',
                    last_failure_phase='STAGE', last_failure_code='MANIFEST_MISMATCH',
                    last_failure_execution_reference='credential-adoption:test'
                where batch_code=?
                """, batch);
        assertThat(readiness.status(batch, stage, false)).isEqualTo(UNVERIFIED);
        jdbc.update("delete from credential_adoption_batch where batch_code=?", batch);
        assertThat(readiness.status(batch, stage, false)).isEqualTo(MISSING);
    }
}
