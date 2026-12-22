package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.broker.BrokerCredentialSlots;
import io.saasforge.app.credential.jdbc.JdbcCredentialSlots;
import io.saasforge.app.credential.sandbox.CloudFunctionCredentialInventory;
import io.saasforge.app.credential.sandbox.CloudFunctionCredentialSlots;
import io.saasforge.app.credential.sandbox.SandboxControlRoutes;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.crypto.AesGcmCredentialCipher;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.MaintenanceProof;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.command;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NativeCredentialAggregateCutoverPostgresTest {
    private static final String HISTORY = "select to_jsonb(h)::text from flyway_schema_history h order by installed_rank";
    private static final String IMPORTS = """
            select to_jsonb(e)::text from credential_import_entry e where adoption_attempt_id=? order by id
            """;
    private static final String RECEIPT = "select to_jsonb(b)::text from credential_adoption_batch b where id=?";
    private static final String JDBC_VERSIONS = "select to_jsonb(v)::text from exchange_data_source_version v order by id";
    private static final String JDBC_FROZEN = """
            select (to_jsonb(r)-'legacy_import_reference')::text from exchange_data_source_config_revision r
                where id in (701,702,703) order by id
            """;
    private static final String JDBC_QUERY = "select to_jsonb(b)::text from exchange_query_version_binding b order by id";
    private static final String BROKER_REVISIONS = "select to_jsonb(r)::text from messaging_connection_revision r order by id";
    private static final String BROKER_ROOTS = """
            select to_jsonb(c)::text from messaging_connection c union all
            select to_jsonb(b)::text from messaging_binding b union all
            select to_jsonb(s)::text from messaging_subscription s order by 1
            """;
    private static final String JOBS = "select to_jsonb(j)::text from async_job j order by job_id";
    private static final String INSTANCES = "select to_jsonb(i)::text from sandbox_instance i order by id";
    private static final String SANDBOX_OPERATIONS = """
            select (to_jsonb(o)-'control_dispatches'-'first_recovery_effect')::text from sandbox_operation o order by id
            """;

    @TempDir Path directory;

    @ParameterizedTest
    @ValueSource(ints = {16, 18})
    void nativeReceiptsAndOriginalExecutionFactsSurviveSequentialCutovers(int major) throws Exception {
        try (var database = new PostgreSQLContainer("postgres:" + major + "-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            verifyCutovers(source, major);
        }
    }

    @Test
    void kafkaWithOnlyArchivedPinsSupersedesThePreseededEmptyReceipt() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:16-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var jdbc = new JdbcTemplate(source);
            var keyFile = directory.resolve("archive-only-broker-keyring.json");
            var key = new byte[32];
            NativeBrokerCredentialAdoptionPostgresTest.writeKey(keyFile, key);
            var kafka = new KafkaCredentialAdoptionFactory().create(name -> keyFile.toString());
            Flyway.configure().dataSource(source).load().migrate();
            PlatformSchemaFixture.seedScope(source, 11L, 71L);
            KafkaCredentialAdoptionPostgresTest.legacy(jdbc, brokerCipher(key), MetadataOwner.app(11L), 1400L, 1401L, "original-pending");
            seedKafkaPins(jdbc);

            var adoption = command(source, kafka);
            var inventory = adoption.run(Phase.PREFLIGHT, new Manifest(List.of()), null, null).inventory();
            assertThat(inventory).extracting(item -> item.authorization().source().resourceId()).containsExactly(1401L);
            var manifest = new Manifest(inventory.stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
            assertThat(adoption.run(Phase.STAGE, manifest, proof(kafka, Phase.STAGE), null).code()).isEqualTo("MANIFEST_MISMATCH");
            var readiness = new CredentialAdoptionReadiness(source);
            assertThat(readiness.status(kafka.batchCode(), kafka.stageVersion(), false))
                    .isEqualTo(CredentialAdoptionReadiness.Status.VERIFIED_EMPTY);
            var slots = new BrokerCredentialSlots(jdbc);
            assertThatThrownBy(slots::requireCompleteAdoption).hasMessage("MESSAGING_KAFKA_ADOPTION_INCOMPLETE");

            var before = adoption.run(Phase.PREFLIGHT, manifest, null, null);
            assertThat(before.ready()).isTrue();
            var emptyId = Long.valueOf(before.attemptId());
            var staged = adoption.run(Phase.RESTAGE, manifest, proof(kafka, Phase.RESTAGE), emptyId);
            assertThat(staged.state()).as(staged.code()).isEqualTo("STAGED");
            long attempt = Long.parseLong(staged.attemptId());
            assertThat(jdbc.queryForObject("select superseded_by_attempt_id from credential_adoption_batch where id=?",
                    Long.class, emptyId)).isEqualTo(attempt);
            assertState(adoption, kafka, manifest, attempt, Phase.IMPORT, "IMPORTED", 1);
            assertState(adoption, kafka, manifest, attempt, Phase.VERIFY, "VERIFIED", 1);
            assertState(adoption, kafka, manifest, attempt, Phase.CUTOVER, "CUTOVER", 1);
            readiness.requireReady(kafka.batchCode(), kafka.stageVersion(), false);
            slots.requireCompleteAdoption();
        }
    }

    private void verifyCutovers(DriverManagerDataSource source, int major) throws Exception {
        var jdbc = new JdbcTemplate(source);
        assertThat(jdbc.queryForObject("select current_setting('server_version_num')::int / 10000", Integer.class))
                .isEqualTo(major);
        var original = new JdbcCredentialAdoptionFactory();
        var flyway = Flyway.configure().dataSource(source).load();
        int pending = flyway.info().pending().length;
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(pending);
        PlatformSchemaFixture.seedScope(source, 11L, 71L);
        PlatformSchemaFixture.seedScope(source, 12L, 21L);
        PlatformSchemaFixture.seedScope(source, 22L, 72L);
        var priorHistory = rows(jdbc, HISTORY);
        var env = JdbcCredentialAdoptionPostgresTest.seedLegacySources(jdbc, directory);
        seedPublishedQuery(jdbc);
        seedRejectedJdbc(jdbc);
        var versions = rows(jdbc, JDBC_VERSIONS);
        var frozen = rows(jdbc, JDBC_FROZEN);
        var query = rows(jdbc, JDBC_QUERY);
        var jdbcReceipt = adopt(source, () -> original.create(env::get), null,
                () -> env.remove("FIXTURE_JDBC_PASSWORD"),
                () -> env.put("FIXTURE_JDBC_PASSWORD", "fixture-named-secret"),
                () -> env.put("FIXTURE_JDBC_PASSWORD", "fixture-changed-at-cutover"),
                402L, 403L, 502L, 701L, 702L, 703L, 802L);
        assertThat(rows(jdbc, HISTORY)).isEqualTo(priorHistory);
        var rejected = new JdbcCredentialAdoptionFactory.Rejected();
        var rejectedReceipt = adopt(source, () -> rejected.create(env::get), null,
                () -> env.remove("FIXTURE_JDBC_USER"),
                () -> env.put("FIXTURE_JDBC_USER", "legacy-named-reader"),
                () -> env.put("FIXTURE_JDBC_USER", "fixture-changed-at-cutover"), 902L);
        new JdbcCredentialSlots(jdbc).requireCompleteAdoption();
        assertThat(jdbc.queryForList("""
                select concat(s.metadata_scope,':',s.app_id,':',s.tenant_id,':',s.data_source_version_id)
                from exchange_jdbc_credential_revision s
                where s.default_for_version
                """, String.class)).containsExactlyInAnyOrder("APP:11::402", "APP:11::403", "TENANT:12:21:502",
                        "TENANT:12:21:802", "TENANT:12:21:902");

        var keyFile = directory.resolve("broker-keyring.json");
        var key = new byte[32];
        NativeBrokerCredentialAdoptionPostgresTest.writeKey(keyFile, key);
        var wrongKey = key.clone();
        wrongKey[0] = 1;
        var cipher = brokerCipher(key);
        var kafka = new KafkaCredentialAdoptionFactory().create(name -> keyFile.toString());
        KafkaCredentialAdoptionPostgresTest.legacy(jdbc, cipher, MetadataOwner.app(11L), 1100L, 1101L, "first-app");
        KafkaCredentialAdoptionPostgresTest.legacy(jdbc, cipher, MetadataOwner.app(22L), 1200L, 1201L, "second-app");
        KafkaCredentialAdoptionPostgresTest.legacy(jdbc, cipher, MetadataOwner.global(), 1300L, 1301L, "platform");
        KafkaCredentialAdoptionPostgresTest.legacy(jdbc, cipher, MetadataOwner.app(11L), 1400L, 1401L, "original-pending");
        KafkaCredentialAdoptionPostgresTest.legacy(jdbc, cipher, MetadataOwner.app(11L), 1500L, 1501L, "unused-history");
        seedKafkaPins(jdbc);
        var originalKafka = rows(jdbc, BROKER_REVISIONS);
        var originalKafkaRoots = rows(jdbc, BROKER_ROOTS);
        var originalKafkaPins = NativeBrokerCredentialAdoptionPostgresTest.pinnedRows(jdbc);
        var originalKafkaJobs = rows(jdbc, JOBS);
        var kafkaReceipt = adopt(source, () -> kafka, () -> blockSecondBrokerSlot(jdbc),
                () -> Files.delete(keyFile), () -> NativeBrokerCredentialAdoptionPostgresTest.writeKey(keyFile, key),
                () -> NativeBrokerCredentialAdoptionPostgresTest.writeKey(keyFile, wrongKey),
                1101L, 1201L, 1301L, 1401L);
        assertThat(rows(jdbc, BROKER_REVISIONS)).isEqualTo(originalKafka);
        assertThat(rows(jdbc, BROKER_ROOTS)).isEqualTo(originalKafkaRoots);
        assertThat(NativeBrokerCredentialAdoptionPostgresTest.pinnedRows(jdbc)).isEqualTo(originalKafkaPins);
        assertThat(rows(jdbc, JOBS)).isEqualTo(originalKafkaJobs);

        var nativeBrokers = new KafkaCredentialAdoptionFactory.Native().create(name -> keyFile.toString());
        NativeBrokerCredentialAdoptionPostgresTest.seedLegacySources(jdbc, cipher);
        var brokerRevisions = rows(jdbc, BROKER_REVISIONS);
        var brokerRoots = rows(jdbc, BROKER_ROOTS);
        var brokerPins = NativeBrokerCredentialAdoptionPostgresTest.pinnedRows(jdbc);
        var jobs = rows(jdbc, JOBS);
        var nativeReceipt = adopt(source, () -> nativeBrokers, null,
                () -> Files.delete(keyFile), () -> NativeBrokerCredentialAdoptionPostgresTest.writeKey(keyFile, key),
                () -> NativeBrokerCredentialAdoptionPostgresTest.writeKey(keyFile, wrongKey),
                101L, 201L, 201L, 301L, 301L, 501L);
        var brokers = new BrokerCredentialSlots(jdbc);
        brokers.requireCompleteAdoption();
        brokers.requireCompleteNativeAdoption();

        var sandboxEnvironment = new HashMap<>(SandboxControlCredentialAdoptionPostgresTest.seedLegacySources(jdbc, directory));
        seedActiveSandboxInstance(jdbc);
        var originalControlInstances = rows(jdbc, INSTANCES);
        var originalControlOperations = rows(jdbc, SANDBOX_OPERATIONS);
        var sandbox = new SandboxControlCredentialAdoptionFactory().create(sandboxEnvironment::get);
        var sandboxReceipt = adopt(source, () -> sandbox, null, () -> sandboxEnvironment.remove("OPEN_TEST_ONLY"),
                () -> sandboxEnvironment.put("OPEN_TEST_ONLY", "fixture-open-old-only"),
                () -> sandboxEnvironment.put("OPEN_TEST_ONLY", "fixture-changed-at-cutover"), 101L, 102L, 201L);
        new SandboxControlRoutes(jdbc, false).requireComplete();
        assertThat(rows(jdbc, INSTANCES)).isEqualTo(originalControlInstances);
        assertThat(rows(jdbc, SANDBOX_OPERATIONS)).isEqualTo(originalControlOperations);

        var managedFixture = ManagedFunctionCredentialAdoptionPostgresTest.seedLegacySources(jdbc, directory);
        var managedEnv = new HashMap<>(managedFixture.environment());
        var instances = rows(jdbc, INSTANCES);
        var sandboxOperations = rows(jdbc, SANDBOX_OPERATIONS);
        var managed = new ManagedFunctionCredentialAdoptionFactory();
        var managedReceipt = adopt(source, () -> managed.create(new CredentialAdoptionEnvironment(managedEnv)), null, () -> managedEnv.remove("OLD_RUNTIME_ENV"),
                () -> managedEnv.put("OLD_RUNTIME_ENV", "fixture-runtime-bearer"),
                () -> managedEnv.put("OLD_RUNTIME_ENV", "fixture-changed-at-cutover"),
                710L, 711L, 712L, 713L, 714L, 715L, ManagedFunctionCredentialAdoptionFactory.LEGACY_LOCAL_ID);

        var receipts = List.of(jdbcReceipt, rejectedReceipt, kafkaReceipt, nativeReceipt, sandboxReceipt, managedReceipt);
        for (var receipt : receipts) {
            var replay = command(source, receipt.adapter()).run(Phase.CUTOVER, receipt.manifest(),
                    proof(receipt.adapter(), Phase.CUTOVER), receipt.id());
            assertThat(replay.reentry()).as("%s: %s", receipt.adapter().batchCode(), replay.code()).isTrue();
        }

        var current = Flyway.configure().dataSource(source).load();
        current.validate();
        assertThat(current.migrate().migrationsExecuted).isZero();
        assertThat(rows(jdbc, HISTORY)).isEqualTo(priorHistory);
        assertThat(jdbc.queryForObject("""
                select count(*) from pg_constraint where contype='f' and connamespace=current_schema()::regnamespace
                """, Long.class)).isZero();
        for (var receipt : receipts) assertReceipt(source, receipt);
        new JdbcCredentialSlots(jdbc).requireCompleteAdoption();
        brokers.requireCompleteAdoption();
        brokers.requireCompleteNativeAdoption();
        new SandboxControlRoutes(jdbc, false).requireComplete();
        var cloudSlots = new CloudFunctionCredentialSlots(jdbc);
        var cloudInventory = new CloudFunctionCredentialInventory(jdbc);
        cloudSlots.requireComplete(cloudInventory);
        cloudSlots.requireFrozen(cloudInventory);
        for (var target : List.of(managedFixture.old(), managedFixture.secondary(), managedFixture.next())) {
            for (var plane : CloudFunctionCredentialSlots.Plane.values()) {
                assertThat(cloudSlots.find(11L, 701L, "sandbox.runtime", target, plane, false)).isPresent();
                assertThat(cloudSlots.find(22L, 701L, "sandbox.runtime", target, plane, false)).isEmpty();
            }
        }
        assertThat(rows(jdbc, JDBC_VERSIONS)).isEqualTo(versions);
        assertThat(rows(jdbc, JDBC_FROZEN)).isEqualTo(frozen);
        assertThat(jdbc.queryForObject("""
                select count(*) from exchange_data_source_config_revision
                where id in (701,702,703) and legacy_import_reference is not null
                """, Long.class)).isZero();
        assertThat(rows(jdbc, JDBC_QUERY)).isEqualTo(query);
        assertThat(rows(jdbc, BROKER_REVISIONS)).isEqualTo(brokerRevisions);
        assertThat(rows(jdbc, BROKER_ROOTS)).isEqualTo(brokerRoots);
        assertThat(NativeBrokerCredentialAdoptionPostgresTest.pinnedRows(jdbc)).isEqualTo(brokerPins);
        assertThat(rows(jdbc, JOBS)).isEqualTo(jobs);
        assertThat(rows(jdbc, INSTANCES)).isEqualTo(instances);
        assertThat(rows(jdbc, SANDBOX_OPERATIONS)).isEqualTo(sandboxOperations);
        assertThat(jdbc.queryForObject("select count(*) from sandbox_operation where first_recovery_effect is not null", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from credential_use_log", Long.class)).isZero();
    }

    private static Receipt adopt(DriverManagerDataSource source, Supplier<CredentialAdoptionSource> adapters, Runnable failAfterFirstWrite,
            Change removeMaterial, Change restoreMaterial, Change driftMaterial, Long... expectedResources) throws Exception {
        var jdbc = new JdbcTemplate(source);
        var adapter = adapters.get();
        var preflight = command(source, adapter).run(Phase.PREFLIGHT, new Manifest(List.of()), null, null);
        assertThat(preflight.code()).as(adapter.batchCode()).isEqualTo("MANIFEST_MISMATCH");
        assertThat(preflight.inventory()).extracting(item -> item.authorization().source().resourceId())
                .as(adapter.batchCode()).containsExactlyInAnyOrder(expectedResources);
        var manifest = new Manifest(preflight.inventory().stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
        removeMaterial.run();
        assertThat(command(source, adapters.get()).run(Phase.PREFLIGHT, manifest, null, null).code()).as(adapter.batchCode()).isEqualTo("MATERIAL_MISSING");
        restoreMaterial.run();
        assertThat(command(source, adapters.get()).run(Phase.PREFLIGHT, manifest, null, null).ready()).isTrue();

        var adoption = command(source, adapters.get());
        assertThat(adoption.run(Phase.STAGE, new Manifest(List.of()), proof(adapter, Phase.STAGE), null).code())
                .isEqualTo("MANIFEST_MISMATCH");
        var staged = FileParseDeliveryAdoptionFixture.restage(adoption, manifest, proof(adapter, Phase.RESTAGE));
        assertThat(staged.state()).as("%s: %s", adapter.batchCode(), staged.code()).isEqualTo("STAGED");
        var id = Long.valueOf(staged.attemptId());
        var readiness = new CredentialAdoptionReadiness(source);
        assertThat(readiness.status(adapter.batchCode(), adapter.stageVersion(), false))
                .isEqualTo(CredentialAdoptionReadiness.Status.UNVERIFIED);

        assertThat(adoption.run(Phase.IMPORT, manifest, proof(adapter, Phase.IMPORT), id + 1).code())
                .isEqualTo("ADOPTION_ATTEMPT_MISMATCH");
        assertThat(jdbc.queryForList(IMPORTS, String.class, id)).isEmpty();
        var credentials = rows(jdbc, "select id::text from credential order by id");
        if (failAfterFirstWrite != null) {
            failAfterFirstWrite.run();
            try {
                assertThat(adoption.run(Phase.IMPORT, manifest, proof(adapter, Phase.IMPORT), id).code())
                        .isEqualTo("ADOPTION_FAILED");
                assertThat(rows(jdbc, "select id::text from credential order by id")).isEqualTo(credentials);
                assertThat(jdbc.queryForList(IMPORTS, String.class, id)).isEmpty();
                assertThat(jdbc.queryForObject("select count(*) from messaging_broker_credential_revision", Long.class)).isZero();
            } finally {
                jdbc.execute("drop trigger native_aggregate_reject_slot on messaging_broker_credential_revision");
                jdbc.execute("drop function native_aggregate_reject_slot()");
            }
        }
        assertState(adoption, adapter, manifest, id, Phase.IMPORT, "IMPORTED", expectedResources.length);
        var imported = jdbc.queryForList(IMPORTS, String.class, id);
        assertThat(adoption.run(Phase.IMPORT, manifest, proof(adapter, Phase.IMPORT), id).reentry()).isTrue();
        assertThat(jdbc.queryForList(IMPORTS, String.class, id)).isEqualTo(imported);
        assertState(adoption, adapter, manifest, id, Phase.VERIFY, "VERIFIED", expectedResources.length);
        var verified = jdbc.queryForList(IMPORTS, String.class, id);
        driftMaterial.run();
        var denied = command(source, adapters.get()).run(Phase.CUTOVER, manifest, proof(adapter, Phase.CUTOVER), id);
        assertThat(jdbc.queryForList(IMPORTS, String.class, id)).isEqualTo(verified);
        assertThat(jdbc.queryForObject("""
                select state='VERIFIED' and cutover_at is null and last_failure_phase='CUTOVER' and last_failure_code=?
                from credential_adoption_batch where id=?
                """, Boolean.class, denied.code(), id)).isTrue();
        assertThat(readiness.status(adapter.batchCode(), adapter.stageVersion(), false))
                .isEqualTo(CredentialAdoptionReadiness.Status.UNVERIFIED);
        assertThat(denied.code()).as(adapter.batchCode())
                .isIn("MATERIAL_CHANGED", "KAFKA_LEGACY_MATERIAL_UNAVAILABLE", "NATIVE_BROKER_LEGACY_MATERIAL_UNAVAILABLE");
        restoreMaterial.run();
        assertState(adoption, adapter, manifest, id, Phase.CUTOVER, "CUTOVER", expectedResources.length);
        var receipt = new Receipt(adapter, manifest, id, jdbc.queryForObject(RECEIPT, String.class, id),
                jdbc.queryForList(IMPORTS, String.class, id));
        removeMaterial.run();
        assertThat(command(source, adapters.get()).run(Phase.CUTOVER, manifest, proof(adapter, Phase.CUTOVER), id).reentry()).isTrue();
        restoreMaterial.run();
        assertReceipt(source, receipt);
        return receipt;
    }

    private static void assertReceipt(DriverManagerDataSource source, Receipt receipt) {
        var jdbc = new JdbcTemplate(source);
        var adapter = receipt.adapter();
        new CredentialAdoptionReadiness(source).requireReady(adapter.batchCode(), adapter.stageVersion(), false);
        assertThat(jdbc.queryForObject(RECEIPT, String.class, receipt.id())).isEqualTo(receipt.batch());
        assertThat(jdbc.queryForList(IMPORTS, String.class, receipt.id())).isEqualTo(receipt.entries());
        assertThat(jdbc.queryForObject("""
                select count(*) from credential_import_entry e join credential_binding b on b.id=e.target_binding_id
                join credential_adoption_batch a on a.id=e.adoption_attempt_id
                join credential_action action on action.credential_id=e.target_credential_id
                where a.id=? and a.state='CUTOVER' and a.execution_scope='PLATFORM' and a.manifest_sha256=?
                  and e.status='VERIFIED' and e.upgrade_run_reference=a.import_execution_reference
                  and e.verified_execution_reference=a.verify_execution_reference
                  and b.bound_by_type='SYSTEM' and b.bound_by_id is null and b.bound_execution_reference=e.upgrade_run_reference
                  and (b.fixed_material_version=1 or (b.fixed_material_version is null and e.target_consumer_type='HTTP_PROVIDER'))
                  and b.owner_scope=e.target_owner_scope
                  and action.action_type='IMPORT' and action.actor_type='SYSTEM' and action.actor_id is null
                  and action.execution_reference=e.upgrade_run_reference
                  and b.app_id is not distinct from e.target_app_id and b.tenant_id is not distinct from e.target_tenant_id
                """, Long.class, receipt.id(), receipt.manifest().digest())).isEqualTo(receipt.entries().size());
    }

    private static void assertState(CredentialConsumerAdoptionCommand adoption, CredentialAdoptionSource adapter,
            Manifest manifest, long id, Phase phase, String state, int affected) {
        var report = adoption.run(phase, manifest, proof(adapter, phase), id);
        assertThat(report.state()).as("%s %s: %s", adapter.batchCode(), phase, report.code()).isEqualTo(state);
        assertThat(report.affected()).isEqualTo(affected);
    }

    private static MaintenanceProof proof(CredentialAdoptionSource adapter, Phase phase) {
        return new MaintenanceProof("credential-adoption:aggregate/" + adapter.batchCode() + "/" + phase,
                Instant.now().plusSeconds(180));
    }

    private static List<String> rows(JdbcTemplate jdbc, String sql) {
        return jdbc.queryForList(sql, String.class);
    }

    private record Receipt(CredentialAdoptionSource adapter, Manifest manifest, long id, String batch, List<String> entries) { }

    @FunctionalInterface
    private interface Change {
        void run() throws Exception;
    }

    private static void seedPublishedQuery(JdbcTemplate jdbc) {
        jdbc.update("""
                insert into exchange_query(id,query_code,metadata_scope,current_published_version_id,created_at,updated_at,app_id)
                values (904,'published-pinned','APP',null,now(),now(),11)
                """);
        jdbc.update("""
                insert into exchange_query_version(id,query_id,version_no,source,query_sql,data_scope,
                    data_source_id,data_source_version_id,data_source_version_digest,max_rows,query_timeout_seconds,content_digest,
                    status,created_by,last_edited_by,submitted_by,approved_by,created_at,submitted_at,decided_at)
                select 905,904,1,'ONLINE','select 1','PLATFORM',data_source_id,id,content_digest,1,5,repeat('a',64),
                    'PUBLISHED',71,71,72,73,now(),now(),now() from exchange_data_source_version where id=402
                """);
        jdbc.update("""
                insert into exchange_query_version_binding(id,app_id,query_id,query_version_id,data_source_version_id,
                    config_revision_id,binding_digest,bound_by_type,bound_by_id,bound_at)
                values (906,11,904,905,402,701,repeat('b',64),'SYS_USER',73,now())
                """);
        jdbc.update("update exchange_query set current_published_version_id=905 where id=904");
    }

    private static void seedRejectedJdbc(JdbcTemplate jdbc) {
        var timestamp = Instant.parse("2026-11-09T00:00:00Z");
        var rejected = ExchangeDataSourceVersion.draft(902L, 901L, 1, ExchangeConfigSource.ONLINE, "POSTGRESQL",
                CredentialMode.CONFIG_REF, "saasforge.data-exchange.sources.reporting", "{}", "{}",
                TenantIsolationMode.DATABASE_POLICY, 71L, timestamp).submit(72L, timestamp).reject(73L, timestamp);
        JdbcCredentialAdoptionPostgresTest.insertSource(jdbc, MetadataOwner.tenant(12L, 21L), 901L, null);
        JdbcCredentialAdoptionPostgresTest.insertVersion(jdbc, rejected);
    }

    private static void seedKafkaPins(JdbcTemplate jdbc) {
        jdbc.update("update messaging_connection set status='ARCHIVED' where id in (1400,1500)");
        jdbc.update("""
                insert into messaging_binding(id,scope,app_id,channel_code,default_target,code,name,status,
                    active_revision_id,latest_revision_no,version_no,created_by,created_at,updated_by,updated_at)
                values (1601,'APP',11,'async-job',false,'kafka-original','Kafka original','ARCHIVED',null,1,1,71,now(),71,now())
                """);
        jdbc.update("""
                insert into messaging_binding_revision(id,scope,app_id,revision_no,changed_by,created_at,binding_id,
                    connection_scope,connection_app_id,connection_id,connection_revision_id,broker_type,destination_payload,publish_mode)
                values (1602,'APP',11,1,71,now(),1601,'APP',11,1400,1401,'KAFKA',
                    '{"topic":"original-pending"}','RELIABLE_OUTBOX')
                """);
        jdbc.update("""
                insert into async_job(job_id,tenant_id,source_app_id,execution_scope,job_type,biz_type,biz_id,trigger_mode,status,payload,
                    max_attempts,next_run_at,created_at,updated_at,requested_by_type,requested_by_id)
                values (1603,71,11,'APP','native-fixture','connection','1400','MQ','WAITING_RETRY','{}',1,now(),now(),now(),'SYSTEM',null)
                """);
        jdbc.update("""
                insert into messaging_async_job_target(id,job_id,execution_scope,tenant_id,source_app_id,binding_scope,binding_app_id,
                    binding_revision_id,connection_id,connection_revision_id,trace_id,accepted_at)
                values (1604,1603,'APP',71,11,'APP',11,1602,1400,1401,'original-kafka-job',now())
                """);
        jdbc.update("""
                insert into messaging_outbox_message(outbox_id,tenant_id,source_app_id,message_id,message_key,channel_code,broker_type,
                    status,max_attempts,next_run_at,created_at,updated_at,execution_scope,connection_id,connection_revision_id,
                    binding_revision_id,binding_scope,binding_app_id)
                values (1605,71,11,'original-kafka-message','kafka-pending','async-job','KAFKA','PENDING',3,now(),now(),now(),
                    'APP',1400,1401,1602,'APP',11)
                """);
    }

    private static AesGcmMessagingCredentialCipher brokerCipher(byte[] key) {
        return new AesGcmMessagingCredentialCipher(new AesGcmCredentialCipher(Map.of("legacy", key), "legacy", new SecureRandom()));
    }

    private static void seedActiveSandboxInstance(JdbcTemplate jdbc) {
        jdbc.update("""
                insert into sandbox_instance(id,tenant_id,source_app_id,owner_type,owner_ref,template_code,template_version,
                    template_digest,profile_code,profile_version,profile_digest,provider_code,protocol_version,provider_route_digest,
                    provider_route_snapshot,provider_session_version,status,fencing_token,expires_at,created_at,updated_at,version_no)
                select 302,71,11,'TEST','legacy-active','template',1,template_digest,'profile',1,template_digest,provider_code,
                    protocol_version,route_digest,route_snapshot || '{"executionPolicy":{"networkAllowed":false,"backgroundProcessAllowed":false}}'::jsonb,
                    0,'RUNNING',3,now()+interval '1 hour',now(),now(),0 from sandbox_provider_route where id=101
                """);
    }

    private static void blockSecondBrokerSlot(JdbcTemplate jdbc) {
        jdbc.execute("""
                create function native_aggregate_reject_slot() returns trigger language plpgsql as $$
                begin
                    if exists(select 1 from messaging_broker_credential_revision where broker_type='KAFKA') then
                        raise exception 'fixture rejects the second Kafka link';
                    end if;
                    return new;
                end;
                $$
                """);
        jdbc.execute("""
                create trigger native_aggregate_reject_slot before insert on messaging_broker_credential_revision
                for each row execute function native_aggregate_reject_slot()
                """);
    }
}
