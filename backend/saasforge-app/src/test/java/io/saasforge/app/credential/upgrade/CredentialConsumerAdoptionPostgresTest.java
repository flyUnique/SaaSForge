package io.saasforge.app.credential.upgrade;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.schema.CredentialSchemaGuardAutoConfiguration;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.Authorization;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.BindingPlan;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.InventoryItem;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.MaterialOrigin;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.SourceCoordinate;
import io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.MaintenanceProof;
import io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Report;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.awaitility.Awaitility.await;

@Testcontainers
class CredentialConsumerAdoptionPostgresTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");

    private static final String BATCH = "SYNTHETIC_PROVIDER";
    private static final String SCHEMA_VERSION = "20261117102500";
    private static final String SEED_VERSION = "20261117102501";
    private static final String CHECKPOINT = "20261109132231";
    private static final String VALUE = "fixture-material-only-in-offline-process";
    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private static final String SAFE_DIGEST = "a".repeat(64);

    private DriverManagerDataSource dataSource;
    private JdbcTemplate jdbc;
    private CredentialAdoptionReadiness readiness;
    private SyntheticAdapter adapter;
    private CredentialConsumerAdoptionCommand command;

    @BeforeEach
    void reset() {
        dataSource = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("drop schema public cascade");
        jdbc.execute("create schema public");
        readiness = new CredentialAdoptionReadiness(dataSource);
        adapter = new SyntheticAdapter();
        var ids = new AtomicLong(10000);
        command = new CredentialConsumerAdoptionCommand(dataSource, adapter, Map.of("current", KEY), "current",
                Clock.systemUTC(), ids::incrementAndGet);
    }

    @Test
    void readinessRequiresAnExplicitVerifiedEmptyBatchEvenOnAFreshDatabase() {
        assertThat(readiness.status(BATCH, CHECKPOINT, false).name()).isEqualTo("MISSING");
        assertThat(readiness.status(BATCH, CHECKPOINT, true).name()).isEqualTo("LEGACY_CONFIGURED");
        assertThatThrownBy(() -> readiness.requireReady(BATCH, CHECKPOINT, false))
                .hasMessage("CREDENTIAL_ADOPTION_MISSING");

        initializeSchema();
        var empty = new Manifest(List.of());
        assertThat(run(Phase.STAGE, empty).state()).isEqualTo("VERIFIED_EMPTY");
        assertThat(run(Phase.STAGE, empty).reentry()).isTrue();
        assertThat(run(Phase.CUTOVER, empty).code()).isEqualTo("PHASE_INVALID");
        assertThat(readiness.status(BATCH, CHECKPOINT, false).name()).isEqualTo("VERIFIED_EMPTY");
        assertThat(readiness.status(BATCH, CHECKPOINT, true).name()).isEqualTo("LEGACY_CONFIGURED");
        assertThatThrownBy(() -> readiness.requireReady(BATCH, SCHEMA_VERSION, false))
                .hasMessage("CREDENTIAL_ADOPTION_UNVERIFIED");
    }

    @Test
    void importsExactOwnerAndRevisionAndResumesWithoutRecreatingCredentials() throws Exception {
        sourceSchema();
        PlatformSchemaFixture.seedScope(dataSource, 11L, 21L);
        PlatformSchemaFixture.seedScope(dataSource, 12L, 22L);
        var first = legacy(1, CredentialScope.app(11L), false);
        var otherApp = legacy(2, CredentialScope.app(12L), false);
        var tenant = legacy(3, new CredentialScope(11L, 21L), false);
        var otherTenant = legacy(4, new CredentialScope(11L, 22L), false);
        var platform = legacy(5, CredentialScope.global(), true);
        var exact = new Manifest(List.of(platform, otherTenant, first, tenant, otherApp));

        var foreign = new Authorization(first.source(), first.origin(), CredentialScope.app(12L), first.binding());
        assertThat(run(Phase.STAGE, new Manifest(List.of(foreign, otherApp, tenant, otherTenant, platform))).code())
                .isEqualTo("MANIFEST_MISMATCH");
        assertThat(count("credential")).isZero();
        assertThat(run(Phase.STAGE, exact).state()).isEqualTo("STAGED");
        assertThat(readiness.status(BATCH, CHECKPOINT, false).name()).isEqualTo("UNVERIFIED");
        assertThat(run(Phase.IMPORT, exact).affected()).isEqualTo(5);
        assertThat(run(Phase.IMPORT, new Manifest(exact.authorizations().reversed())).affected()).isZero();
        assertThat(count("credential")).isEqualTo(5);
        assertThat(jdbc.queryForList("""
                select owner_scope||':'||coalesce(app_id::text,'-')||':'||coalesce(tenant_id::text,'-')
                from credential where created_by_type='SYSTEM' and created_by_id is null
                    and created_execution_reference='credential-adoption:import'
                """, String.class)).containsExactlyInAnyOrder("APP:11:-", "APP:12:-", "TENANT:11:21",
                "TENANT:11:22", "GLOBAL:-:-");
        assertThat(jdbc.queryForList("select current_version from credential", Long.class))
                .containsOnly(7L).hasSize(5);
        assertThat(jdbc.queryForMap("""
                select source_id,source_namespace,source_code,source_revision,target_binding_generation
                from credential_import_entry where source_owner_scope='GLOBAL'
                """)).containsEntry("source_id", null).containsEntry("source_namespace", "fixtures")
                .containsEntry("source_code", "provider-5").containsEntry("source_revision", "7")
                .containsEntry("target_binding_generation", 1L);
        assertThat(run(Phase.VERIFY, exact).state()).isEqualTo("VERIFIED");
        assertThat(readiness.status(BATCH, CHECKPOINT, false).name()).isEqualTo("UNVERIFIED");
        assertThat(run(Phase.CUTOVER, exact).state()).isEqualTo("CUTOVER");
        assertThat(readiness.status(BATCH, CHECKPOINT, false).name()).isEqualTo("CUTOVER");

        adapter.material.clear();
        adapter.inventoryFailure = new AssertionError(VALUE);
        var receipt = jdbc.queryForMap("""
                select cutover_at,cutover_execution_reference from credential_adoption_batch where batch_code=?
                """, BATCH);
        assertThat(run(Phase.CUTOVER, exact).reentry()).isTrue();
        assertThat(jdbc.queryForMap("""
                select cutover_at,cutover_execution_reference from credential_adoption_batch where batch_code=?
                """, BATCH))
                .isEqualTo(receipt);
        assertThat(run(Phase.CUTOVER, new Manifest(List.of(first))).code()).isEqualTo("MANIFEST_MISMATCH");
        assertThat(run(Phase.IMPORT, exact).code()).isEqualTo("PHASE_INVALID");
        String secretDigest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(VALUE.getBytes(StandardCharsets.UTF_8)));
        assertThat(jdbc.queryForObject("select row_to_json(e)::text from credential_import_entry e where source_id=1",
                String.class)).doesNotContain(VALUE, secretDigest);
        assertThatThrownBy(() -> jdbc.update("update credential_import_entry set source_id=9 where source_code='provider-5'"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_credential_import_checkpoint_shape");
    }

    @Test
    void rejectsMissingExpiredAndForgedPhaseBeforeAnyCredentialWrite() {
        sourceSchema();
        var manifest = new Manifest(List.of(legacy(1, CredentialScope.global(), false)));
        assertThat(run(Phase.IMPORT, manifest).code()).isEqualTo("STAGE_REQUIRED");
        assertThat(command.run(Phase.STAGE, manifest, null, null).code()).isEqualTo("MAINTENANCE_REQUIRED");
        assertThat(command.run(Phase.STAGE, manifest, new MaintenanceProof("credential-adoption:expired",
                Instant.now().minusSeconds(1)), null).code()).isEqualTo("MAINTENANCE_EXPIRED");
        assertThat(run(Phase.STAGE, manifest).state()).isEqualTo("STAGED");
        assertThat(run(Phase.VERIFY, manifest).code()).isEqualTo("PHASE_INVALID");
        assertThat(run(Phase.CUTOVER, manifest).code()).isEqualTo("PHASE_INVALID");
        assertThat(command.run(Phase.IMPORT, manifest, null, activeAttempt()).code()).isEqualTo("MAINTENANCE_REQUIRED");
        assertThat(count("credential")).isZero();
        assertThat(count("credential_import_entry")).isZero();
    }

    @Test
    void sourceRevisionDriftAfterVerificationKeepsTheGateClosed() {
        var manifest = verified();
        jdbc.update("update synthetic_legacy set revision=8 where id=1");
        assertThat(run(Phase.CUTOVER, manifest).code()).isEqualTo("MANIFEST_MISMATCH");
        assertThat(jdbc.queryForObject("select last_failure_code from credential_adoption_batch where batch_code=?", String.class, BATCH))
                .isEqualTo("MANIFEST_MISMATCH");
        assertThat(jdbc.queryForObject("select last_failure_execution_reference from credential_adoption_batch where batch_code=?",
                String.class, BATCH)).isEqualTo("credential-adoption:cutover");
        assertThat(readiness.status(BATCH, CHECKPOINT, false).name()).isEqualTo("UNVERIFIED");
    }

    @Test
    void materialAndTargetDriftAreRecheckedAtCutoverEvenWithTheSameSourceRevision() {
        var manifest = verified();
        adapter.material.put(1L, VALUE + "-changed");
        assertThat(run(Phase.CUTOVER, manifest).code()).isEqualTo("MATERIAL_CHANGED");
        adapter.material.put(1L, VALUE);
        jdbc.update("update synthetic_legacy set binding_id=binding_id+1 where id=1");
        assertThat(run(Phase.CUTOVER, manifest).code()).isEqualTo("TARGET_CHANGED");
        assertThat(readiness.status(BATCH, CHECKPOINT, false).name()).isEqualTo("UNVERIFIED");
    }

    @Test
    void cutoverIsExclusiveAndRechecksActiveLegacyWork() throws Exception {
        var manifest = verified();
        jdbc.update("update synthetic_legacy set active=true where id=1");
        assertThat(run(Phase.CUTOVER, manifest).code()).isEqualTo("SOURCE_NOT_QUIESCENT");
        jdbc.update("update synthetic_legacy set active=false where id=1");
        adapter.entered = new CountDownLatch(1);
        adapter.release = new CountDownLatch(1);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var first = pool.submit(() -> run(Phase.CUTOVER, manifest));
            try {
                assertThat(adapter.entered.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(run(Phase.CUTOVER, manifest).code()).isEqualTo("ADOPTION_ALREADY_RUNNING");
                assertThat(readiness.status(BATCH, CHECKPOINT, false).name()).isEqualTo("UNVERIFIED");
            } finally {
                adapter.release.countDown();
            }
            assertThat(first.get(10, TimeUnit.SECONDS).state()).isEqualTo("CUTOVER");
        }
    }

    @Test
    void missingMaterialOnStillEligibleRevisionBlocksPreflightAndImportAtomically() {
        sourceSchema();
        var a = legacy(1, CredentialScope.global(), false);
        var b = legacy(2, CredentialScope.global(), true);
        var manifest = new Manifest(List.of(a, b));
        assertThat(run(Phase.STAGE, manifest).state()).isEqualTo("STAGED");
        adapter.material.remove(2L);
        assertThat(run(Phase.PREFLIGHT, manifest).code()).isEqualTo("MATERIAL_MISSING");
        assertThat(run(Phase.IMPORT, manifest).code()).isEqualTo("MATERIAL_MISSING");
        assertThat(count("credential")).isZero();
        assertThat(count("credential_binding")).isZero();
        assertThat(count("credential_import_entry")).isZero();
        assertThat(jdbc.queryForObject("select count(*) from synthetic_legacy where binding_id is not null",
                Integer.class)).isZero();
        assertThat(readiness.status(BATCH, CHECKPOINT, false).name()).isEqualTo("UNVERIFIED");
    }

    @Test
    void aFailedAdapterWriteRollsBackItsBindingAndAllImportedCredentials() {
        sourceSchema();
        var manifest = new Manifest(List.of(legacy(1, CredentialScope.global(), false)));
        assertThat(run(Phase.STAGE, manifest).state()).isEqualTo("STAGED");
        adapter.failAfterBinding = true;
        var logger = (Logger) LoggerFactory.getLogger(TransactionTemplate.class);
        var appender = new ListAppender<ILoggingEvent>();
        var priorLevel = logger.getLevel();
        var priorAdditivity = logger.isAdditive();
        appender.start();
        logger.setLevel(Level.DEBUG);
        logger.setAdditive(false);
        logger.addAppender(appender);
        try {
            var failed = run(Phase.IMPORT, manifest);
            assertThat(failed.code()).isEqualTo("ADOPTION_FAILED");
            assertThat(failed.toString()).doesNotContain(VALUE);
            adapter.failInventory = true;
            assertThat(run(Phase.PREFLIGHT, manifest).code()).isEqualTo("ADOPTION_FAILED");
            boolean transactionLoggedSecret = appender.list.stream()
                    .anyMatch(event -> event.getFormattedMessage().contains(VALUE) || event.getThrowableProxy() != null
                            && ThrowableProxyUtil.asString(event.getThrowableProxy()).contains(VALUE));
            assertThat(transactionLoggedSecret).as("debug logs contain source material").isFalse();
        } finally {
            logger.detachAppender(appender);
            logger.setAdditive(priorAdditivity);
            logger.setLevel(priorLevel);
            appender.stop();
        }
        assertThat(count("credential")).isZero();
        assertThat(count("credential_binding")).isZero();
        assertThat(count("credential_import_entry")).isZero();
        assertThat(jdbc.queryForObject("select binding_id from synthetic_legacy where id=1", Long.class)).isNull();
    }

    @Test
    void expiresAProofDuringCutoverAndRollsBackTheReadyReceipt() {
        var manifest = verified();
        adapter.delayCutover = true;
        var proof = new MaintenanceProof("credential-adoption:short-window", Instant.now().plusSeconds(3));
        assertThat(command.run(Phase.CUTOVER, manifest, proof, activeAttempt()).code()).isEqualTo("MAINTENANCE_EXPIRED");
        assertThat(adapter.finishEntered).isTrue();
        assertThat(readiness.status(BATCH, CHECKPOINT, false).name()).isEqualTo("UNVERIFIED");
        assertThat(jdbc.queryForObject("select cutover_written from synthetic_legacy where id=1", Boolean.class)).isFalse();
    }

    @Test
    void preflightReportsOnlySafeCoordinatesAndNeverCreatesAnImportFact() {
        sourceSchema();
        var manifest = new Manifest(List.of(legacy(1, CredentialScope.global(), true)));
        var out = new ByteArrayOutputStream();
        var report = run(Phase.PREFLIGHT, manifest);
        CredentialConsumerAdoptionMain.writeReport(report, new PrintStream(out, true, StandardCharsets.UTF_8));
        assertThat(out.toString(StandardCharsets.UTF_8)).contains("provider-1", "DEPLOYMENT_VARIABLE")
                .doesNotContain(VALUE, KEY);
        assertThat(count("credential")).isZero();
        assertThat(batchCount()).isZero();
    }

    @Test
    void refusesToStageBeforeTheBaselineSeedIsApplied() {
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration")
                .target(SCHEMA_VERSION).load().migrate();
        var report = run(Phase.STAGE, new Manifest(List.of()));
        assertThat(report.code()).isEqualTo("STAGE_REQUIRED");
        assertThat(batchCount()).isZero();
    }

    @Test
    void manifestCannotAuthorizeTheSameRevisionFromADifferentMaterialOrigin() {
        sourceSchema();
        var manifest = new Manifest(List.of(legacy(1, CredentialScope.global(), true)));
        assertThat(run(Phase.STAGE, manifest).state()).isEqualTo("STAGED");
        adapter.controlledFile = true;
        assertThat(run(Phase.IMPORT, manifest).code()).isEqualTo("MANIFEST_MISMATCH");
        assertThat(count("credential")).isZero();
    }

    @Test
    void emptyStageReentryDetectsNewEligibleLegacySourceAndClosesReadiness() {
        sourceSchema();
        var empty = new Manifest(List.of());
        var initial = run(Phase.STAGE, empty);
        assertThat(initial.state()).isEqualTo("VERIFIED_EMPTY");
        var next = new Manifest(List.of(legacy(1, CredentialScope.global(), true)));
        assertThat(run(Phase.STAGE, empty).code()).isEqualTo("MANIFEST_MISMATCH");
        assertThat(readiness.status(BATCH, CHECKPOINT, false).name()).isEqualTo("UNVERIFIED");
        assertThat(command.run(Phase.RESTAGE, next, proof(Phase.RESTAGE), Long.valueOf(initial.attemptId())).state())
                .isEqualTo("STAGED");
        assertThat(readiness.status(BATCH, CHECKPOINT, false).name()).isEqualTo("UNVERIFIED");
        assertThat(count("synthetic_legacy")).isOne();
        assertThat(run(Phase.IMPORT, next).state()).isEqualTo("IMPORTED");
        assertThat(run(Phase.VERIFY, next).state()).isEqualTo("VERIFIED");
        assertThat(run(Phase.CUTOVER, next).state()).isEqualTo("CUTOVER");
    }

    @Test
    void failedExactRestageClosesEmptyGateWhenAnEligibleLegacyRevisionLacksMaterial(@TempDir Path directory) throws Exception {
        sourceSchema();
        var initial = run(Phase.STAGE, new Manifest(List.of()));
        assertThat(initial.state()).isEqualTo("VERIFIED_EMPTY");
        var original = jdbc.queryForMap("""
                select id,state,manifest_sha256,staged_at,verified_at,stage_execution_reference
                from credential_adoption_batch where batch_code=?
                """, BATCH);
        var next = new Manifest(List.of(legacy(1, CredentialScope.global(), true)));
        adapter.material.clear();
        var manifest = directory.resolve("missing-material.json");
        Files.writeString(manifest, CredentialConsumerAdoptionCommand.JSON.writeValueAsString(next));
        var output = new ByteArrayOutputStream();
        var stream = new PrintStream(output, true, StandardCharsets.UTF_8);

        assertThat(adoptionCli(new String[]{"restage", "--batch", BATCH, "--manifest", manifest.toString(), "--supersedes",
                initial.attemptId(), "--execution-reference", "credential-adoption:missing-material", "--maintenance-expires-at",
                Instant.now().plusSeconds(300).toString()}, stream)).isEqualTo(2);
        assertThat(output.toString(StandardCharsets.UTF_8)).contains("MATERIAL_MISSING").doesNotContain(VALUE);
        assertThat(readiness.status(BATCH, CHECKPOINT, false)).isEqualTo(CredentialAdoptionReadiness.Status.UNVERIFIED);
        assertThat(jdbc.queryForMap("""
                select id,state,manifest_sha256,staged_at,verified_at,stage_execution_reference
                from credential_adoption_batch where batch_code=?
                """, BATCH)).isEqualTo(original);
        assertThat(jdbc.queryForMap("""
                select last_failure_phase,last_failure_code,last_failure_execution_reference,superseded_by_attempt_id
                from credential_adoption_batch where batch_code=?
                """, BATCH)).containsEntry("last_failure_phase", "RESTAGE").containsEntry("last_failure_code", "MATERIAL_MISSING")
                .containsEntry("last_failure_execution_reference", "credential-adoption:missing-material")
                .containsEntry("superseded_by_attempt_id", null);
        assertThat(count("credential")).isZero();
        assertThat(count("credential_import_entry")).isZero();
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(CredentialSchemaGuardAutoConfiguration.class))
                .withBean(javax.sql.DataSource.class, () -> dataSource)
                .withUserConfiguration(SyntheticProviderConfiguration.class)
                .run(context -> assertThat(context.getStartupFailure()).hasRootCauseMessage("CREDENTIAL_ADOPTION_UNVERIFIED"));

        adapter.material.put(1L, VALUE);
        assertThat(command.run(Phase.RESTAGE, next, proof(Phase.RESTAGE), Long.valueOf(initial.attemptId())).state())
                .isEqualTo("STAGED");
        assertThat(readiness.status(BATCH, CHECKPOINT, false)).isEqualTo(CredentialAdoptionReadiness.Status.UNVERIFIED);
    }

    @Test
    void waitingHistoryLockerObservesInvalidationBeforeItCanInterpose() throws Exception {
        sourceSchema();
        var initial = run(Phase.STAGE, new Manifest(List.of()));
        assertThat(initial.state()).isEqualTo("VERIFIED_EMPTY");
        var attempt = Long.valueOf(initial.attemptId());
        var next = new Manifest(List.of(legacy(1, CredentialScope.global(), true)));
        adapter.material.clear();

        var ownerPid = new CompletableFuture<Integer>();
        var contenderPid = new CompletableFuture<Integer>();
        var observedCode = new CompletableFuture<String>();
        var finishInventory = new CountDownLatch(1);
        var releaseHistoryLock = new CountDownLatch(1);
        adapter.inventoryProbe = ownerJdbc -> {
            ownerJdbc.update("update synthetic_legacy set cutover_written=true where id=1");
            ownerPid.complete(ownerJdbc.queryForObject("select pg_backend_pid()", Integer.class));
            awaitFixtureLatch(finishInventory);
        };

        try (var pool = Executors.newFixedThreadPool(2)) {
            var restage = pool.submit(() -> command.run(Phase.RESTAGE, next, proof(Phase.RESTAGE), attempt));
            try {
                int blocker = ownerPid.get(10, TimeUnit.SECONDS);
                var historyLocker = pool.submit(() -> {
                    try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                        connection.setAutoCommit(false);
                        try (var result = statement.executeQuery("select pg_backend_pid()")) {
                            result.next();
                            contenderPid.complete(result.getInt(1));
                        }
                        statement.execute("lock table flyway_schema_history in row exclusive mode");
                        try (var query = connection.prepareStatement(
                                "select last_failure_code from credential_adoption_batch where id=?")) {
                            query.setLong(1, attempt);
                            try (var result = query.executeQuery()) {
                                result.next();
                                observedCode.complete(result.getString(1));
                            }
                        }
                        awaitFixtureLatch(releaseHistoryLock);
                        connection.rollback();
                    } catch (Exception failed) {
                        contenderPid.completeExceptionally(failed);
                        observedCode.completeExceptionally(failed);
                        throw failed;
                    }
                    return null;
                });
                int waiting = contenderPid.get(10, TimeUnit.SECONDS);
                await().atMost(Duration.ofSeconds(10)).until(() -> Boolean.TRUE.equals(jdbc.queryForObject(
                        "select ?=any(pg_blocking_pids(?))", Boolean.class, blocker, waiting)));
                finishInventory.countDown();

                String safeCode = restage.get(10, TimeUnit.SECONDS).code();
                String committedCode = observedCode.get(10, TimeUnit.SECONDS);
                assertSoftly(softly -> {
                    softly.assertThat(safeCode).isEqualTo("MATERIAL_MISSING");
                    softly.assertThat(committedCode).as("failure visible to the history waiter").isEqualTo("MATERIAL_MISSING");
                    softly.assertThat(readiness.status(BATCH, CHECKPOINT, false))
                            .isEqualTo(CredentialAdoptionReadiness.Status.UNVERIFIED);
                    softly.assertThat(jdbc.queryForObject("select cutover_written from synthetic_legacy where id=1",
                            Boolean.class)).isFalse();
                    softly.assertThat(count("credential")).isZero();
                });
                releaseHistoryLock.countDown();
                historyLocker.get(10, TimeUnit.SECONDS);
            } finally {
                finishInventory.countDown();
                releaseHistoryLock.countDown();
            }
        }
    }

    private static void awaitFixtureLatch(CountDownLatch latch) {
        try {
            if (!latch.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("fixture timed out");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    @Test
    void wrongAttemptExpiredProofAndForgedManifestCannotInvalidateAnEmptyGate() {
        sourceSchema();
        var previous = run(Phase.STAGE, new Manifest(List.of(legacy(2, CredentialScope.global(), false))));
        assertThat(previous.state()).isEqualTo("STAGED");
        long oldAttempt = Long.parseLong(previous.attemptId());
        jdbc.update("delete from synthetic_legacy where id=2");
        var empty = new Manifest(List.of());
        var initial = command.run(Phase.RESTAGE, empty, proof(Phase.RESTAGE), oldAttempt);
        assertThat(initial.state()).isEqualTo("VERIFIED_EMPTY");
        long attempt = Long.parseLong(initial.attemptId());
        var proposed = new Manifest(List.of(SyntheticAdapter.authorization(1, 7, CredentialScope.global(), true)));
        assertThat(command.run(Phase.RESTAGE, proposed, proof(Phase.RESTAGE), attempt).code())
                .isEqualTo("MANIFEST_MISMATCH");
        assertThat(readiness.status(BATCH, CHECKPOINT, false)).isEqualTo(CredentialAdoptionReadiness.Status.VERIFIED_EMPTY);

        legacy(1, CredentialScope.global(), true);
        adapter.material.clear();
        assertThat(command.run(Phase.RESTAGE, proposed, proof(Phase.RESTAGE), oldAttempt).code())
                .isEqualTo("ADOPTION_ATTEMPT_MISMATCH");
        assertThat(command.run(Phase.RESTAGE, proposed, proof(Phase.RESTAGE), attempt + 1).code())
                .isEqualTo("ADOPTION_ATTEMPT_MISMATCH");
        assertThat(command.run(Phase.RESTAGE, proposed, null, attempt).code()).isEqualTo("MAINTENANCE_REQUIRED");
        var expired = new MaintenanceProof("credential-adoption:expired", Instant.now().minusSeconds(1));
        assertThat(command.run(Phase.RESTAGE, proposed, expired, attempt).code()).isEqualTo("MAINTENANCE_EXPIRED");
        assertThat(command.run(Phase.IMPORT, proposed, proof(Phase.IMPORT), attempt).code()).isEqualTo("PHASE_INVALID");
        jdbc.update("update flyway_schema_history set checksum=checksum+1 where version=?", SEED_VERSION);
        assertThat(command.run(Phase.RESTAGE, proposed, proof(Phase.RESTAGE), attempt).code())
                .isEqualTo("SCHEMA_STAGE_INVALID");
        jdbc.update("update flyway_schema_history set checksum=checksum-1 where version=?", SEED_VERSION);

        assertThat(readiness.status(BATCH, CHECKPOINT, false)).isEqualTo(CredentialAdoptionReadiness.Status.VERIFIED_EMPTY);
        assertThat(jdbc.queryForObject("select count(*) from credential_adoption_batch where last_failed_at is not null",
                Integer.class)).isZero();
        assertThat(count("credential")).isZero();
    }

    @Test
    void indeterminateOwnerInventoryClosesAnEmptyGateUntilATrustworthyEmptyRecheck() {
        sourceSchema();
        var empty = new Manifest(List.of());
        var initial = run(Phase.STAGE, empty);
        assertThat(initial.state()).isEqualTo("VERIFIED_EMPTY");
        long attempt = Long.parseLong(initial.attemptId());
        var proposed = new Manifest(List.of(SyntheticAdapter.authorization(1, 7, CredentialScope.global(), true)));

        adapter.inventoryQueryFails = true;
        assertThat(command.run(Phase.RESTAGE, proposed, proof(Phase.RESTAGE), attempt).code()).isEqualTo("ADOPTION_FAILED");
        assertThat(readiness.status(BATCH, CHECKPOINT, false)).isEqualTo(CredentialAdoptionReadiness.Status.UNVERIFIED);
        adapter.inventoryQueryFails = false;
        assertThat(command.run(Phase.RESTAGE, proposed, proof(Phase.RESTAGE), attempt).code())
                .isEqualTo("MANIFEST_MISMATCH");
        assertThat(readiness.status(BATCH, CHECKPOINT, false)).isEqualTo(CredentialAdoptionReadiness.Status.UNVERIFIED);
        assertThat(run(Phase.STAGE, empty).reentry()).isTrue();
        assertThat(readiness.status(BATCH, CHECKPOINT, false)).isEqualTo(CredentialAdoptionReadiness.Status.VERIFIED_EMPTY);
        assertThat(activeAttempt()).isEqualTo(attempt);

        adapter.inventoryFailure = CredentialConsumerAdoptionCommand.failure("SCHEMA_STAGE_INVALID");
        assertThat(command.run(Phase.RESTAGE, proposed, proof(Phase.RESTAGE), attempt).code())
                .isEqualTo("SCHEMA_STAGE_INVALID");
        assertThat(readiness.status(BATCH, CHECKPOINT, false)).isEqualTo(CredentialAdoptionReadiness.Status.UNVERIFIED);
    }

    @Test
    void providerFactoryDependsOnAnAlreadyCompletedReadinessGate() {
        initializeSchema();
        var runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(CredentialSchemaGuardAutoConfiguration.class))
                .withBean(javax.sql.DataSource.class, () -> dataSource)
                .withUserConfiguration(SyntheticProviderConfiguration.class);
        runner.run(context -> assertThat(context.getStartupFailure()).hasRootCauseMessage("CREDENTIAL_ADOPTION_MISSING"));
        assertThat(run(Phase.STAGE, new Manifest(List.of())).state()).isEqualTo("VERIFIED_EMPTY");
        runner.run(context -> assertThat(context).hasSingleBean(SyntheticProvider.class));
    }

    @Test
    void cliRejectsUnknownAdapterForgedManifestPhaseAndCallerSelectedStage(@TempDir Path directory) throws Exception {
        sourceSchema();
        var grant = legacy(1, CredentialScope.global(), true);
        var manifest = directory.resolve("adoption.json");
        Files.writeString(manifest, CredentialConsumerAdoptionCommand.JSON.writeValueAsString(new Manifest(List.of(grant))));
        var output = new ByteArrayOutputStream();
        var stream = new PrintStream(output, true, StandardCharsets.UTF_8);
        var database = Map.of("SAASFORGE_CREDENTIAL_UPGRADE_JDBC_URL", dataSource.getUrl(),
                "SAASFORGE_CREDENTIAL_UPGRADE_USERNAME", dataSource.getUsername(),
                "SAASFORGE_CREDENTIAL_UPGRADE_PASSWORD", dataSource.getPassword());
        var readOnly = new String[] {"preflight", "--batch", BATCH, "--manifest", manifest.toString()};

        assertThat(CredentialConsumerAdoptionMain.run(readOnly, database::get, stream, List.of())).isEqualTo(2);
        assertThat(output.toString(StandardCharsets.UTF_8)).contains("ADOPTION_ADAPTER_REQUIRED");
        var factory = new CredentialAdoptionSource.Factory() {
            @Override public String batchCode() { return BATCH; }
            @Override public CredentialAdoptionSource create(java.util.function.Function<String, String> environment) { return adapter; }
        };
        output.reset();
        assertThat(CredentialConsumerAdoptionMain.run(readOnly, database::get, stream, List.of(factory))).isZero();
        assertThat(output.toString(StandardCharsets.UTF_8)).contains("provider-1", "\"ready\":true").doesNotContain(VALUE);
        output.reset();
        String forged = "{\"phase\":\"VERIFIED\",\"authorizationProof\":\"" + VALUE + "\",\"authorizations\":[]}";
        Files.writeString(manifest, forged);
        assertThat(CredentialConsumerAdoptionMain.run(readOnly, database::get, stream, List.of(factory))).isEqualTo(2);
        assertThat(output.toString(StandardCharsets.UTF_8)).contains("MANIFEST_INVALID").doesNotContain(VALUE, "VERIFIED");
        output.reset();
        String[] forgedStage = {"stage", "--batch", BATCH, "--manifest", manifest.toString(), "--stage", CHECKPOINT};
        assertThat(CredentialConsumerAdoptionMain.run(forgedStage, database::get, stream, List.of(factory))).isEqualTo(2);
        assertThat(output.toString(StandardCharsets.UTF_8)).contains("ADOPTION_ARGUMENT_INVALID");
        output.reset();
        var brokenFactory = new CredentialAdoptionSource.Factory() {
            @Override public String batchCode() { return BATCH; }
            @Override public CredentialAdoptionSource create(java.util.function.Function<String, String> environment) {
                throw new AssertionError(VALUE);
            }
        };
        assertThat(CredentialConsumerAdoptionMain.run(readOnly, database::get, stream, List.of(brokenFactory))).isEqualTo(2);
        assertThat(output.toString(StandardCharsets.UTF_8)).contains("ADOPTION_FAILED").doesNotContain(VALUE);
        assertThat(count("credential")).isZero();
    }

    @Test
    void restagesAdvancedAndUnchangedSourcesWithoutRewritingVerifiedHistory(@TempDir Path directory) throws Exception {
        sourceSchema();
        var original = legacy(1, CredentialScope.global(), false);
        var unchanged = legacy(2, CredentialScope.global(), false);
        var old = new Manifest(List.of(original, unchanged));
        var initial = run(Phase.STAGE, old);
        assertThat(initial.state()).isEqualTo("STAGED");
        assertThat(run(Phase.IMPORT, old).state()).isEqualTo("IMPORTED");
        assertThat(run(Phase.VERIFY, old).state()).isEqualTo("VERIFIED");
        var previousBindings = jdbc.queryForList("select binding_id from synthetic_legacy order by id", Long.class);
        jdbc.update("""
                insert into credential_binding(id,owner_scope,credential_id,consumer_owner_scope,consumer_type,consumer_id,
                    use_purpose,target_kind,target_identity,authentication_scheme,policy_generation,binding_generation,
                    consumer_policy_revision,security_configuration_digest,fixed_material_version,allowed_scopes,status,
                    version_no,bound_by_type,bound_by_id,bound_at)
                select 9001,owner_scope,credential_id,consumer_owner_scope,'OTHER_CONSUMER',9001,
                    use_purpose,target_kind,target_identity,authentication_scheme,policy_generation,1,
                    consumer_policy_revision,security_configuration_digest,fixed_material_version,allowed_scopes,'ACTIVE',
                    0,'SYS_USER',1,now() from credential_binding where id=?
                """, previousBindings.getFirst());
        jdbc.update("update synthetic_legacy set revision=8 where id=1");
        var next = new Manifest(List.of(SyntheticAdapter.authorization(1, 8, CredentialScope.global(), false), unchanged));
        assertThat(run(Phase.PREFLIGHT, next).attemptId()).isEqualTo(initial.attemptId());
        adapter.retireDeniedResource = 2L;
        assertThat(command.run(Phase.RESTAGE, next, proof(Phase.RESTAGE), Long.valueOf(initial.attemptId())).code())
                .isEqualTo("STAGED_BINDING_RETIRE_DENIED");
        assertThat(jdbc.queryForList("select binding_id from synthetic_legacy order by id", Long.class))
                .isEqualTo(previousBindings);
        assertThat(batchCount()).isOne();
        adapter.retireDeniedResource = null;
        var manifest = directory.resolve("new.json");
        Files.writeString(manifest, CredentialConsumerAdoptionCommand.JSON.writeValueAsString(next));
        var output = new ByteArrayOutputStream();
        var stream = new PrintStream(output, true, StandardCharsets.UTF_8);
        assertThat(adoptionCli(new String[]{"restage", "--batch", BATCH, "--manifest", manifest.toString(), "--supersedes",
                initial.attemptId(), "--execution-reference", "credential-adoption:restage", "--maintenance-expires-at",
                Instant.now().plusSeconds(300).toString()}, stream)).isZero();
        assertThat(readiness.status(BATCH, CHECKPOINT, false).name()).isEqualTo("UNVERIFIED");
        assertThat(jdbc.queryForList("select status from credential_binding where id in (?,?)", String.class,
                previousBindings.getFirst(), previousBindings.getLast())).containsOnly("UNBOUND").hasSize(2);
        assertThat(jdbc.queryForList("select status from credential", String.class)).containsOnly("ACTIVE").hasSize(2);
        assertThat(jdbc.queryForObject("select status from credential_binding where id=9001", String.class))
                .isEqualTo("ACTIVE");
        assertThat(count("synthetic_legacy")).isEqualTo(2);
        assertThat(command.run(Phase.IMPORT, next, proof(Phase.IMPORT), Long.valueOf(initial.attemptId())).code())
                .isEqualTo("ADOPTION_ATTEMPT_MISMATCH");
        assertThat(run(Phase.IMPORT, old).code()).isEqualTo("MANIFEST_MISMATCH");
        assertThat(run(Phase.CUTOVER, next).code()).isEqualTo("PHASE_INVALID");
        String nextAttempt = CredentialConsumerAdoptionCommand.JSON.readTree(output.toString(StandardCharsets.UTF_8))
                .get("attemptId").asText();
        assertThat(run(Phase.PREFLIGHT, next).attemptId()).isEqualTo(nextAttempt);
        output.reset();
        assertThat(adoptionCli(new String[]{"import", "--batch", BATCH, "--manifest", manifest.toString(), "--attempt",
                nextAttempt, "--execution-reference", "credential-adoption:replacement-import", "--maintenance-expires-at",
                Instant.now().plusSeconds(300).toString()}, stream)).isZero();
        assertThat(output.toString(StandardCharsets.UTF_8)).contains("IMPORTED");
        assertThat(run(Phase.VERIFY, next).state()).isEqualTo("VERIFIED");
        assertThat(run(Phase.CUTOVER, next).state()).isEqualTo("CUTOVER");
        assertThat(jdbc.queryForList("select status from credential_import_entry", String.class)).containsOnly("VERIFIED").hasSize(4);
        assertThat(jdbc.queryForList("select state from credential_adoption_batch where batch_code=?", String.class, BATCH))
                .containsExactlyInAnyOrder("VERIFIED", "CUTOVER");
        assertThat(jdbc.queryForObject("select superseded_by_attempt_id from credential_adoption_batch where id=?",
                Long.class, Long.valueOf(initial.attemptId()))).isEqualTo(activeAttempt());
        assertThat(command.run(Phase.RESTAGE, old, proof(Phase.RESTAGE), activeAttempt()).code()).isEqualTo("PHASE_INVALID");
        assertThat(batchCount()).isEqualTo(2);
    }

    @Test
    void rejectsMutationsAfterAnUnrecognizedMigration() {
        sourceSchema();
        var manifest = new Manifest(List.of(legacy(1, CredentialScope.global(), false)));
        assertThat(run(Phase.STAGE, manifest).state()).isEqualTo("STAGED");
        jdbc.update("""
                insert into flyway_schema_history(installed_rank,version,description,type,script,checksum,installed_by,
                    execution_time,success)
                select max(installed_rank)+1,'20990101000000','fixture later','SQL','V20990101000000__fixture_later.sql',
                    42,current_user,1,true from flyway_schema_history
                """);
        assertThat(run(Phase.IMPORT, manifest).code()).isEqualTo("SCHEMA_STAGE_INVALID");
        assertThat(count("credential")).isZero();
    }

    @Test
    void preinstalledStageWithAnInvalidChecksumCannotCreateABatch() {
        sourceSchema();
        jdbc.update("update flyway_schema_history set checksum=checksum+1 where version=?", SEED_VERSION);
        var manifest = new Manifest(List.of(legacy(1, CredentialScope.global(), false)));
        assertThat(run(Phase.STAGE, manifest).code()).isEqualTo("SCHEMA_STAGE_INVALID");
        assertThat(batchCount()).isZero();
    }

    @Test
    void actualFlywayMigrationAndAdoptionCannotCrossTheSameSchemaBoundary() throws Exception {
        sourceSchema();
        var manifest = new Manifest(List.of(legacy(1, CredentialScope.global(), false)));
        assertThat(run(Phase.STAGE, manifest).state()).isEqualTo("STAGED");
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var callback = new Callback() {
            @Override public boolean supports(Event event, Context context) { return event == Event.BEFORE_EACH_MIGRATE; }
            @Override public boolean canHandleInTransaction(Event event, Context context) { return true; }
            @Override public String getCallbackName() { return "fixture-before-later-migration"; }
            @Override
            public void handle(Event event, Context context) {
                entered.countDown();
                try {
                    if (!release.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("fixture timed out");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
            }
        };
        try (var pool = Executors.newSingleThreadExecutor()) {
            var flyway = Flyway.configure().dataSource(dataSource)
                    .locations("classpath:db/migration", "classpath:db/credential-adoption-later").callbacks(callback)
                    .load();
            int pending = flyway.info().pending().length;
            assertThat(pending).isPositive();
            var migration = pool.submit(flyway::migrate);
            try {
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(run(Phase.IMPORT, manifest).code()).isEqualTo("SCHEMA_STAGE_BUSY");
                assertThat(count("credential")).isZero();
            } finally {
                release.countDown();
            }
            assertThat(migration.get(10, TimeUnit.SECONDS).migrationsExecuted).isEqualTo(pending);
            assertThat(flyway.info().current().getVersion().toString()).isEqualTo("20990101000000");
        }
        assertThat(run(Phase.IMPORT, manifest).code()).isEqualTo("SCHEMA_STAGE_INVALID");
    }

    @Test
    void terminatingTheAdvisoryLockSessionRollsBackWritesBeforeAnotherBatchCanProceed() throws Exception {
        var manifest = verified();
        adapter.entered = new CountDownLatch(1);
        adapter.release = new CountDownLatch(1);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var first = pool.submit(() -> run(Phase.CUTOVER, manifest));
            try {
                assertThat(adapter.entered.await(10, TimeUnit.SECONDS)).isTrue();
                long lock = 7294836517003L;
                Integer owner = jdbc.queryForObject("""
                        select pid from pg_locks where locktype='advisory' and granted and objsubid=1
                            and classid::bigint=? and objid::bigint=?
                        """, Integer.class, lock >>> 32, lock & 0xffffffffL);
                assertThat(jdbc.queryForObject("select pg_terminate_backend(?,5000)", Boolean.class, owner)).isTrue();
                var other = new SyntheticAdapter("OTHER_PROVIDER", true);
                var competing = new CredentialConsumerAdoptionCommand(dataSource, other, Map.of(), null,
                        Clock.systemUTC(), new AtomicLong(30000)::incrementAndGet);
                var proof = new MaintenanceProof("credential-adoption:other", Instant.now().plusSeconds(300));
                assertThat(competing.run(Phase.STAGE, new Manifest(List.of()), proof, null).state()).isEqualTo("VERIFIED_EMPTY");
            } finally {
                adapter.release.countDown();
            }
            assertThat(first.get(10, TimeUnit.SECONDS).ready()).isFalse();
            assertThat(jdbc.queryForObject("select cutover_written from synthetic_legacy where id=1", Boolean.class)).isFalse();
            assertThat(readiness.status(BATCH, CHECKPOINT, false).name()).isEqualTo("UNVERIFIED");
        }
    }

    @Test
    void consumerIdTamperingCannotPassCutoverWhenTheNativeLinkStillMatches() {
        var manifest = verified();
        assertThat(jdbc.queryForObject("select target_consumer_id from credential_import_entry", Long.class)).isEqualTo(1L);
        jdbc.update("update credential_binding set consumer_id=900 where consumer_id=1");
        assertThat(run(Phase.CUTOVER, manifest).code()).isEqualTo("TARGET_CHANGED");
        jdbc.update("update credential_binding set consumer_id=1 where consumer_id=900");
        adapter.currentConsumerOverride = 901L;
        assertThat(run(Phase.VERIFY, manifest).code()).isEqualTo("TARGET_CHANGED");
        assertThat(readiness.status(BATCH, CHECKPOINT, false).name()).isEqualTo("UNVERIFIED");
    }

    @Test
    void errorAndUndeclaredCheckedAdapterFailuresAreSanitizedBeforeTransactionDebugLogging() {
        sourceSchema();
        var manifest = new Manifest(List.of(legacy(1, CredentialScope.global(), false)));
        assertThat(run(Phase.STAGE, manifest).state()).isEqualTo("STAGED");
        var logger = (Logger) LoggerFactory.getLogger(TransactionTemplate.class);
        var appender = new ListAppender<ILoggingEvent>();
        var priorLevel = logger.getLevel();
        var priorAdditivity = logger.isAdditive();
        appender.start();
        logger.setLevel(Level.DEBUG);
        logger.setAdditive(false);
        logger.addAppender(appender);
        var failures = new java.util.ArrayList<Boolean>();
        try {
            for (Throwable raw : List.of(new AssertionError(VALUE), new java.io.IOException(VALUE))) {
                adapter.attachmentFailure = raw;
                failures.add(safeFailure(Phase.IMPORT, manifest));
                adapter.inventoryFailure = raw;
                failures.add(safeFailure(Phase.PREFLIGHT, manifest));
                adapter.inventoryFailure = null;
            }
            assertThat(appender.list.stream().anyMatch(event -> event.getThrowableProxy() != null
                    && ThrowableProxyUtil.asString(event.getThrowableProxy()).contains(VALUE)))
                    .as("debug logs contain source material").isFalse();
            assertThat(failures).containsOnly(true).hasSize(4);
        } finally {
            logger.detachAppender(appender);
            logger.setAdditive(priorAdditivity);
            logger.setLevel(priorLevel);
            appender.stop();
        }
        assertThat(count("credential")).isZero();
        assertThat(count("credential_binding")).isZero();
        assertThat(count("credential_import_entry")).isZero();
    }

    private boolean safeFailure(Phase phase, Manifest manifest) {
        try {
            return "ADOPTION_FAILED".equals(run(phase, manifest).code());
        } catch (Throwable raw) {
            return false;
        }
    }

    private int adoptionCli(String[] arguments, PrintStream output) {
        var environment = Map.of("SAASFORGE_CREDENTIAL_UPGRADE_JDBC_URL", dataSource.getUrl(),
                "SAASFORGE_CREDENTIAL_UPGRADE_USERNAME", dataSource.getUsername(),
                "SAASFORGE_CREDENTIAL_UPGRADE_PASSWORD", dataSource.getPassword(),
                "SAASFORGE_CREDENTIAL_UPGRADE_NEW_KEYS", "{\"current\":\"" + KEY + "\"}",
                "SAASFORGE_CREDENTIAL_UPGRADE_NEW_ACTIVE_VERSION", "current");
        var factory = new CredentialAdoptionSource.Factory() {
            @Override public String batchCode() { return BATCH; }
            @Override public CredentialAdoptionSource create(java.util.function.Function<String, String> env) { return adapter; }
        };
        return CredentialConsumerAdoptionMain.run(arguments, environment::get, output, List.of(factory));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class SyntheticProviderConfiguration {
        @Bean
        SyntheticProvider syntheticProvider(CredentialAdoptionReadiness readiness) {
            readiness.requireReady(BATCH, CHECKPOINT, false);
            return new SyntheticProvider();
        }
    }

    record SyntheticProvider() { }

    private Manifest verified() {
        sourceSchema();
        var manifest = new Manifest(List.of(legacy(1, CredentialScope.global(), false)));
        assertThat(run(Phase.STAGE, manifest).state()).isEqualTo("STAGED");
        assertThat(run(Phase.IMPORT, manifest).state()).isEqualTo("IMPORTED");
        assertThat(run(Phase.VERIFY, manifest).state()).isEqualTo("VERIFIED");
        return manifest;
    }

    private void initializeSchema() {
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
    }

    private void sourceSchema() {
        initializeSchema();
        jdbc.execute("""
                create table synthetic_legacy(id bigint primary key, revision bigint not null, app_id bigint,
                    tenant_id bigint, configured boolean not null, active boolean not null default false,
                    binding_id bigint, cutover_written boolean not null default false)
                """);
    }

    private Authorization legacy(long id, CredentialScope scope, boolean configured) {
        jdbc.update("insert into synthetic_legacy(id,revision,app_id,tenant_id,configured) values(?,7,?,?,?)",
                id, scope.appId(), scope.tenantId(), configured);
        adapter.material.put(id, VALUE);
        return SyntheticAdapter.authorization(id, 7, scope, configured);
    }

    private Report run(Phase phase, Manifest manifest) {
        return command.run(phase, manifest, proof(phase), phase.requiresAttempt() ? activeAttempt() : null);
    }

    private static MaintenanceProof proof(Phase phase) {
        return new MaintenanceProof("credential-adoption:" + phase.name().toLowerCase(java.util.Locale.ROOT),
                Instant.now().plusSeconds(300));
    }

    private Long activeAttempt() {
        if (jdbc.queryForObject("select to_regclass('credential_adoption_batch') is not null", Boolean.class) != Boolean.TRUE) {
            return null;
        }
        return jdbc.queryForList("""
                select id from credential_adoption_batch where batch_code=? and superseded_by_attempt_id is null
                """, Long.class, BATCH).stream().findFirst().orElse(null);
    }

    private int batchCount() {
        return jdbc.queryForObject("select count(*) from credential_adoption_batch where batch_code=?", Integer.class, BATCH);
    }

    private int count(String table) {
        return jdbc.queryForObject("select count(*) from " + table, Integer.class);
    }

    private static final class SyntheticAdapter implements CredentialAdoptionSource {
        private final Map<Long, String> material = new ConcurrentHashMap<>();
        private CountDownLatch entered;
        private CountDownLatch release;
        private boolean failAfterBinding;
        private boolean failInventory;
        private boolean inventoryQueryFails;
        private Consumer<JdbcTemplate> inventoryProbe;
        private boolean delayCutover;
        private boolean finishEntered;
        private boolean controlledFile;

        private final String code;
        private final boolean isolatedInventory;
        private Throwable inventoryFailure;
        private Throwable attachmentFailure;
        private Long retireDeniedResource;
        private Long currentConsumerOverride;

        SyntheticAdapter() { this(BATCH, false); }
        SyntheticAdapter(String code, boolean isolatedInventory) {
            this.code = code;
            this.isolatedInventory = isolatedInventory;
        }

        @Override public String batchCode() { return code; }

        @Override public String stageVersion() { return CHECKPOINT; }

        @Override
        public List<InventoryItem> inventory(JdbcTemplate jdbc) {
            if (inventoryProbe != null) inventoryProbe.accept(jdbc);
            if (failInventory) throw new IllegalStateException(VALUE);
            if (inventoryQueryFails) jdbc.queryForObject("select id from synthetic_missing_inventory", Long.class);
            if (inventoryFailure != null) SyntheticAdapter.<RuntimeException>throwUnchecked(inventoryFailure);
            if (isolatedInventory) return List.of();
            if (!installed(jdbc)) return List.of();
            return jdbc.query("select id,revision,app_id,tenant_id,configured from synthetic_legacy order by id",
                    (rs, ignored) -> {
                        long id = rs.getLong("id");
                        Long app = rs.getObject("app_id", Long.class);
                        Long tenant = rs.getObject("tenant_id", Long.class);
                        CredentialScope scope = tenant != null ? new CredentialScope(app, tenant)
                                : app != null ? CredentialScope.app(app) : CredentialScope.global();
                        boolean configured = rs.getBoolean("configured");
                        var grant = authorization(id, rs.getLong("revision"), scope, configured);
                        if (controlledFile) {
                            grant = new Authorization(grant.source(), MaterialOrigin.CONTROLLED_FILE, grant.targetScope(),
                                    grant.binding());
                        }
                        return new InventoryItem(grant, material.containsKey(id));
                    });
        }

        @Override
        public void lockInventory(JdbcTemplate jdbc) {
            if (!isolatedInventory && installed(jdbc)) jdbc.execute("lock table synthetic_legacy in share row exclusive mode nowait");
        }

        @Override
        public boolean quiescent(JdbcTemplate jdbc) {
            return isolatedInventory || !installed(jdbc) || !Boolean.TRUE.equals(jdbc.queryForObject(
                    "select exists(select 1 from synthetic_legacy where active)", Boolean.class));
        }

        @Override
        public CredentialMaterial readMaterial(JdbcTemplate jdbc, Authorization authorization) {
            String value = material.get(id(authorization));
            if (value == null) return null;
            return new CredentialMaterial.ApiKey(value);
        }

        @Override
        public CredentialConsumerRef consumer(JdbcTemplate jdbc, Authorization authorization) {
            return new CredentialConsumerRef("SYNTHETIC_PROVIDER",
                    currentConsumerOverride == null ? id(authorization) : currentConsumerOverride);
        }

        @Override
        public void attachBinding(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            jdbc.update("update synthetic_legacy set binding_id=? where id=?", binding.id(), id(authorization));
            if (failAfterBinding) throw new IllegalStateException(VALUE);
            if (attachmentFailure != null) SyntheticAdapter.<RuntimeException>throwUnchecked(attachmentFailure);
        }

        @Override
        public boolean bindingMatches(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            return binding.id().equals(jdbc.queryForObject("select binding_id from synthetic_legacy where id=?",
                    Long.class, id(authorization)));
        }

        @Override
        public boolean retireStagedBinding(JdbcTemplate jdbc, SourceCoordinate source, CredentialBinding binding) {
            long resource = id(source);
            if (Long.valueOf(resource).equals(retireDeniedResource)) return false;
            return jdbc.update("update synthetic_legacy set binding_id=null where id=? and binding_id=?",
                    resource, binding.id()) == 1;
        }

        @Override
        public void finishCutover(JdbcTemplate jdbc) {
            finishEntered = true;
            jdbc.update("update synthetic_legacy set cutover_written=true");
            if (delayCutover) jdbc.execute("select pg_sleep(4)");
            if (entered != null) {
                entered.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("fixture timed out");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
            }
        }

        @SuppressWarnings("unchecked")
        private static <E extends Throwable> void throwUnchecked(Throwable failure) throws E {
            throw (E) failure;
        }

        private static boolean installed(JdbcTemplate jdbc) {
            return Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass('synthetic_legacy') is not null", Boolean.class));
        }

        private static Authorization authorization(long id, long revision, CredentialScope owner, boolean configured) {
            var source = new SourceCoordinate("SYNTHETIC_PROVIDER", owner, configured ? null : id,
                    configured ? "fixtures" : null, configured ? "provider-" + id : null, Long.toString(revision));
            var policy = new CredentialConsumerPolicy(new CredentialTarget(CredentialTarget.Kind.NATIVE_PROVIDER, SAFE_DIGEST),
                    revision, SAFE_DIGEST);
            return new Authorization(source, configured ? MaterialOrigin.DEPLOYMENT_VARIABLE : MaterialOrigin.ENCRYPTED_RECORD,
                    owner, new BindingPlan(owner, "SYNTHETIC_PROVIDER", "AUTH", policy, CredentialAuthenticationScheme.API_KEY,
                    revision, true));
        }

        private static long id(Authorization authorization) {
            return id(authorization.source());
        }

        private static long id(SourceCoordinate source) {
            return source.resourceId() == null ? Long.parseLong(source.code().substring("provider-".length())) : source.resourceId();
        }
    }
}
