package io.saasforge.app.metadatarelease;

import io.saasforge.testsupport.PlatformSchemaFixture;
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
class TypedReleaseSchemaPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private DriverManagerDataSource source;
    private JdbcTemplate jdbc;

    @BeforeEach
    void initialize() throws Exception {
        source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        jdbc = new JdbcTemplate(source);
        jdbc.execute("drop schema public cascade"); jdbc.execute("create schema public");
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        PlatformSchemaFixture.seedScope(source, 2, 9);
        seedBundle(1, 11); seedBundle(2, 12);
        jdbc.update("""
                insert into metadata_release_installation (id,app_id,bundle_id,binding_set_digest,request_key,
                content_digest,state,plan_revision,requested_by_type,requested_by_id,created_at,updated_at,version_no)
                values (21,1,11,repeat('a',64),'typed',repeat('b',64),'BINDING_REQUIRED',1,'SYS_USER',1,now(),now(),0)
                """);
    }

    @Test
    void currentBindingContractRequiresRealMaintenanceActors() {
        assertThat(jdbc.queryForList("""
                select column_name from information_schema.columns where table_name='metadata_environment_binding_revision'
                """, String.class)).contains("value_json", "target_config_revision", "target_evidence_digest")
                .doesNotContain("target_resource_version_id", "config_revision_id");
        assertThatThrownBy(() -> insertBinding(31, "SYS_USER", null, null)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> insertBinding(31, "SYSTEM", 0L, "test")).isInstanceOf(RuntimeException.class);
        insertBinding(31, "SYS_USER", 1L, null);
        assertThat(jdbc.queryForObject("select created_by_id from metadata_environment_binding where id=31", Long.class)).isEqualTo(1);
    }

    @Test
    void typedRevisionCannotStoreMissingKindOrSecretFields() {
        insertBinding(31, "SYS_USER", 1L, null);
        assertThatThrownBy(() -> insertRevision("{}")) .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> insertRevision("{\"kind\":\"TENANT\",\"tenantId\":\"9\",\"password\":\"forbidden\"}"))
                .isInstanceOf(RuntimeException.class);
        insertRevision("{\"kind\":\"TENANT\",\"tenantId\":\"9\"}");
    }

    @Test
    void sameCodeInDifferentAppsAndTenantsRemainsDistinctWhileIncompleteAndDuplicateOwnersFail() {
        insertArtifact(41, 1, 11, "TENANT", "saasforge", "tenant-a");
        insertArtifact(42, 1, 11, "TENANT", "saasforge", "tenant-b");
        insertArtifact(43, 2, 12, "TENANT", "app-2", "tenant-a");
        insertArtifact(44, 1, 11, "GLOBAL", null, null);
        assertThatThrownBy(() -> insertArtifact(45, 1, 11, "TENANT", "saasforge", null)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> insertArtifact(45, 1, 11, "APP", "saasforge", "tenant-a")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> insertArtifact(45, 1, 11, "GLOBAL", "saasforge", null)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> insertArtifact(45, 1, 11, "TENANT", "saasforge", "tenant-a")).isInstanceOf(RuntimeException.class);
    }

    @Test
    void typedValuesRejectWrongScalarTypesAndLongOverflow() {
        insertBinding(31, "SYS_USER", 1L, null);
        for (String invalid : java.util.List.of(
                "{\"kind\":\"TENANT\",\"tenantId\":\"9999999999999999999\"}",
                "{\"kind\":\"MCP_RESOURCE\",\"connectionId\":17,\"discoveryRevision\":\"2\",\"memberCode\":\"file://a\",\"schemaDigest\":\"" + "a".repeat(64) + "\"}",
                "{\"kind\":\"BUSINESS_REFERENCE\",\"namespace\":{},\"key\":null,\"schemaDigest\":\"invalid\"}",
                "{\"kind\":\"MODEL_PROFILE\",\"owner\":{\"scope\":\"GLOBAL\",\"appId\":null,\"tenantId\":null},\"code\":42,\"version\":{}}"))
            assertThatThrownBy(() -> insertRevision(invalid)).isInstanceOf(RuntimeException.class);
    }

    @Test
    void completeMaximumLengthUnicodeIdentityPersistsWithoutOversizedBtreeKeys() {
        String value = "汉".repeat(256);
        jdbc.update("""
                insert into metadata_release_artifact (id,app_id,bundle_id,resource_type,metadata_scope,source_app_code,
                source_tenant_code,resource_code,origin_domain,source_version,portable_digest,schema_version,payload_json,created_at)
                values (49,1,11,?,'TENANT',?,?,?,?,?,repeat('f',64),1,'{}',now())
                """, "A".repeat(128), value, value, value, value, value);
        assertThat(jdbc.queryForObject("select length(resource_code) from metadata_release_artifact where id=49", Integer.class)).isEqualTo(256);
    }

    private void seedBundle(long app, long id) {
        jdbc.update("""
                insert into metadata_release_bundle (id,app_id,schema_version,origin_bundle_key,bundle_digest,
                root_count,artifact_count,payload_json,source_actor_type,source_actor_id,created_at)
                values (?,?,2,?,repeat('c',64),1,1,'{}','SYS_USER',1,now())
                """, id, app, "typed-" + app);
    }

    private void insertBinding(long id, String type, Long actor, String execution) {
        jdbc.update("""
                insert into metadata_environment_binding (id,app_id,installation_id,logical_key,version_no,
                created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,
                updated_execution_reference,created_at,updated_at) values (?,1,21,'tenant:source',0,?,?,?,?,?,?,now(),now())
                """, id, type, actor, execution, type, actor, execution);
    }

    private void insertRevision(String value) {
        jdbc.update("""
                insert into metadata_environment_binding_revision (id,app_id,binding_id,revision_no,value_json,
                target_config_revision,target_evidence_digest,binding_digest,created_by_type,created_by_id,created_at)
                values (51,1,31,1,cast(? as jsonb),'grant:1',repeat('d',64),repeat('e',64),'SYS_USER',1,now())
                """, value);
    }

    private void insertArtifact(long id, long app, long bundle, String scope, String appCode, String tenantCode) {
        jdbc.update("""
                insert into metadata_release_artifact (id,app_id,bundle_id,resource_type,metadata_scope,source_app_code,
                source_tenant_code,resource_code,origin_domain,source_version,portable_digest,schema_version,payload_json,created_at)
                values (?,?,?,'AI_PROMPT',?,?,?,'same','source','1',repeat('f',64),1,'{}',now())
                """, id, app, bundle, scope, appCode, tenantCode);
    }
}
