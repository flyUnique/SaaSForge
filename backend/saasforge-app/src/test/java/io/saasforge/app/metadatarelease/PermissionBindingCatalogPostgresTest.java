package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.iam.adapter.persistence.mybatis.permission.IamPermissionMapper;
import io.saasforge.iam.adapter.persistence.mybatis.permission.MybatisIamPermissionBindingCatalog;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class PermissionBindingCatalogPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void serverReadAndWriteActionsHaveRegisteredApiPermissions() {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        var jdbc = new JdbcTemplate(source);
        for (String code : java.util.List.of("contract:template:read", "contract:template:manage",
                "document:template:read", "document:template:manage", "notification:message:read",
                "notification:message:manage", "async-task:job:read",
                "async-task:job:retry", "scheduled-task:schedule:read", "scheduled-task:schedule:write")) {
            assertThat(jdbc.queryForObject("select permission_type from sys_permission where metadata_scope='GLOBAL' "
                    + "and app_id is null and tenant_id is null and permission_code=?", String.class, code))
                    .as(code).isEqualTo("API");
        }
        assertThat(jdbc.queryForObject("select id from sys_permission where permission_code='contract:template:read' "
                + "and metadata_scope='GLOBAL'", Long.class)).isEqualTo(2026080300501L);
    }

    @Test
    void sameCodeScopesAreExactAndVisibleCandidatesNeverIncludeAnotherAppOrTenant() throws Exception {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        PlatformSchemaFixture.seedScope(source, 2, 9);
        var jdbc = new JdbcTemplate(source);
        permission(jdbc, 101, "GLOBAL", null, null, "ACTIVE");
        permission(jdbc, 102, "APP", 1L, null, "ACTIVE"); permission(jdbc, 103, "APP", 2L, null, "ACTIVE");
        permission(jdbc, 104, "TENANT", 1L, 1L, "ACTIVE"); permission(jdbc, 105, "TENANT", 1L, 9L, "ACTIVE");
        permission(jdbc, 106, "TENANT", 2L, 1L, "DISABLED");
        var configuration = new Configuration(new Environment("permission-bindings", new JdbcTransactionFactory(), source));
        configuration.setMapUnderscoreToCamelCase(true); configuration.addMapper(IamPermissionMapper.class);
        var mapper = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(configuration)).getMapper(IamPermissionMapper.class);
        var catalog = new MybatisIamPermissionBindingCatalog(mapper);
        assertThat(catalog.pageVisible(1L, 1L, 0, 20, "fixture:query:read")).extracting(d -> d.id()).containsExactlyInAnyOrder(101L, 102L, 104L);
        assertThat(catalog.pageVisible(1L, 9L, 0, 20, "fixture:query:read")).extracting(d -> d.id()).containsExactlyInAnyOrder(101L, 102L, 105L);
        assertThat(catalog.pageVisible(2L, 1L, 0, 20, "fixture:query:read")).extracting(d -> d.id()).containsExactlyInAnyOrder(101L, 103L);
        assertThat(catalog.findExact(new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), "fixture:query:read")).get().satisfies(d -> assertThat(d.id()).isEqualTo(101));
        assertThat(catalog.findExact(new NativeMetadataOwner(MetadataScope.APP, 1L, null), "fixture:query:read")).get().satisfies(d -> assertThat(d.id()).isEqualTo(102));
        assertThat(catalog.findExact(new NativeMetadataOwner(MetadataScope.TENANT, 1L, 9L), "fixture:query:read")).get().satisfies(d -> assertThat(d.id()).isEqualTo(105));
        assertThat(catalog.findExact(new NativeMetadataOwner(MetadataScope.TENANT, 2L, 9L), "fixture:query:read")).isEmpty();
    }

    private static void permission(JdbcTemplate jdbc, long id, String scope, Long app, Long tenant, String status) {
        jdbc.update("""
                insert into sys_permission (id,metadata_scope,app_id,tenant_id,permission_code,permission_name,
                permission_type,resource_code,action_code,status,api_key_enabled,api_key_risk_level,created_at,updated_at,created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference,version_no)
                values (?,?,?,?,'fixture:query:read','Read','BUTTON','fixture:query','read',?,false,'FORBIDDEN',now(),now(),'SYSTEM',null,'fixture:PermissionBindingCatalogPostgresTest','SYSTEM',null,'fixture:PermissionBindingCatalogPostgresTest',0)
                """, id, scope, app, tenant, status);
    }
}
