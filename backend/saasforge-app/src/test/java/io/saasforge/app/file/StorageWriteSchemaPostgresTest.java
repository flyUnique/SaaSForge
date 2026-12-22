package io.saasforge.app.file;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StorageWriteSchemaPostgresTest {
    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void createsIndependentImmutableTargetAndWriteObligationWithoutForeignKeys(String image) {
        try (var database = new PostgreSQLContainer(image)) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            Flyway.configure().dataSource(source).load().migrate();
            var jdbc = new JdbcTemplate(source);
            assertThat(jdbc.queryForList("""
                    select table_name from information_schema.tables where table_schema='public'
                    and table_name in ('file_storage_legacy_completion','file_storage_legacy_pin','file_storage_target_revision',
                        'file_storage_target_selection','file_storage_write_obligation') order by table_name
                    """, String.class)).containsExactly("file_storage_legacy_completion", "file_storage_legacy_pin", "file_storage_target_revision",
                    "file_storage_target_selection", "file_storage_write_obligation");
            assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'", Long.class)).isZero();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void storageSelectionKeepsIndependentMaintenanceRegistrationAndWritePins(String image) {
        try (var database = new PostgreSQLContainer(image)) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var jdbc = new JdbcTemplate(source);
            Flyway.configure().dataSource(source).load().migrate();
            jdbc.update("""
                    insert into file_storage_target_revision(id,metadata_scope,provider,bucket,endpoint,region,bounded_read_region,
                        registered_at,registered_tenant_id,registered_by_type,registered_execution_reference)
                    values(101,'GLOBAL','MINIO','owned-target','https://storage.example.test','native','range',
                        now(),1,'SYSTEM','approved-maintenance:101')
                    """);
            jdbc.update("""
                    insert into file_storage_write_obligation(id,tenant_id,source_app_id,file_id,binding_id,target_revision_id,
                        object_key,file_code,biz_type,biz_id,biz_role,content_type,size_bytes,checksum_sha256,write_mode,
                        execution_tenant_id,requested_by_type,requested_execution_reference,reserved_at)
                    values(102,2,3,103,104,101,'owned/object','FILE103','OWNER','104','SOURCE','text/plain',3,repeat('a',64),'DIRECT',
                        2,'SYSTEM','job:105',now())
                    """);
            assertThat(jdbc.queryForObject("select count(*) from file_storage_target_selection", Long.class)).isZero();
            assertThat(jdbc.queryForMap("""
                    select registered_tenant_id, registered_by_type, registered_source_app_id, registered_execution_reference
                    from file_storage_target_revision where id=101
                    """)).containsEntry("registered_tenant_id", 1L).containsEntry("registered_by_type", "SYSTEM")
                    .containsEntry("registered_source_app_id", null)
                    .containsEntry("registered_execution_reference", "approved-maintenance:101");
            assertThat(jdbc.queryForMap("""
                    select tenant_id, source_app_id, target_revision_id, requested_execution_reference
                    from file_storage_write_obligation where id=102
                    """)).containsEntry("tenant_id", 2L).containsEntry("source_app_id", 3L)
                    .containsEntry("target_revision_id", 101L).containsEntry("requested_execution_reference", "job:105");
            assertThatThrownBy(() -> jdbc.update("update file_storage_target_revision set bucket='another' where id=101"))
                    .hasMessageContaining("storage target revision is immutable");
            assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'", Long.class)).isZero();
        }
    }
}
