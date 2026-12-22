package io.saasforge.app.iam.persistence;

import io.saasforge.iam.adapter.persistence.mybatis.permission.IamPermissionMapper;
import io.saasforge.iam.application.IamAccessManagementService;
import io.saasforge.iam.application.IamRoleMenuPermissionService;
import io.saasforge.iam.application.ReplaceRoleDataScopesCommand;
import io.saasforge.iam.core.access.IamPermissionArea;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityPrincipal;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
class IamMenuPermissionPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    @Autowired IamRoleMenuPermissionService service;
    @Autowired IamAccessRepository repository;
    @Autowired IamPermissionMapper permissions;
    @Autowired IamAccessManagementService access;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
    }

    @BeforeEach void setup() throws Exception {
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 2L, 2L);
        jdbc.update("""
                insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)
                values (92001,1,'MENU_TEST','Menu test','INTERNAL','ACTIVE',now(),now()),
                       (92002,2,'MENU_TEST','Menu test','INTERNAL','ACTIVE',now(),now()) on conflict(id) do nothing
                """);
        jdbc.update("delete from sys_role_permission where role_id in (92001,92002)");
        jdbc.update("delete from sys_permission where id=92012");
        jdbc.update("""
                insert into sys_permission(id,tenant_id,app_id,metadata_scope,permission_code,permission_name,permission_type,
                resource_code,action_code,status,description,created_at,updated_at,created_by_type,created_execution_reference,
                updated_by_type,updated_execution_reference)
                values(92011,null,2,'APP','bi:dashboard:view','App 2 dashboard','API','bi:dashboard','view','ACTIVE',null,
                now(),now(),'SYSTEM','test:menu-catalog','SYSTEM','test:menu-catalog') on conflict(id) do nothing
                """);
    }

    @Test
    @Transactional
    void appCatalogRejectsDisabledLocalDefinitionsWithoutChangingOtherApps() {
        String action = "bi:dashboard:view";
        jdbc.update("""
                insert into sys_permission(id,tenant_id,app_id,metadata_scope,permission_code,permission_name,
                    permission_type,resource_code,action_code,status,api_key_enabled,api_key_risk_level,
                    created_at,updated_at,created_by_type,created_execution_reference,updated_by_type,updated_execution_reference)
                select 92023,null,1,'APP',permission_code,permission_name,permission_type,resource_code,action_code,
                    'DISABLED',false,'FORBIDDEN',now(),now(),'SYSTEM','test:app-override','SYSTEM','test:app-override'
                from sys_permission where metadata_scope='GLOBAL' and permission_code=?
                """, action);
        assertThat(permissions.existsActiveForApp(1L, action)).isFalse();
        assertThat(permissions.existsActiveForApp(2L, action)).isTrue();
        assertThat(permissions.existsActiveForApp(1L, "missing:action:read")).isFalse();
    }

    @Test
    @Transactional
    void effectivePermissionPrecedesStatusAndKeyFilteringWithinTheCurrentAppAndTenant(
            @Autowired SqlSessionTemplate sessions) {
        String action = "metadata-release:receiver:read";
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(92101,1,1,92001,now())");
        grant(93001L, 1L, 92001L, permission(action));
        jdbc.update("""
                insert into sys_permission(id,tenant_id,app_id,metadata_scope,permission_code,permission_name,
                    permission_type,resource_code,action_code,status,api_key_enabled,api_key_risk_level,
                    created_at,updated_at,created_by_type,created_execution_reference,updated_by_type,updated_execution_reference)
                select 92021,null,1,'APP',permission_code,permission_name,permission_type,resource_code,action_code,
                    'ACTIVE',false,'FORBIDDEN',now(),now(),'SYSTEM','test:app-override','SYSTEM','test:app-override'
                from sys_permission where metadata_scope='GLOBAL' and permission_code=?
                """, action);

        assertThat(repository.findApiKeyEnabledPermissionCodes(1L, 1L)).doesNotContain(action);
        assertThat(repository.findApiKeyEnabledPermissionCodes(2L, 1L)).doesNotContain(action);
        assertThat(repository.findApiKeyEnabledPermissionCodes(1L, 2L)).contains(action);
        assertThat(repository.findAccessProfile(1L, 1L, 1L).permissionCodes())
                .containsExactly("*", action);

        jdbc.update("""
                insert into sys_permission(id,tenant_id,app_id,metadata_scope,permission_code,permission_name,
                    permission_type,resource_code,action_code,status,api_key_enabled,api_key_risk_level,
                    created_at,updated_at,created_by_type,created_execution_reference,updated_by_type,updated_execution_reference)
                select 92022,1,1,'TENANT',permission_code,permission_name,permission_type,resource_code,action_code,
                    'DISABLED',true,'LOW',now(),now(),'SYSTEM','test:tenant-override','SYSTEM','test:tenant-override'
                from sys_permission where metadata_scope='GLOBAL' and permission_code=?
                """, action);
        // JdbcTemplate fixture writes bypass the MyBatis session cache in this rollback-only transaction.
        sessions.clearCache();
        assertThat(repository.findPermissionByCode(1L, 1L, action)).isEmpty();
        assertThat(repository.findPermissionByCode(2L, 1L, action)).get()
                .extracting(visible -> visible.permissionId()).isEqualTo(92021L);
        assertThat(repository.findApiKeyEnabledPermissionCodes(1L, 1L)).doesNotContain(action);
        assertThat(repository.findAccessProfile(1L, 1L, 1L).permissionCodes()).containsExactly("*");
        assertThat(repository.findAccessProfile(1L, 1L, 2L).permissionCodes())
                .containsExactly("*", action);

        jdbc.update("update sys_permission set status='ACTIVE',version_no=version_no+1,updated_at=now() where id=92022");
        sessions.clearCache();
        assertThat(repository.findApiKeyEnabledPermissionCodes(1L, 1L)).contains(action);
        assertThat(repository.findApiKeyEnabledPermissionCodes(2L, 1L)).doesNotContain(action);
        assertThat(repository.findAccessProfile(1L, 1L, 1L).permissionCodes())
                .containsExactly("*", action);
    }

    @Test
    @Transactional
    void accessProfileDeduplicatesSharedGrantsAndRechecksRevocationInTheSameTransaction() {
        String action = "iam:role:read";
        jdbc.update("""
                insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)
                values(92003,1,'ALSO_READ','Second role','INTERNAL','ACTIVE',now(),now())
                """);
        jdbc.update("""
                insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at)
                values(92100,1,2,'ACTIVE',now(),now())
                """);
        jdbc.update("""
                insert into sys_user_role(id,tenant_id,user_id,role_id,created_at)
                values(92101,1,1,92001,now()), (92102,2,1,92002,now()), (92103,1,1,92003,now())
                """);
        grant(93011L, 1L, 92001L, permission(action));
        grant(93013L, 1L, 92003L, permission(action));
        grant(93014L, 1L, 92003L, 92011L);
        grant(93012L, 2L, 92002L, permission("iam:role:create"));
        jdbc.update("""
                insert into sys_data_scope(id,tenant_id,resource_code,scope_type,created_at,updated_at)
                values(94101,1,'test:profile','SELF',now(),now()), (94102,2,'test:profile','ALL',now(),now())
                """);
        jdbc.update("""
                insert into sys_role_data_scope(id,tenant_id,role_id,data_scope_id,created_at)
                values(94201,1,92001,94101,now()),(94203,1,92003,94101,now()),(94202,2,92002,94102,now())
                """);

        var profile = repository.findAccessProfile(1L, 1L, 1L);
        assertThat(profile.roleCodes()).containsExactly("SUPER_ADMIN", "MENU_TEST", "ALSO_READ");
        assertThat(profile.permissionCodes()).containsExactly("*", action);
        assertThat(profile.orgIds()).containsExactly(1L);
        assertThat(profile.dataScopes()).extracting("resourceCode", "scopeType")
                .containsExactly(org.assertj.core.groups.Tuple.tuple("test:profile", DataScopeType.SELF));
        assertThat(repository.findAccessProfile(1L, 1L, 2L).permissionCodes()).containsExactly("*", "bi:dashboard:view", action);
        var otherTenant = repository.findAccessProfile(2L, 1L, 2L);
        assertThat(otherTenant.permissionCodes()).containsExactly("iam:role:create");
        assertThat(otherTenant.dataScopes()).extracting("resourceCode", "scopeType")
                .containsExactly(org.assertj.core.groups.Tuple.tuple("test:profile", DataScopeType.ALL));

        jdbc.update("update sys_role set status='DISABLED' where id=92003");
        jdbc.update("delete from sys_role_permission where id=93011");
        jdbc.update("delete from sys_role_data_scope where id=94201");
        var revoked = repository.findAccessProfile(1L, 1L, 2L);
        assertThat(revoked.roleCodes()).containsExactly("SUPER_ADMIN", "MENU_TEST");
        assertThat(revoked.permissionCodes()).containsExactly("*");
        assertThat(revoked.dataScopes()).isEmpty();
    }

    @Test void scopeChangesPreserveUnchangedBindingsAndRollBackTogetherWithTheirActions() {
        jdbc.update("""
                insert into sys_data_scope(id, tenant_id, resource_code, scope_type, created_at, updated_at)
                values (94001,1,'scope:a','SELF',now(),now()), (94002,1,'scope:a','ALL',now(),now()),
                       (94003,1,'scope:b','SELF',now(),now())
                """);
        var first = List.of(94001L, 94003L);
        var second = List.of(94002L, 94003L);
        access.replaceRoleDataScopes(context(1L, 1L, "ADMIN"),
                new ReplaceRoleDataScopesCommand(1L, 92001L, first, List.of()));
        String stable = "select id, created_at from sys_role_data_scope where role_id=92001 and data_scope_id=94003";
        var unchanged = jdbc.queryForMap(stable);
        access.replaceRoleDataScopes(context(1L, 1L, "ADMIN"),
                new ReplaceRoleDataScopesCommand(1L, 92001L, first, first));
        access.replaceRoleDataScopes(context(1L, 2L, "ADMIN"),
                new ReplaceRoleDataScopesCommand(1L, 92001L, second, first));
        assertThat(jdbc.queryForMap(stable)).isEqualTo(unchanged);
        String history = """
                select concat(source_app_id, ':', action_type, ':', data_scope_id)
                  from sys_role_data_scope_action
                 where tenant_id=1 and role_id=92001 and origin='ROLE_MAINTENANCE'
                   and actor_type='SYS_USER' and actor_id=1 and trace_id='menu-test'
                """;
        assertThat(jdbc.queryForList(history, String.class)).containsExactlyInAnyOrder(
                "1:GRANTED:94001", "1:GRANTED:94003", "2:REVOKED:94001", "2:GRANTED:94002");
        assertThatThrownBy(() -> jdbc.update("delete from sys_role_data_scope_action where role_id=92001"))
                .hasMessageContaining("immutable");
        jdbc.execute("""
                alter table sys_role_data_scope_action add constraint test_scope_action_failure
                check (not (role_id=92001 and data_scope_id=94001 and action_type='GRANTED')) not valid
                """);
        try {
            assertThatThrownBy(() -> access.replaceRoleDataScopes(context(1L, 1L, "ADMIN"),
                    new ReplaceRoleDataScopesCommand(1L, 92001L, first, second)))
                    .hasMessageContaining("test_scope_action_failure");
            assertThat(repository.findRoleDataScopeIds(1L, 92001L)).containsExactlyInAnyOrderElementsOf(second);
            assertThat(jdbc.queryForList(history, String.class)).hasSize(4);
        } finally {
            jdbc.execute("alter table sys_role_data_scope_action drop constraint test_scope_action_failure");
        }
    }

    @Test void twoAppsAndTwoTenantsKeepExistingRowsAndOnlyEditTheirSelectedArea() {
        Long business = permission("bi:dashboard:view");
        Long configuration = permission("ai:model:read");
        grant(93001L, 1L, 92001L, business);
        grant(93002L, 1L, 92001L, configuration);
        grant(93003L, 1L, 92001L, 92011L);
        grant(93004L, 2L, 92002L, business);
        var untouched = jdbc.queryForList("select * from sys_role_permission where id in (93002,93003,93004) order by id");
        service.replace(context(1L, 1L, "ADMIN"), 92001L, IamPermissionArea.BUSINESS, List.of(),
                service.read(context(1L, 1L, "ADMIN"), 92001L, IamPermissionArea.BUSINESS).revision());
        assertThat(repository.findRolePermissionIds(1L, 92001L)).containsExactlyInAnyOrder(configuration, 92011L);
        assertThat(jdbc.queryForList("select * from sys_role_permission where id in (93002,93003,93004) order by id")).isEqualTo(untouched);
        service.replace(context(1L, 2L, "ADMIN"), 92001L, IamPermissionArea.BUSINESS, List.of(),
                service.read(context(1L, 2L, "ADMIN"), 92001L, IamPermissionArea.BUSINESS).revision());
        assertThat(repository.findRolePermissionIds(1L, 92001L)).containsExactly(configuration);
        assertThat(repository.findRolePermissionIds(2L, 92002L)).containsExactly(business);
        assertThatThrownBy(() -> service.replace(context(2L, 1L, "ORGANIZATION"), 92001L, IamPermissionArea.BUSINESS, List.of(),
                "unused"))
                .hasMessageContaining("role not found");
    }

    @Test void sharedGrantChangesAreVisibleThroughBothCatalogsAndNonAdminCannotUseConfiguration() {
        Long shared = permission("iam:role:read");
        service.replace(context(1L, 1L, "ADMIN"), 92001L, IamPermissionArea.BUSINESS, List.of(shared),
                service.read(context(1L, 1L, "ADMIN"), 92001L, IamPermissionArea.BUSINESS).revision());
        assertThat(service.read(context(1L, 1L, "ADMIN"), 92001L, IamPermissionArea.PLATFORM_CONFIG).permissionIds()).contains(shared);
        service.replace(context(1L, 1L, "ADMIN"), 92001L, IamPermissionArea.PLATFORM_CONFIG, List.of(),
                service.read(context(1L, 1L, "ADMIN"), 92001L, IamPermissionArea.PLATFORM_CONFIG).revision());
        assertThat(service.read(context(1L, 1L, "ADMIN"), 92001L, IamPermissionArea.BUSINESS).permissionIds()).doesNotContain(shared);
        assertThatThrownBy(() -> service.read(context(2L, 1L, "ORGANIZATION"), 92002L, IamPermissionArea.PLATFORM_CONFIG))
                .hasMessageContaining("ADMIN");
        assertThat(service.read(context(2L, 1L, "ORGANIZATION"), 92002L, IamPermissionArea.BUSINESS).menus())
                .anyMatch(menu -> menu.menuKey().equals("async-jobs"));
    }

    @Test void databaseFailureRollsBackTheWholeDeltaWithoutLosingAnExistingGrant() {
        Long business = permission("bi:dashboard:view");
        Long export = permission("bi:dashboard:export");
        grant(93001L, 1L, 92001L, business);
        var before = jdbc.queryForList("select * from sys_role_permission where role_id=92001");
        jdbc.execute("""
                create function menu_grant_fail() returns trigger language plpgsql as $$
                begin if new.role_id=92001 then raise exception 'test grant insertion failure'; end if; return new; end $$;
                create trigger menu_grant_fail before insert on sys_role_permission for each row execute function menu_grant_fail();
                """);
        try {
            assertThatThrownBy(() -> service.replace(context(1L, 1L, "ADMIN"), 92001L, IamPermissionArea.BUSINESS, List.of(export),
                service.read(context(1L, 1L, "ADMIN"), 92001L, IamPermissionArea.BUSINESS).revision()))
                    .isInstanceOf(RuntimeException.class);
            assertThat(jdbc.queryForList("select * from sys_role_permission where role_id=92001")).isEqualTo(before);
        } finally {
            jdbc.execute("drop trigger menu_grant_fail on sys_role_permission; drop function menu_grant_fail()");
        }
    }

    @Test void concurrentSavesOfSeparateAreasMergeUnderTheSameRoleLock() throws Exception {
        Long business = permission("bi:dashboard:view");
        Long configuration = permission("ai:model:read");
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                repository.lockRoleById(1L, 92001L).orElseThrow();
                locked.countDown();
                try { if (!release.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("test lock timeout"); }
                catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IllegalStateException(failure); }
                service.replace(context(1L, 1L, "ADMIN"), 92001L, IamPermissionArea.PLATFORM_CONFIG, List.of(configuration),
                service.read(context(1L, 1L, "ADMIN"), 92001L, IamPermissionArea.PLATFORM_CONFIG).revision());
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            var second = executor.submit(() -> service.replace(context(1L, 1L, "ADMIN"), 92001L, IamPermissionArea.BUSINESS, List.of(business),
                service.read(context(1L, 1L, "ADMIN"), 92001L, IamPermissionArea.BUSINESS).revision()));
            try { assertThatThrownBy(() -> second.get(200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class); }
            finally { release.countDown(); }
            first.get(20, TimeUnit.SECONDS);
            second.get(20, TimeUnit.SECONDS);
        }
        assertThat(repository.findRolePermissionIds(1L, 92001L)).containsExactlyInAnyOrder(business, configuration);
    }

    @Test void removingAnEffectiveAppPermissionAlsoRevokesItsOlderGlobalGrant() {
        Long global = permission("bi:dashboard:view");
        grant(93001L, 1L, 92001L, global);
        jdbc.update("""
                insert into sys_permission(id,tenant_id,app_id,metadata_scope,permission_code,permission_name,permission_type,
                resource_code,action_code,status,created_at,updated_at,created_by_type,created_execution_reference,
                updated_by_type,updated_execution_reference)
                values(92012,null,1,'APP','bi:dashboard:view','App dashboard','API','bi:dashboard','view','ACTIVE',
                now(),now(),'SYSTEM','test:menu-alias','SYSTEM','test:menu-alias')
                """);
        var before = jdbc.queryForList("select * from sys_role_permission where role_id=92001");
        assertThat(service.read(context(1L, 1L, "ADMIN"), 92001L, IamPermissionArea.BUSINESS).permissionIds()).contains(92012L);
        service.replace(context(1L, 1L, "ADMIN"), 92001L, IamPermissionArea.BUSINESS, List.of(92012L),
                service.read(context(1L, 1L, "ADMIN"), 92001L, IamPermissionArea.BUSINESS).revision());
        assertThat(jdbc.queryForList("select * from sys_role_permission where role_id=92001")).isEqualTo(before);
        service.replace(context(1L, 1L, "ADMIN"), 92001L, IamPermissionArea.BUSINESS, List.of(),
                service.read(context(1L, 1L, "ADMIN"), 92001L, IamPermissionArea.BUSINESS).revision());
        assertThat(repository.findRolePermissionIds(1L, 92001L)).isEmpty();
    }

    private Long permission(String code) {
        return jdbc.queryForObject("select id from sys_permission where permission_code=? and metadata_scope='GLOBAL'", Long.class, code);
    }
    private void grant(Long id, Long tenant, Long role, Long permission) {
        jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) values(?,?,?,?,now()-interval '1 day')",
                id, tenant, role, permission);
    }
    static SecurityContext context(Long tenant, Long app, String tenantType) {
        return new SecurityContext(new TenantContext(tenant, "test", tenantType, "Test", 0L),
                new AppContext(app, "app-" + app, "Test", 0L),
                SecurityActor.authenticated(new SecurityPrincipal(PrincipalType.SYS_USER, 1L, "Test", "INTERNAL")),
                Set.of("SUPER_ADMIN"), Set.of(), List.of(), "menu-test");
    }
}
