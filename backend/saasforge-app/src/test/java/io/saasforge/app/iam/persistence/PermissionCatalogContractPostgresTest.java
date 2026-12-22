package io.saasforge.app.iam.persistence;

import io.saasforge.app.web.security.ApiEndpointCatalog;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.fileparsing.application.tooldebug.ToolDebugAuthorization;
import io.saasforge.iam.adapter.persistence.mybatis.permission.IamPermissionMapper;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.mybatis.spring.SqlSessionTemplate;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class PermissionCatalogContractPostgresTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void platformDirectoryUsesCurrentPermissionDefinitionsAndMenuAggregates() throws Exception {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:db/migration")
                .load().migrate();
        var jdbc = new JdbcTemplate(source);
        jdbc.update("""
                insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)
                values (760500,1,'WORKFLOW_OPERATOR','Workflow operator','INTERNAL','ACTIVE',now(),now())
                """);
        jdbc.update("""
                insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at)
                select 760501,1,760500,id,'2026-10-12T00:00:00Z'::timestamptz from sys_permission
                where permission_code='workflow:run:*' and metadata_scope='APP' and app_id=1
                """);
        var acceptedGrant = jdbc.queryForMap("select id,tenant_id,role_id,created_at from sys_role_permission where id=760501");
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        assertThat(jdbc.queryForMap("""
                select binding.id,binding.tenant_id,binding.role_id,binding.created_at
                from sys_role_permission binding join sys_permission permission on permission.id=binding.permission_id
                where binding.id=760501 and permission.permission_code='workflow:run:*'
                    and permission.permission_type='MENU' and permission.metadata_scope='APP' and permission.app_id=1
                """)).isEqualTo(acceptedGrant);

        assertThat(jdbc.queryForList("""
                select permission_code from sys_permission
                where permission_code !~ '^[a-z][a-z0-9-]*:[a-z][a-z0-9-]*:([a-z][a-z0-9-]*|\\*)$'
                    or permission_code <> resource_code || ':' || action_code
                    or (action_code='*' and permission_type<>'MENU')
                """, String.class)).isEmpty();
        assertThat(jdbc.queryForList("""
                select permission_code from sys_permission where permission_type='BUTTON'
                """, String.class)).isEmpty();
        for (String resource : List.of("cache:policy", "contract:template", "contract:signing-identity",
                "contract:instance", "metadata:version-route", "workflow:run", "im:conversation")) {
            assertThat(jdbc.queryForObject("""
                    select count(*) from sys_permission where permission_code=? and permission_type='MENU'
                        and metadata_scope='APP' and app_id=1 and tenant_id is null
                    """, Integer.class, resource + ":*")).as(resource).isEqualTo(1);
        }
        assertThat(jdbc.queryForObject("""
                select count(*) from sys_permission where permission_code='metadata:version-route:read'
                    and permission_type='API' and metadata_scope='GLOBAL'
                """, Integer.class)).isEqualTo(1);

        assertThat(jdbc.queryForMap("""
                select permission_type,resource_code,action_code,metadata_scope,app_id,tenant_id,
                       api_key_enabled,api_key_risk_level,created_by_type,created_by_id,created_execution_reference
                from sys_permission where permission_code='file-parsing:request:submit'
                """))
                .containsEntry("permission_type", "API").containsEntry("resource_code", "file-parsing:request")
                .containsEntry("action_code", "submit").containsEntry("metadata_scope", "GLOBAL")
                .containsEntry("app_id", null).containsEntry("tenant_id", null)
                .containsEntry("api_key_enabled", false).containsEntry("api_key_risk_level", "FORBIDDEN")
                .containsEntry("created_by_type", "SYSTEM").containsEntry("created_by_id", null)
                .containsEntry("created_execution_reference", "migration:V20261117102501");

        assertApiCatalogMatchesProductionRoutes(jdbc);

        for (String assignment : List.of("permission_code='invalid:read'", "resource_code='other:resource'",
                "permission_type='BUTTON'", "api_key_enabled=true,api_key_risk_level='LOW'")) {
            assertThatThrownBy(() -> jdbc.update("update sys_permission set " + assignment
                    + ",updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference='fixture:catalog-constraint',"
                    + "updated_at=clock_timestamp(),version_no=version_no+1 where permission_code='cache:policy:*'"))
                    .as(assignment).isInstanceOf(RuntimeException.class);
        }

        PlatformSchemaFixture.seedScope(source, 2L, 2L);
        var mybatis = new Configuration(new Environment("permission-directory", new JdbcTransactionFactory(), source));
        mybatis.setMapUnderscoreToCamelCase(true);
        mybatis.addMapper(IamPermissionMapper.class);
        var mapper = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(mybatis)).getMapper(IamPermissionMapper.class);
        assertThat(mapper.selectBindingCandidates(1L, 1L, 0, 1000, "cache:policy:*"))
                .extracting(row -> row.getAppId()).containsExactly(1L);
        assertThat(mapper.selectBindingCandidates(2L, 2L, 0, 1000, "cache:policy:*")).isEmpty();
        assertThat(mapper.selectBindingCandidates(2L, 2L, 0, 1000, "metadata:version-route:read"))
                .extracting(row -> row.getMetadataScope()).containsExactly("GLOBAL");
        for (String code : List.of(ToolDebugAuthorization.EXECUTE, ToolDebugAuthorization.READ)) {
            assertThat(mapper.selectBindingCandidates(1L, 1L, 0, 1000, code))
                    .extracting(row -> row.getAppId()).containsExactly(1L);
            assertThat(mapper.selectBindingCandidates(2L, 2L, 0, 1000, code)).isEmpty();
        }
    }

    private void assertApiCatalogMatchesProductionRoutes(JdbcTemplate jdbc) throws Exception {
        var endpoints = ApiEndpointCatalog.discover();
        var required = endpoints.stream().map(endpoint -> endpoint.policy().permission())
                .filter(Objects::nonNull).map(RequirePermission::permissionCode).collect(Collectors.toSet());
        var appOnly = Set.of(ToolDebugAuthorization.EXECUTE, ToolDebugAuthorization.READ);
        assertThat(required).hasSizeGreaterThan(200).containsAll(appOnly);
        var global = required.stream().filter(code -> !appOnly.contains(code)).toList();
        assertThat(jdbc.queryForList("""
                select permission_code from sys_permission
                where permission_type='API' and status='ACTIVE' and tenant_id is null
                    and metadata_scope='GLOBAL' and app_id is null
                """, String.class)).containsAll(global).doesNotContainAnyElementsOf(appOnly);
        assertThat(jdbc.queryForList("""
                select permission_code from sys_permission
                where permission_type='API' and status='ACTIVE' and tenant_id is null
                    and metadata_scope='APP' and app_id=(select app_id from sys_app_client
                        where client_code='platform-admin-web')
                    and not api_key_enabled and api_key_risk_level='FORBIDDEN'
                """, String.class)).containsAll(appOnly);

        // Key-only receiver routes must be usable by ordinary callers with exactly the required grant.
        var keyOnly = endpoints.stream()
                .filter(endpoint -> endpoint.policy().authenticationMethods().equals(Set.of(AuthenticationMethod.API_KEY)))
                .map(endpoint -> endpoint.policy().permission().permissionCode()).toList();
        assertThat(keyOnly).isNotEmpty();
        assertThat(jdbc.queryForList("""
                select permission_code from sys_permission
                where permission_type='API' and status='ACTIVE' and tenant_id is null
                    and metadata_scope='GLOBAL' and app_id is null
                    and api_key_enabled and api_key_risk_level <> 'FORBIDDEN'
                """, String.class)).containsAll(keyOnly);
    }
}
