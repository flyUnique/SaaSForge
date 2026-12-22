package io.saasforge.app.iam.persistence;

import io.saasforge.testsupport.PlatformSchemaFixture;
import io.saasforge.iam.adapter.persistence.mybatis.permission.IamPermissionMapper;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class IamPermissionAuditPostgresTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void initializationRecordsItsActualSystemExecutionWithoutInventingHistoricalMaintainers() {
        var jdbc = schema();
        assertAuditSchema(jdbc);
        var baseline = jdbc.queryForMap("""
                select created_by_type,created_by_id,created_execution_reference,
                       updated_by_type,updated_by_id,updated_execution_reference
                from sys_permission where metadata_scope='GLOBAL' and permission_code='document:template:manage'
                """);
        assertThat(baseline).containsEntry("created_by_type", "SYSTEM").containsEntry("created_by_id", null)
                .containsEntry("updated_by_type", "SYSTEM").containsEntry("updated_by_id", null);
        assertThat(baseline.get("created_execution_reference").toString()).startsWith("migration:")
                .isEqualTo(baseline.get("updated_execution_reference"));
        assertThat(jdbc.queryForObject("select count(*) from sys_permission", Integer.class)).isEqualTo(384);
        assertThat(jdbc.queryForList("""
                select permission_code from sys_permission p
                where p.resource_code = 'agent:skill' and p.permission_type = 'API'
                  and p.metadata_scope = 'GLOBAL' and p.app_id is null and p.tenant_id is null
                  and p.created_execution_reference = 'migration:V20261212182358'
                  and p.status = 'ACTIVE' and not p.api_key_enabled and p.api_key_risk_level = 'FORBIDDEN'
                  and not exists (select 1 from sys_role_permission rp where rp.permission_id = p.id)
                """, String.class)).containsExactlyInAnyOrder("agent:skill:security-retire", "agent:skill:delete");
        assertThat(jdbc.queryForList("""
                select permission_code from sys_permission p
                where p.created_execution_reference = 'migration:V20261212212337'
                  and p.permission_type = 'API' and p.metadata_scope = 'GLOBAL'
                  and p.app_id is null and p.tenant_id is null and p.status = 'ACTIVE'
                  and not p.api_key_enabled and p.api_key_risk_level = 'FORBIDDEN'
                  and not exists (select 1 from sys_role_permission rp where rp.permission_id = p.id)
                """, String.class)).containsExactlyInAnyOrder(
                "agent:definition:security-retire", "agent:capability:security-retire", "agent:definition:delete",
                "agent:capability:delete", "agent:definition:unbind", "agent:mcp:delete");
        assertThat(jdbc.queryForList("""
                select permission_code from sys_permission p
                where p.created_execution_reference = 'migration:V20261212193800'
                  and p.permission_type = 'API' and p.metadata_scope = 'GLOBAL'
                  and p.app_id is null and p.tenant_id is null and p.status = 'ACTIVE'
                  and not p.api_key_enabled and p.api_key_risk_level = 'FORBIDDEN'
                  and not exists (select 1 from sys_role_permission rp where rp.permission_id = p.id)
                """, String.class)).containsExactlyInAnyOrder(
                "agent:definition:enable", "agent:definition:disable", "agent:skill:enable", "agent:skill:disable",
                "agent:capability:enable", "agent:capability:disable", "agent:mcp:enable", "agent:mcp:disable");
        assertThat(jdbc.queryForObject("""
                select count(*) from sys_permission
                where version_no <> 0
                    or created_by_type is distinct from 'SYSTEM' or created_by_id is not null
                    or updated_by_type is distinct from 'SYSTEM' or updated_by_id is not null
                    or created_execution_reference is distinct from
                        case when permission_code in ('agent:skill:security-retire', 'agent:skill:delete')
                            then 'migration:V20261212182358'
                            when resource_code in ('agent:definition','agent:skill','agent:capability','agent:mcp')
                                and action_code in ('enable','disable') then 'migration:V20261212193800'
                            when permission_code in ('agent:definition:security-retire', 'agent:capability:security-retire',
                                    'agent:definition:delete', 'agent:capability:delete', 'agent:definition:unbind', 'agent:mcp:delete')
                                then 'migration:V20261212212337'
                            else 'migration:V20261117102501' end
                    or updated_execution_reference is distinct from created_execution_reference
                    or updated_at is distinct from created_at
                """, Integer.class)).isZero();
        assertThat(jdbc.queryForList("""
                select permission_code from sys_permission where resource_code='http-client:profile'
                    and created_by_type='SYSTEM' and created_by_id is null
                    and created_execution_reference='migration:V20261117102501'
                    and updated_by_type='SYSTEM' and updated_by_id is null
                    and updated_execution_reference='migration:V20261117102501'
                    and version_no=0 and updated_at=created_at
                """, String.class)).containsExactlyInAnyOrder("http-client:profile:read", "http-client:profile:write",
                "http-client:profile:private-network", "http-client:profile:*");
        assertThat(jdbc.queryForList("""
                select permission_code from sys_permission where resource_code='iam:identity-sync'
                """, String.class)).containsExactlyInAnyOrder("iam:identity-sync:read", "iam:identity-sync:run",
                "iam:identity-sync:bind", "iam:identity-sync:unbind", "iam:identity-sync:*");
        assertThat(jdbc.queryForList("""
                select permission_code from sys_permission where resource_code='ai:model'
                    and created_by_type='SYSTEM' and created_by_id is null
                    and updated_by_type='SYSTEM' and updated_by_id is null
                    and updated_execution_reference=created_execution_reference and version_no=0
                """, String.class)).containsExactlyInAnyOrder("ai:model:read", "ai:model:write", "ai:model:disable", "ai:model:*");
        assertThat(jdbc.queryForList("""
                select permission_code from sys_permission where permission_code like 'metadata:version-route:%' and permission_type='API'
                """, String.class)).containsExactlyInAnyOrder(
                "metadata:version-route:read", "metadata:version-route:write", "metadata:version-route:activate",
                "metadata:version-route:pause", "metadata:version-route:rollback");
        assertThat(jdbc.queryForObject("select count(*) from sys_permission where permission_code like 'metadata-release:rollout:%'", Integer.class)).isZero();
    }

    @Test
    void permissionActorConstraintsAndCreationGuardRejectFalseFacts() {
        var jdbc = schema();
        assertAuditSchema(jdbc);
        insert(jdbc, 760101L, 1L, 1101L);
        for (String assignment : List.of("updated_by_type='CUSTOMER'", "updated_by_id=0", "updated_by_id=null",
                "updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference=null",
                "updated_execution_reference='job:spoofed-user-source'",
                "updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference=' '",
                "updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference=' job:72'",
                "updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference=E'job:\\n72'")) {
            assertThatThrownBy(() -> jdbc.update("update sys_permission set " + assignment
                    + ",permission_name='Invalid audit attempt',version_no=version_no+1 where id=760101")).as(assignment).isInstanceOf(RuntimeException.class);
        }
        assertThatThrownBy(() -> jdbc.update("update sys_permission set created_by_id=1102,version_no=version_no+1 where id=760101"))
                .isInstanceOf(RuntimeException.class);
        jdbc.update("""
                update sys_permission set permission_name='Maintained by migration',updated_by_type='SYSTEM',
                    updated_by_id=null,updated_execution_reference='migration:fixture:permission-maintenance',updated_at=now(),version_no=version_no+1 where id=760101
                """);
        assertThat(jdbc.queryForMap("select created_by_id,updated_by_type,updated_by_id,version_no from sys_permission where id=760101"))
                .containsEntry("created_by_id", 1101L).containsEntry("updated_by_type", "SYSTEM")
                .containsEntry("updated_by_id", null).containsEntry("version_no", 1L);
    }

    @Test
    void sameCodeInTwoAppsKeepsIndependentMaintenanceAndCas() throws Exception {
        var jdbc = schema();
        assertAuditSchema(jdbc);
        var source = (DriverManagerDataSource) jdbc.getDataSource();
        PlatformSchemaFixture.seedScope(source, 2, 9);
        insert(jdbc, 760201L, 1L, 1101L);
        insert(jdbc, 760202L, 2L, 1102L);
        var configuration = new Configuration(new Environment("permission-audit", new JdbcTransactionFactory(), source));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(IamPermissionMapper.class);
        var mapper = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(configuration)).getMapper(IamPermissionMapper.class);
        var row = mapper.selectExactBindingDefinition("TENANT", 1L, 1L, "fixture:permission:read");
        row.setPermissionName("Changed"); row.setUpdatedById(1103L);
        row.setUpdatedAt(java.time.Instant.now()); row.setVersionNo(1L);
        assertThat(mapper.updateAudited(row, 0L)).isEqualTo(1);
        row.setPermissionName("Stale"); row.setUpdatedById(1104L);
        assertThat(mapper.updateAudited(row, 0L)).isZero();
        var anotherApp = mapper.selectExactBindingDefinition("TENANT", 2L, 1L, "fixture:permission:read");
        anotherApp.setAppId(1L); anotherApp.setPermissionName("Other App"); anotherApp.setUpdatedById(1104L);
        anotherApp.setUpdatedAt(java.time.Instant.now()); anotherApp.setVersionNo(1L);
        assertThat(mapper.updateAudited(anotherApp, 0L)).isZero();
        assertThat(jdbc.queryForMap("select created_by_id,updated_by_id,version_no from sys_permission where id=760202"))
                .containsEntry("created_by_id", 1102L).containsEntry("updated_by_id", 1102L).containsEntry("version_no", 0L);
    }

    private static JdbcTemplate schema() {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        var jdbc = new JdbcTemplate(source);
        jdbc.update("delete from sys_permission where id between 760100 and 760299");
        return jdbc;
    }

    private static void assertAuditSchema(JdbcTemplate jdbc) {
        assertThat(jdbc.queryForList("""
                select column_name from information_schema.columns where table_schema='public' and table_name='sys_permission'
                    and (column_name like '%by_type' or column_name like '%by_id'
                        or column_name like '%execution_reference' or column_name='version_no') order by column_name
                """, String.class)).containsExactly("created_by_id", "created_by_type",
                "created_execution_reference", "updated_by_id", "updated_by_type",
                "updated_execution_reference", "version_no");
    }

    private static void insert(JdbcTemplate jdbc, long id, long app, long actor) {
        jdbc.update("""
                insert into sys_permission(id,metadata_scope,app_id,tenant_id,permission_code,permission_name,permission_type,
                    resource_code,action_code,status,api_key_enabled,api_key_risk_level,created_at,updated_at,
                    created_by_type,created_by_id,created_execution_reference,
                    updated_by_type,updated_by_id,updated_execution_reference,version_no)
                values(?,'TENANT',?,1,'fixture:permission:read','Read','API','fixture:permission','read','ACTIVE',false,'FORBIDDEN',
                    now(),now(),'SYS_USER',?,null,'SYS_USER',?,null,0)
                """, id, app, actor, actor);
    }
}
