package io.saasforge.agent.application.directory;

import io.saasforge.agent.adapter.persistence.directory.JdbcAgentDirectoryRepository;
import io.saasforge.agent.adapter.persistence.directory.JdbcAgentDraftDeletionRepository;
import io.saasforge.agent.application.security.AgentManagementAccess;
import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

@Testcontainers
class AgentDraftDeletionPostgresTest {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    private static JdbcTemplate jdbc;
    private static AgentDraftDeletionService deletion;
    private static TransactionTemplate transactions;
    private static final MetadataScope TENANT = MetadataScope.TENANT;

    @BeforeAll
    static void schema() throws Exception {
        var source = new UnpooledDataSource("org.postgresql.Driver", POSTGRES.getJdbcUrl(),
                POSTGRES.getUsername(), POSTGRES.getPassword());
        PlatformSchemaFixture.initialize(source);
        jdbc = new JdbcTemplate(source);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
        deletion = service(snapshot -> caller(snapshot.sourceAppId(), snapshot.principalId(), "agent:definition:*"));
    }

    private static AgentDraftDeletionService service(AgentCurrentSecurityContextResolver identities) {
        var ids = new AtomicLong(4000);
        var service = new AgentDirectoryService(new JdbcAgentDirectoryRepository(jdbc),
                mock(AgentPublicationSelectionPort.class), transactions, ids::incrementAndGet, Clock.systemUTC(),
                new AgentManagementAccess(identities,
                        (context, request) -> request.requiredScope() == DataScopeType.ALL
                            && context.hasDataScope(request.resourceCode(), DataScopeType.ALL)
                            && request.resourceTenantId().equals(context.tenantId()) && context.hasPermission(request.permissionCode())
                        ? PermissionDecision.allowed() : PermissionDecision.denied("AUTH_FORBIDDEN", "denied")));
        return new AgentDraftDeletionService(service, new JdbcAgentDirectoryRepository(jdbc),
                new JdbcAgentDraftDeletionRepository(jdbc), mock(AgentPublicationSelectionPort.class),
                transactions, ids::incrementAndGet, Clock.systemUTC());
    }

    @BeforeEach
    void reset() {
        transactions.executeWithoutResult(status -> seed());
    }

    private static void seed() {
        jdbc.execute("truncate agent_definition, agent_draft, agent_draft_capability, agent_draft_skill, agent_draft_deletion, "
                + "agent_release, agent_skill_definition, agent_skill_release, agent_capability, agent_capability_version");
        for (long app : List.of(21L, 22L)) {
            jdbc.update("""
                    insert into agent_definition(id,app_id,tenant_id,agent_code,agent_name,status,last_release_no,
                        created_by,created_at,updated_at,version_no)
                    values(?,?,11,'same','My Agent','ACTIVE',0,33,now(),now(),0)
                    """, app + 100, app);
            skill(3000 + app, app, 11L, "skill");
            capability(app, app);
            createDraft(app, app + 200, 3L);
        }
    }

    @Test
    void deletionRemovesOnlyTheSelectedDraftAndItsBindingsAndNeverReplaysAgainstAReplacement() {
        var caller = caller(21, 33, "agent:definition:*");
        var receipt = deletion.delete(caller, 121L, request(221, 3));
        assertThat(receipt.draftId()).isEqualTo(221L);
        assertThat(receipt.versionNo()).isEqualTo(4L);
        assertThat(jdbc.queryForList("select id from agent_draft", Long.class)).containsExactly(222L);
        assertThat(jdbc.queryForList("select draft_id from agent_draft_skill", Long.class)).containsExactly(222L);
        assertThat(jdbc.queryForList("select draft_id from agent_draft_capability", Long.class)).containsExactly(222L);
        assertThat(jdbc.queryForObject("select count(*) from agent_definition", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForMap("select app_id,tenant_id,actor_id,actor_type,reason,trace_id from agent_draft_deletion"))
                .containsEntry("app_id", 21L).containsEntry("tenant_id", 11L).containsEntry("actor_id", 33L)
                .containsEntry("actor_type", "SYS_USER").containsEntry("reason", "clear").containsEntry("trace_id", "directory");
        createDraft(21L, 301L, 5L);
        assertThat(deletion.delete(caller, 121L, request(221, 3))).isEqualTo(receipt);
        assertThatThrownBy(() -> deletion.delete(caller, 121L, request(301, 5)))
                .extracting("errorCode").isEqualTo("AGENT_DRAFT_DELETE_KEY_CONFLICT");
        assertThatThrownBy(() -> jdbc.update("delete from agent_draft_deletion"))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> deletion.delete(caller(21, 33, "agent:definition:read"), 121L, request(221, 3)))
                .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
        assertThat(jdbc.queryForObject("select count(*) from agent_draft where id=301", Integer.class)).isOne();
    }

