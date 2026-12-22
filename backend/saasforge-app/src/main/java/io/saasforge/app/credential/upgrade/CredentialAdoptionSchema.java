package io.saasforge.app.credential.upgrade;

import org.flywaydb.core.Flyway;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;
import static io.saasforge.app.credential.schema.CredentialAdoptionReadiness.BASELINE_SEED_SCRIPT;
import static io.saasforge.app.credential.schema.CredentialAdoptionReadiness.BASELINE_SEED_VERSION;

/** Pins the actual Flyway boundary on the mutation session for the duration of the transaction. */
final class CredentialAdoptionSchema {
    // Flyway 12.4.0 PostgreSQLConnection#lock and PostgreSQLAdvisoryLockTemplate derive the database lock
    // from the Java hash of the quoted history relation. The concurrent Flyway test verifies this handshake.
    private static final long FLYWAY_POSTGRESQL_HISTORY_LOCK_PREFIX = 77431708279161L;

    private final DataSource migrationSource;
    private final JdbcTemplate lockedJdbc;
    private final String schemaName;
    private final String historyRelation;

    CredentialAdoptionSchema(DataSource migrationSource, JdbcTemplate lockedJdbc) {
        this.migrationSource = migrationSource;
        this.lockedJdbc = lockedJdbc;
        schemaName = lockedJdbc.queryForObject("select current_schema()", String.class);
        if (schemaName == null) throw failure("SCHEMA_STAGE_INVALID");
        historyRelation = quoteIdentifier(schemaName) + "." + quoteIdentifier("flyway_schema_history");
    }

    void lockAndValidate() {
        if (!historyExists()) throw failure("STAGE_REQUIRED");
        long flywayLock = FLYWAY_POSTGRESQL_HISTORY_LOCK_PREFIX + historyRelation.hashCode();
        if (!Boolean.TRUE.equals(lockedJdbc.queryForObject("select pg_try_advisory_xact_lock(?)",
                Boolean.class, flywayLock))) throw failure("SCHEMA_STAGE_BUSY");
        try {
            lockedJdbc.execute("lock table " + historyRelation + " in share mode nowait");
        } catch (CannotAcquireLockException busy) {
            throw failure("SCHEMA_STAGE_BUSY");
        }
        String current = currentVersion();
        if (current == null || current.compareTo(BASELINE_SEED_VERSION) < 0) throw failure("STAGE_REQUIRED");
        if (!Boolean.TRUE.equals(lockedJdbc.queryForObject("""
                select exists(select 1 from %s where success and version=? and type='SQL' and script=?)
                """.formatted(historyRelation), Boolean.class, BASELINE_SEED_VERSION, BASELINE_SEED_SCRIPT))) {
            throw failure("SCHEMA_STAGE_INVALID");
        }
        var flyway = Flyway.configure().dataSource(migrationSource).defaultSchema(schemaName)
                .locations("classpath:db/migration").ignoreMigrationPatterns(new String[0]).load();
        if (!flyway.validateWithResult().validationSuccessful || flyway.info().pending().length != 0) {
            throw failure("SCHEMA_STAGE_INVALID");
        }
    }

    private boolean historyExists() {
        return Boolean.TRUE.equals(lockedJdbc.queryForObject("select to_regclass(?) is not null",
                Boolean.class, historyRelation));
    }

    private String currentVersion() {
        return lockedJdbc.queryForObject("""
                select max(version) from %s where success and version is not null
                """.formatted(historyRelation), String.class);
    }

    private static String quoteIdentifier(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }
}
