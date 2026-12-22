package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.storage.StorageCredentialAdoptionGate;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.assertj.core.api.SoftAssertions;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.command;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StorageCredentialAdoptionPostgresTest {
    private static final String BATCH = "FILE_STORAGE_TARGET";
    private static final String STAGE = "20261110230500";

    @TempDir Path directory;

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void fencesExactHistoricalOwnerAndTargetWithoutChangingOriginalRows(String image) throws Exception {
        try (var database = new PostgreSQLContainer(image)) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var flyway = Flyway.configure().dataSource(source).load();
            int pending = flyway.info().pending().length;
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(pending);
            PlatformSchemaFixture.seedScope(source, 11L, 71L);
            PlatformSchemaFixture.seedScope(source, 12L, 71L);
            var jdbc = new JdbcTemplate(source);
            insertFile(jdbc, 101, 201, 11, "old//raw+%2F.txt", "AVAILABLE", "minio", "old-files");
            insertFile(jdbc, 102, 202, 12, "incoming//receipt.txt", "PENDING_UPLOAD", "tencent-cos", "old-files-12345678");
            insertFile(jdbc, 103, 203, 11, "old/blocked.txt", "BLOCKED", "minio", "old-files");
            insertFile(jdbc, 104, 204, 11, "old/delete.txt", "DELETED", "minio", "old-files");
            jdbc.update("update file_asset set object_deletion_source_app_id=12,deleted_at=updated_at where id=104");
            jdbc.update("""
                    insert into file_binding(id,tenant_id,file_id,biz_type,biz_id,biz_role,visibility,bound_by_type,
                        bound_by_id,bound_at,source_app_id)
                    select 205,tenant_id,id,'ORDER','SHARE','ATTACHMENT','INTERNAL',created_by_type,created_by_id,
                        created_at+interval '1 second',12 from file_asset where id=101
                    """);
            jdbc.update("""
                    insert into data_retention_hold(id,app_id,tenant_id,target_code,resource_id,reason,status,created_by,created_at)
                    values(701,12,71,'file-internal-upload',104,'synthetic Hold','ACTIVE',88,now())
                    """);
            var hold = jdbc.queryForMap("select * from data_retention_hold where id=701");
            var files = jdbc.queryForList("select * from file_asset order by id");
            var bindings = jdbc.queryForList("select * from file_binding order by id");
            var history = jdbc.queryForList("select * from flyway_schema_history order by installed_rank");

            var path = directory.resolve("storage-" + image.substring(9, 11) + ".json");
            String inventory = """
                    {"targets":[
                      {"revisionId":301,"provider":"MINIO","bucket":"old-files","endpoint":"http://localhost:30123",
                        "region":"us-east-1","boundedReadRegion":"local-range","platformTenantId":1,"current":true,
                        "accessKeyEnv":"OLD_MINIO_ID","secretKeyEnv":"OLD_MINIO_SECRET"},
                      {"revisionId":302,"provider":"COS","bucket":"old-files-12345678",
                        "endpoint":"https://old-files-12345678.cos.ap-hongkong.myqcloud.com","region":"ap-hongkong",
                        "platformTenantId":1,"current":false,"materialFile":"COS_MATERIAL_PATH"}],
                      "origins":[
                        {"fileId":101,"tenantId":71,"sourceAppId":11,"bindingId":201,"targetRevisionId":301},
                        {"fileId":102,"tenantId":71,"sourceAppId":12,"bindingId":202,"targetRevisionId":302},
                        {"fileId":103,"tenantId":71,"sourceAppId":11,"bindingId":203,"targetRevisionId":301},
                        {"fileId":104,"tenantId":71,"sourceAppId":11,"bindingId":204,"targetRevisionId":301}]}
                    """;
            var materialFile = directory.resolve("cos-" + image.substring(9, 11) + ".json");
            String originalMaterial = """
                    {"accessKey":"test-cos-access-id","secretKey":"test-cos-secret-key"}
                    """;
            Files.writeString(materialFile, originalMaterial);
            inventory = inventory.replace("COS_MATERIAL_PATH", materialFile.toString());
            Files.writeString(path, inventory);
            var env = Map.of("SAASFORGE_STORAGE_LEGACY_INVENTORY_FILE", path.toString(),
                    "OLD_MINIO_ID", "test-minio-access-id", "OLD_MINIO_SECRET", "test-minio-secret-key");
            var factory = factory();
            var adapter = factory.create(env::get);
            var empty = new Manifest(List.of());
            var command = command(source, adapter);
            var preflight = command.run(Phase.PREFLIGHT, empty, null, null);
            assertThat(preflight.code()).isEqualTo("MANIFEST_MISMATCH");
            assertThat(preflight.inventory()).hasSize(2);
            assertThat(preflight.inventory()).allMatch(CredentialAdoptionSource.InventoryItem::materialAvailable)
                    .extracting(item -> item.authorization().origin())
                    .containsExactlyInAnyOrder(CredentialAdoptionSource.MaterialOrigin.CONTROLLED_FILE,
                            CredentialAdoptionSource.MaterialOrigin.DEPLOYMENT_VARIABLE);
            assertThat(preflight.toString()).doesNotContain("test-minio-secret-key", "test-cos-secret-key", "old//raw");
            assertThat(jdbc.queryForList("select * from flyway_schema_history order by installed_rank")).isEqualTo(history);

            Files.writeString(path, inventory.replace("\"sourceAppId\":11,\"bindingId\":201", "\"sourceAppId\":12,\"bindingId\":205"));
            assertThat(command(source, factory.create(env::get)).run(Phase.PREFLIGHT, empty, null, null).code())
                    .isEqualTo("STORAGE_ORIGIN_UNPROVEN");
            Files.writeString(path, inventory);
            jdbc.update("update file_binding set bound_at=(select created_at from file_asset where id=101) where id=205");
            assertThat(command.run(Phase.PREFLIGHT, empty, null, null).code()).isEqualTo("STORAGE_ORIGIN_AMBIGUOUS");
            jdbc.update("update file_binding set bound_at=bound_at+interval '1 second' where id=205");
            jdbc.update("update file_asset set object_key='old/raw+%2F.txt' where id=103");
            assertThat(command.run(Phase.PREFLIGHT, empty, null, null).code()).isEqualTo("STORAGE_OBJECT_ALIAS");
            jdbc.update("update file_asset set object_key='old/blocked.txt' where id=103");
            Files.writeString(path, inventory.replace("https://old-files-12345678.cos.ap-hongkong.myqcloud.com",
                    "https://generic-property.invalid"));
            assertThat(command(source, factory.create(env::get)).run(Phase.PREFLIGHT, empty, null, null).code())
                    .isEqualTo("STORAGE_LEGACY_TARGET_INVALID");
            Files.writeString(path, inventory);

            var manifest = new Manifest(preflight.inventory().stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
            var staged = FileParseDeliveryAdoptionFixture.restage(command, manifest, proof());
            assertThat(staged.state()).as(staged.code()).isEqualTo("STAGED");
            var attempt = Long.valueOf(staged.attemptId());
            assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).state()).isEqualTo("IMPORTED");
            assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).reentry()).isTrue();
            Files.writeString(materialFile, originalMaterial.replace("test-cos-secret-key", "changed-cos-secret-key"));
            assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).code()).isEqualTo("MATERIAL_CHANGED");
            Files.writeString(materialFile, originalMaterial);
            assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
            assertThat(jdbc.queryForList("""
                    select file_id || ':' || source_app_id || ':' || binding_id || ':' || object_key
                    from file_storage_legacy_pin order by file_id
                    """, String.class)).containsExactly("101:11:201:old//raw+%2F.txt", "102:12:202:incoming//receipt.txt",
                            "103:11:203:old/blocked.txt", "104:11:204:old/delete.txt");
            assertThat(jdbc.queryForList("""
                    select native_object_path from file_storage_legacy_pin where file_id in (101,102) order by file_id
                    """, String.class)).containsExactly("/old-files/old/raw%2B%252F.txt", "/incoming/%2Freceipt.txt");
            assertThat(jdbc.queryForList("""
                    select consumer_id || ':' || authentication_scheme || ':' || fixed_material_version from credential_binding
                    where consumer_type='FILE_STORAGE_TARGET' order by consumer_id
                    """, String.class)).containsExactly("301:AWS_SIGV4:1", "302:TENCENT_ACCESS_KEY:1");
            var gate = new StorageCredentialAdoptionGate(jdbc);
            assertThat(jdbc.queryForList("select id from credential_binding where consumer_type='FILE_STORAGE_TARGET'", Long.class))
                    .hasSize(2).allMatch(gate::staged);
            assertThat(jdbc.queryForObject("select count(*) from file_storage_target_selection", Long.class)).isZero();
            assertThat(jdbc.queryForList("select * from file_asset order by id")).isEqualTo(files);
            assertThat(jdbc.queryForList("select * from file_binding order by id")).isEqualTo(bindings);
            assertThat(jdbc.queryForMap("select * from data_retention_hold where id=701")).isEqualTo(hold);
            assertThat(jdbc.queryForList("select * from flyway_schema_history where version<>? order by installed_rank", STAGE))
                    .isEqualTo(history);
            assertThat(jdbc.queryForObject("select count(*) from file_storage_write_obligation", Long.class)).isZero();

            jdbc.update("update data_retention_hold set reason='changed-after-verify' where id=701");
            assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).code()).isEqualTo("MANIFEST_MISMATCH");
            jdbc.update("update data_retention_hold set reason='synthetic Hold' where id=701");
            jdbc.update("update file_asset set idempotency_key='changed-after-verify' where id=102");
            assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).code()).isEqualTo("MANIFEST_MISMATCH");
            jdbc.update("update file_asset set idempotency_key='request-102' where id=102");
            assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).code()).isEqualTo("STORAGE_OWNER_CUTOVER_REQUIRED");
            assertThat(new CredentialAdoptionReadiness(source).status(BATCH, STAGE, false))
                    .isEqualTo(CredentialAdoptionReadiness.Status.UNVERIFIED);
            var review = new SoftAssertions();
            jdbc.update("update data_retention_hold set reason='approved Hold change' where id=701");
            var drift = command.run(Phase.PREFLIGHT, empty, null, null);
            var replacement = new Manifest(drift.inventory().stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
            var restaged = command.run(Phase.RESTAGE, replacement, proof(), attempt);
            assertThat(restaged.state()).as(restaged.code()).isEqualTo("STAGED");
            var successor = Long.valueOf(restaged.attemptId());
            var secondImport = command.run(Phase.IMPORT, replacement, proof(), successor);
            review.assertThat(secondImport.state()).as(secondImport.code()).isEqualTo("IMPORTED");
            if ("IMPORTED".equals(secondImport.state())) {
                review.assertThat(command.run(Phase.VERIFY, replacement, proof(), successor).state()).isEqualTo("VERIFIED");
                review.assertThat(jdbc.queryForList("select status from credential_binding where consumer_id=301 order by binding_generation",
                        String.class)).containsExactly("UNBOUND", "ACTIVE");
                review.assertThat(jdbc.queryForObject("select count(*) from file_storage_target_revision where id=301", Long.class)).isOne();
                review.assertThat(jdbc.queryForObject("select count(*) from file_storage_legacy_pin where file_id=101", Long.class)).isEqualTo(2);
            }

            Files.writeString(path, inventory.replace("localhost:30123", "localhost:30124"));
            var conflicting = command(source, factory.create(env::get));
            review.assertThat(conflicting.run(Phase.PREFLIGHT, empty, null, null).code()).isEqualTo("STORAGE_LEGACY_TARGET_CONFLICT");
            review.assertThat(conflicting.run(Phase.RESTAGE, empty, proof(), successor).code()).isEqualTo("STORAGE_LEGACY_TARGET_CONFLICT");
            review.assertThat(jdbc.queryForObject("""
                    select id from credential_adoption_batch where batch_code=? and superseded_by_attempt_id is null
                    """, Long.class, BATCH)).isEqualTo(successor);
            Files.writeString(path, inventory);

            jdbc.update("""
                    insert into file_storage_target_revision(id,metadata_scope,provider,bucket,endpoint,region,bounded_read_region,
                        registered_at,registered_tenant_id,registered_by_type,registered_execution_reference)
                    values(901,'GLOBAL','MINIO','managed-files','https://managed-files.test','us-east-1','local-range',
                        now(),1,'SYSTEM','fixture:managed-target')
                    """);
            jdbc.update("""
                    insert into file_storage_write_obligation(id,tenant_id,source_app_id,file_id,binding_id,target_revision_id,
                        object_key,file_code,biz_type,biz_id,biz_role,content_type,size_bytes,checksum_sha256,write_mode,
                        execution_tenant_id,requested_by_type,requested_execution_reference,reserved_at)
                    values(902,71,12,903,904,901,'managed/orphan','FILE-903','ORDER','903','ATTACHMENT','text/plain',3,
                        repeat('a',64),'DIRECT',71,'SYSTEM','fixture:managed-write',now())
                    """);
            var managed = jdbc.queryForMap("select * from file_storage_write_obligation where id=902");
            var mixed = command.run(Phase.PREFLIGHT, empty, null, null);
            review.assertThat(mixed.code()).isEqualTo("STORAGE_MANAGED_INVENTORY_REQUIRES_VERIFICATION");
            review.assertThat(command.run(Phase.RESTAGE, empty, proof(), successor).code())
                    .isEqualTo("STORAGE_MANAGED_INVENTORY_REQUIRES_VERIFICATION");
            review.assertThat(jdbc.queryForObject("""
                    select id from credential_adoption_batch where batch_code=? and superseded_by_attempt_id is null
                    """, Long.class, BATCH)).isEqualTo(successor);
            review.assertThat(jdbc.queryForMap("select * from file_storage_write_obligation where id=902")).isEqualTo(managed);
            review.assertAll();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void stagesOriginalDefaultMinioWithoutABoundedReadRegion(String image) throws Exception {
        try (var database = new PostgreSQLContainer(image)) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var flyway = Flyway.configure().dataSource(source).load();
            int pending = flyway.info().pending().length;
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(pending);
            PlatformSchemaFixture.seedScope(source, 11L, 71L);
            var jdbc = new JdbcTemplate(source);
            insertFile(jdbc, 101, 201, 11, "old/object.txt", "AVAILABLE", "minio", "old-files");
            var file = directory.resolve("default-minio-" + image.substring(9, 11) + ".json");
            var inventory = """
                    {"targets":[{"revisionId":301,"provider":"MINIO","bucket":"old-files","endpoint":"http://localhost:30123",
                        "region":"us-east-1","platformTenantId":1,"current":true,
                        "accessKeyEnv":"OLD_MINIO_ID","secretKeyEnv":"OLD_MINIO_SECRET"}],
                     "origins":[{"fileId":101,"tenantId":71,"sourceAppId":11,"bindingId":201,"targetRevisionId":301}]}
                    """;
            Files.writeString(file, inventory);
            var env = Map.of("SAASFORGE_STORAGE_LEGACY_INVENTORY_FILE", file.toString(),
                    "OLD_MINIO_ID", "test-minio-access-id", "OLD_MINIO_SECRET", "test-minio-secret-key");
            var factory = factory();
            var command = command(source, factory.create(env::get));
            var empty = new Manifest(List.of());
            var preflight = command.run(Phase.PREFLIGHT, empty, null, null);
            assertThat(preflight.code()).isEqualTo("MANIFEST_MISMATCH");
            assertThat(preflight.inventory()).hasSize(1);
            Files.writeString(file, inventory.replace("\"region\":\"us-east-1\"", "\"region\":\"us-east-1\",\"boundedReadRegion\":\" \""));
            var blank = command(source, factory.create(env::get)).run(Phase.PREFLIGHT, empty, null, null);
            assertThat(blank.inventory()).isEqualTo(preflight.inventory());
            var manifest = new Manifest(preflight.inventory().stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
            var staged = FileParseDeliveryAdoptionFixture.restage(command, manifest, proof());
            assertThat(staged.state()).as(staged.code()).isEqualTo("STAGED");
            var attempt = Long.valueOf(staged.attemptId());
            assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).state()).isEqualTo("IMPORTED");
            assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
            assertThat(jdbc.queryForMap("""
                    select endpoint,region,bounded_read_region,legacy_bounded_read_unavailable
                    from file_storage_target_revision where id=301
                    """)).containsEntry("endpoint", "http://localhost:30123").containsEntry("region", "us-east-1")
                    .containsEntry("bounded_read_region", null).containsEntry("legacy_bounded_read_unavailable", true);
            jdbc.update("""
                    insert into file_storage_target_revision(id,metadata_scope,provider,bucket,endpoint,region,bounded_read_region,
                        legacy_bounded_read_unavailable,registered_at,registered_tenant_id,registered_by_type,registered_execution_reference)
                    values(302,'GLOBAL','MINIO','old-files','http://localhost:30123','us-east-1',null,true,
                        now(),1,'SYSTEM','credential-adoption:file-parse-fixture')
                    """);
            assertThatThrownBy(() -> jdbc.update("""
                    insert into file_storage_target_revision(id,metadata_scope,provider,bucket,endpoint,region,
                        registered_at,registered_tenant_id,registered_by_type,registered_execution_reference)
                    values(303,'GLOBAL','MINIO','old-files','http://localhost:30123','us-east-1',
                        now(),1,'SYSTEM','fixture:ordinary-registration')
                    """)).hasMessageContaining("ck_file_storage_target_bounded_read");
            Files.writeString(file, inventory.replace("\"revisionId\":301", "\"revisionId\":302")
                    .replace("\"targetRevisionId\":301", "\"targetRevisionId\":302"));
            assertThat(command(source, factory.create(env::get)).run(Phase.PREFLIGHT, empty, null, null).code())
                    .isEqualTo("STORAGE_LEGACY_TARGET_CONFLICT");
            assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).code()).isEqualTo("STORAGE_OWNER_CUTOVER_REQUIRED");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void freshSchemaRecordsOnlyEmptyStorageInventory(String image) {
        try (var database = new PostgreSQLContainer(image)) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var flyway = Flyway.configure().dataSource(source).load();
            int pending = flyway.info().pending().length;
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(pending);
            var adapter = factory().create(name -> null);
            var preflight = command(source, adapter).run(Phase.PREFLIGHT, new Manifest(List.of()), null, null);
            assertThat(preflight.code()).isNull();
            assertThat(preflight.inventory()).isEmpty();
            assertThat(new CredentialAdoptionReadiness(source).status(BATCH, STAGE, false))
                    .isEqualTo(CredentialAdoptionReadiness.Status.VERIFIED_EMPTY);
            var jdbc = new JdbcTemplate(source);
            assertThat(jdbc.queryForObject("select stage_execution_reference from credential_adoption_batch where batch_code=?",
                    String.class, BATCH)).isEqualTo("credential-adoption:migration:V20261117102501");
            assertThat(jdbc.queryForObject("select count(*) from file_storage_legacy_pin", Long.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from file_storage_legacy_completion", Long.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'", Long.class)).isZero();
        }
    }

    private static CredentialAdoptionSource.Factory factory() {
        return ServiceLoader.load(CredentialAdoptionSource.Factory.class).stream()
                .map(ServiceLoader.Provider::get).filter(factory -> BATCH.equals(factory.batchCode()))
                .findFirst().orElseThrow(() -> new AssertionError("storage owner adoption adapter was not registered"));
    }

    private static void insertFile(JdbcTemplate jdbc, long file, long binding, long app, String objectKey,
            String state, String provider, String bucket) {
        jdbc.update("""
                insert into file_asset(id,tenant_id,file_code,original_filename,content_type,extension,size_bytes,
                    storage_provider,storage_bucket,object_key,upload_mode,upload_expires_at,idempotency_key,status,
                    sensitivity_level,created_by_type,created_by_id,created_at,updated_at)
                values(?,71,?,'synthetic.txt','text/plain','txt',12,?,?,?,case when ?='PENDING_UPLOAD' then 'PRESIGNED' else 'DIRECT' end,
                    case when ?='PENDING_UPLOAD' then now()+interval '30 minutes' end,?,?,'NORMAL','SYS_USER',88,now(),now())
                """, file, "FILE-" + file, provider, bucket, objectKey, state, state, "request-" + file, state);
        jdbc.update("""
                insert into file_binding(id,tenant_id,file_id,biz_type,biz_id,biz_role,visibility,bound_by_type,bound_by_id,
                    bound_at,source_app_id)
                select ?,tenant_id,id,'ORDER',file_code,'ATTACHMENT','INTERNAL',created_by_type,created_by_id,created_at,?
                from file_asset where id=?
                """, binding, app, file);
    }
}