    @Test
    void receiptLookupIsReadOnlyAndBoundToTheCurrentOperatorAndExactDefinition() {
        var caller = caller(21, 33, "agent:definition:*");
        var request = request(221, 3);
        String key = request.idempotencyKey();
        assertThatThrownBy(() -> deletion.receipt(caller, 121L, TENANT, key))
                .extracting("errorCode").isEqualTo("AGENT_DRAFT_DELETE_NOT_FOUND");
        assertThat(jdbc.queryForObject("select count(*) from agent_draft", Integer.class)).isEqualTo(2);
        var receipt = deletion.delete(caller, 121L, request);
        createDraft(21L, 301L, 5L);
        assertThat(deletion.receipt(caller, 121L, TENANT, key)).isEqualTo(receipt);
        for (var other : List.of(caller(22, 33, "agent:definition:*"), caller(21, 34, "agent:definition:*"),
                caller(21, 33, "agent:definition:*", 12L))) {
            assertThatThrownBy(() -> deletion.receipt(other, 121L, TENANT, key))
                    .extracting("errorCode").isEqualTo("AGENT_DRAFT_DELETE_NOT_FOUND");
        }
        assertThatThrownBy(() -> deletion.receipt(caller, 122L, TENANT, key))
                .extracting("errorCode").isEqualTo("AGENT_DRAFT_DELETE_NOT_FOUND");
        assertThatThrownBy(() -> deletion.receipt(caller, 121L, TENANT, "bad/key"))
                .isInstanceOf(IllegalArgumentException.class);
        var revoked = service(snapshot -> caller(snapshot.sourceAppId(), snapshot.principalId(), "agent:definition:read"));
        assertThatThrownBy(() -> revoked.receipt(caller, 121L, TENANT, key))
                .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
        assertThat(jdbc.queryForObject("select count(*) from agent_draft where id=301", Integer.class)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from agent_draft_deletion", Integer.class)).isOne();
    }

    @Test
    void failClosedOnWrongAppTenantMissingPermissionStaleRevisionMaterializationOrAnyHistory() {
        var caller = caller(21, 33, "agent:definition:*");
        assertThatThrownBy(() -> deletion.delete(caller(22, 33, "agent:definition:*"), 121L, request(221, 3)))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThatThrownBy(() -> deletion.delete(caller(21, 33, "agent:definition:delete"), 121L, request(221, 3)))
                .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
        assertThatThrownBy(() -> deletion.delete(caller, 121L, request(300, 3)))
                .extracting("errorCode").isEqualTo("AGENT_DRAFT_VERSION_CONFLICT");
        assertThatThrownBy(() -> deletion.delete(caller, 121L, request(221, 2)))
                .extracting("errorCode").isEqualTo("AGENT_DRAFT_VERSION_CONFLICT");
        jdbc.update("""
                insert into agent_release(id,app_id,tenant_id,definition_id,release_no,idempotency_key,
                    request_hash,status,content_payload,content_hash,validated_at,created_by,created_at,updated_at,version_no)
                values (456,21,11,121,1,'stage',repeat('a',64),'STAGED','{}',repeat('a',64),now(),33,now(),now(),1)
                """);
        jdbc.update("update agent_draft set base_release_id=456 where id=221");
        assertThatThrownBy(() -> deletion.delete(caller, 121L, request(221, 3)))
                .extracting("errorCode").isEqualTo("AGENT_DRAFT_DELETE_BLOCKED");
        jdbc.update("update agent_draft set base_release_id=null where id=221");

        assertThatThrownBy(() -> deletion.delete(caller, 121L, request(221, 3)))
                .extracting("errorCode").isEqualTo("AGENT_DRAFT_DELETE_BLOCKED");
        assertThatThrownBy(() -> deletion.delete(caller(21, 33, "agent:definition:*", 12L), 121L, request(221, 3)))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThat(jdbc.queryForObject("select count(*) from agent_draft", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from agent_draft_deletion", Integer.class)).isZero();
    }

    @Test
    void checksRevocationAfterLockingForBothInitialDeletionAndReplay() {
        var original = caller(21, 33, "agent:definition:*");
        var revoked = service(snapshot -> caller(snapshot.sourceAppId(), snapshot.principalId(), "agent:definition:read"));
        assertThatThrownBy(() -> revoked.delete(original, 121L, request(221, 3)))
                .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
        assertThat(jdbc.queryForObject("select count(*) from agent_draft_deletion", Integer.class)).isZero();
        deletion.delete(original, 121L, request(221, 3));
        assertThatThrownBy(() -> revoked.delete(original, 121L, request(221, 3)))
                .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
        assertThat(jdbc.queryForObject("select count(*) from agent_draft_deletion", Integer.class)).isOne();
    }

    @Test
    void sharedDraftRequiresCurrentAdministratorAndRetainsTheActualOperatingTenant() {
        jdbc.update("""
                insert into agent_definition(id,app_id,tenant_id,agent_code,agent_name,status,last_release_no,
                    created_by,created_at,updated_at,version_no)
                values(123,21,null,'shared','Shared Agent','ACTIVE',0,33,now(),now(),0)
                """);
        jdbc.update("""
                insert into agent_draft(id,app_id,tenant_id,definition_id,content_payload,content_digest,safe_summary,
                    created_by,updated_by,created_at,updated_at,version_no)
                values(223,21,null,123,'{}',repeat('a',64),'{}'::jsonb,33,33,now(),now(),1)
                """);
        var admin = caller(21, 33, "agent:definition:*", 11L, Set.of("SUPER_ADMIN"));
        var command = new AgentDraftDeletionService.DeleteDraft(MetadataScope.APP, 223L, 1, "clear", "clear-1");
        assertThatThrownBy(() -> deletion.delete(admin, 123L, command))
                .extracting("errorCode").isEqualTo("AGENT_PLATFORM_ADMIN_REQUIRED");
        var current = service(snapshot -> admin);
        var receipt = current.delete(admin, 123L, command);
        assertThat(receipt.metadataScope()).isEqualTo(MetadataScope.APP);
        assertThat(current.receipt(admin, 123L, MetadataScope.APP, command.idempotencyKey())).isEqualTo(receipt);
        assertThatThrownBy(() -> deletion.receipt(admin, 123L, MetadataScope.APP, command.idempotencyKey()))
                .extracting("errorCode").isEqualTo("AGENT_PLATFORM_ADMIN_REQUIRED");
        var other = caller(21, 33, "agent:definition:*", 12L, Set.of("SUPER_ADMIN"));
        assertThatThrownBy(() -> current.receipt(other, 123L, MetadataScope.APP, command.idempotencyKey()))
                .extracting("errorCode").isEqualTo("AGENT_DRAFT_DELETE_NOT_FOUND");
        assertThat(jdbc.queryForObject("""
                select operation_tenant_id from agent_draft_deletion where app_id=21 and tenant_id is null
                  and definition_id=123 and actor_id=33
                """, Long.class)).isEqualTo(11L);
    }

    @Test
    void draftAndReceiptRollbackTogetherAndCompetingSaveUsesTheSameRowLock() {
        var user = caller(21, 33, "agent:definition:*");
        transactions.executeWithoutResult(status -> {
            jdbc.queryForObject("select id from agent_draft where id=221 for update", Long.class);
            var pending = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(inner -> {
                jdbc.execute("set local lock_timeout='250ms'");
                deletion.delete(user, 121L, request(221, 3));
            }));
            assertThatThrownBy(pending::join).rootCause().isInstanceOf(java.sql.SQLException.class)
                    .extracting(e -> ((java.sql.SQLException) e).getSQLState()).isEqualTo("55P03");
        });
        transactions.executeWithoutResult(status -> {
            deletion.delete(user, 121L, request(221, 3));
            status.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("select count(*) from agent_draft", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from agent_draft_skill", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from agent_draft_deletion", Integer.class)).isZero();
    }

    private static AgentDraftDeletionService.DeleteDraft request(long draftId, long version) {
        return new AgentDraftDeletionService.DeleteDraft(TENANT, draftId, version, "clear", "same-operation");
    }

    private static void skill(long id, long app, Long tenant, String code) {
        jdbc.update("""
                insert into agent_skill_definition(id, app_id, tenant_id, skill_code, skill_name, status,
                    last_release_no, created_by_type, created_by_id, created_at, updated_at, version_no)
                values (?, ?, ?, ?, ?, 'ACTIVE', 1, 'SYS_USER', 301, now(), now(), 1)
                """, id + 1000, app, tenant, code, code);
        jdbc.update("""
                insert into agent_skill_release(id, app_id, tenant_id, definition_id, release_no, idempotency_key,
                    request_hash, status, content_payload, content_hash, validated_at, created_by_type, created_by_id,
                    published_by_type, published_by_id, published_at, created_at, updated_at, version_no)
                values (?, ?, ?, ?, 1, 'create', repeat('a', 64), 'STAGED',
                    '{"body":"sensitive-body","resourceRefs":[],"applicability":{}}',
                    repeat('a', 64), now(), 'SYS_USER', 301, null, null, null, now(), now(), 1)
                """, id, app, tenant, id + 1000);
    }

    private static void capability(long id, long app) {
        jdbc.update("""
                insert into agent_capability(id,app_id,tenant_id,capability_code,capability_name,
                    capability_kind,status,created_by,created_at,updated_at,version_no)
                values(?,?,?,'same_code',?,'TOOL','ACTIVE',31,now(),now(),0)
                """, id, app, 11L, "Owner " + app);
        jdbc.update("""
                insert into agent_capability_version(id,app_id,tenant_id,capability_id,capability_version,
                    capability_kind,execution_target,status,input_schema,output_schema,data_classification,
                    required_permissions,allowed_principal_types,allowed_authentication_methods,audiences,
                    risk_level,minimum_approval_mode,idempotency_mode,retry_policy_payload,cost_model_payload,
                    timeout_millis,max_input_bytes,max_output_bytes,content_hash,created_by,created_at,updated_at,version_no)
                values(?,?,?,?,1,'TOOL','LOCAL_TRUSTED','STAGED','{}','{}','INTERNAL','["test:read"]','["SYS_USER"]',
                    '["BEARER"]','["ADMIN"]','READ_ONLY','NONE','IDEMPOTENT','{}','{}',1000,1000,1000,repeat('a',64),31,now(),now(),0)
                """, id + 1000, app, 11L, id);
    }

    private static void createDraft(long app, long id, long version) {
        jdbc.update("""
                insert into agent_draft(id,app_id,tenant_id,definition_id,content_payload,content_digest,safe_summary,
                    created_by,updated_by,created_at,updated_at,version_no)
                values(?,?,11,?,'{}',repeat('a',64),'{}'::jsonb,33,33,now(),now(),?)
                """, id, app, app + 100, version);
        jdbc.update("insert into agent_draft_skill(id,app_id,tenant_id,draft_id,skill_release_id,sort_no) values(?,?,11,?,?,0)",
                id, app, id, app + 3000);
        jdbc.update("insert into agent_draft_capability(id,app_id,tenant_id,draft_id,capability_version_id,sort_no) values(?,?,11,?,?,0)",
                id, app, id, app + 1000);
    }

    private static SecurityContext caller(long app, long user, String permission) {
        return caller(app, user, permission, 11L);
    }

    private static SecurityContext caller(long app, long user, String permission, long tenant) {
        return caller(app, user, permission, tenant, Set.of());
    }

    private static SecurityContext caller(long app, long user, String permission, long tenant, Set<String> roles) {
        return new SecurityContext(new TenantContext(tenant, "admin", "ADMIN", "Admin", 1),
                new AppContext(app, "app", "App", 1), Set.of(tenant),
                new SecurityActor(PrincipalType.SYS_USER, user, "Admin", "INTERNAL"),
                roles, Set.of(permission), List.of(new SecurityDataScope("agent:definition", DataScopeType.ALL, null)),
                null, Set.of(), Set.of(), "directory",
                AuthenticationMethod.BEARER, 44L);
    }
}
