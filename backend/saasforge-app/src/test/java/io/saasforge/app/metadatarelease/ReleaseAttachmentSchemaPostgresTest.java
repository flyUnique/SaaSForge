package io.saasforge.app.metadatarelease;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class ReleaseAttachmentSchemaPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private JdbcTemplate jdbc;
    private static final String DESCRIPTOR = """
            {"logicalKey":"source","purpose":"SOURCE_DOCUMENT","filename":"test.pdf","contentType":"application/pdf",
            "sizeBytes":"4","checksumSha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}
            """;

    @BeforeEach
    void initialize() {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        jdbc = new JdbcTemplate(source);
        jdbc.execute("drop schema public cascade"); jdbc.execute("create schema public");
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        jdbc.update("insert into metadata_release_bundle(id,app_id,schema_version,origin_bundle_key,bundle_digest,root_count,artifact_count,payload_json,source_actor_type,source_actor_id,created_at) values(11,1,2,'attachment',repeat('a',64),1,1,'{}','SYS_USER',1,now())");
        jdbc.update("""
                insert into metadata_release_artifact(id,app_id,bundle_id,resource_type,metadata_scope,source_app_code,
                resource_code,origin_domain,source_version,portable_digest,schema_version,payload_json,attachments_json,created_at)
                values(41,1,11,'DOCUMENT_TEMPLATE','APP','saasforge','doc','source','1',repeat('b',64),1,'{}',cast(? as jsonb),now())
                """, "[" + DESCRIPTOR + "]");
        jdbc.update("""
                insert into metadata_release_installation(id,app_id,bundle_id,operation_tenant_id,binding_set_digest,request_key,content_digest,
                state,plan_revision,requested_by_type,requested_by_id,created_at,updated_at,version_no)
                values(21,1,11,1,repeat('a',64),'attachment',repeat('a',64),'RECEIVED',0,'SYS_USER',1,now(),now(),0)
                """);
    }

    @Test
    void descriptorsRejectSourceIdsUrlsUnknownFieldsWrongScalarsAndDuplicates() {
        assertThat(jdbc.queryForObject("select metadata_release_attachments_valid(cast(? as jsonb))", Boolean.class, "[" + DESCRIPTOR + "]")).isTrue();
        for (String invalid : java.util.List.of(DESCRIPTOR.replace("\"sizeBytes\":\"4\"", "\"sizeBytes\":4"),
                DESCRIPTOR.replace("\"source\"", "\"../source\""), DESCRIPTOR.replace("\"4\"", "\"134217729\""),
                DESCRIPTOR.replace("\"test.pdf\"", "\"../test.pdf\""), DESCRIPTOR.replace("\"contentType\":", "\"downloadUrl\":\"https://source/private\",\"contentType\":"))) {
            assertThat(jdbc.queryForObject("select metadata_release_attachments_valid(cast(? as jsonb))", Boolean.class, "[" + invalid + "]")).isFalse();
        }
        assertThat(jdbc.queryForObject("select metadata_release_attachments_valid(cast(? as jsonb))", Boolean.class, "[" + DESCRIPTOR + "," + DESCRIPTOR + "]")).isFalse();
    }

    @Test
    void technicalTransferRequiresOriginalReceiverScopeAndNullSystemExecutorId() {
        reserve(31, "TENANT", 1L, 1L, 1L, null);
        assertThat(jdbc.queryForObject("select executor_id from metadata_release_attachment where id=31", Long.class)).isNull();
        assertThatThrownBy(() -> reserve(32, "TENANT", 1L, 1L, 1L, 0L)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> reserve(32, "TENANT", 2L, 1L, 1L, null)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> reserve(32, "TENANT", 1L, 2L, 1L, null)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> reserve(32, "GLOBAL", null, null, 1L, null)).isInstanceOf(RuntimeException.class);
    }

    @Test
    void exactOwnerIdentityHasNoNullGlobalDuplicateOrInventedNativeAvailableReference() {
        reserve(31, "TENANT", 1L, 1L, 1L, null);
        assertThatThrownBy(() -> reserve(32, "TENANT", 1L, 1L, 1L, null)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> jdbc.update("update metadata_release_attachment set state='AVAILABLE' where id=31")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> jdbc.update("update metadata_release_attachment set descriptor_json=cast(? as jsonb) where id=31", DESCRIPTOR.replace("source", "other"))).isInstanceOf(RuntimeException.class);
    }

    private void reserve(long id, String scope, Long app, Long owner, Long storage, Long executorId) {
        jdbc.update("""
                insert into metadata_release_attachment(id,app_id,installation_id,operation_tenant_id,bundle_id,artifact_id,artifact_digest,source_metadata_scope,logical_key,purpose,
                owner_scope,owner_app_id,owner_tenant_id,storage_tenant_id,descriptor_json,state,version_no,requested_by_type,requested_by_id,
                executor_type,executor_id,execution_reference,created_at,updated_at)
                values(?,1,21,1,11,41,repeat('b',64),'APP','source','RECEIVED',?,?,?,?,cast(? as jsonb),'RESERVED',0,'SYS_USER',1,'SYSTEM',?,'metadata-attachment:'||?,now(),now())
                """, id, scope, app, owner, storage, DESCRIPTOR, executorId, id);
    }
}
