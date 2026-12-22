package io.saasforge.agent.application.directory;

import io.saasforge.agent.application.security.AgentManagementAccess;
import io.saasforge.agent.adapter.persistence.directory.JdbcAgentDirectoryRepository;
import io.saasforge.agent.core.directory.AgentDirectories.Action;
import io.saasforge.agent.core.directory.AgentDirectories.Command;
import io.saasforge.agent.core.directory.AgentDirectories.Kind;
import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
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
class AgentDirectoryPostgresTest {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    private static JdbcTemplate jdbc;
    private static AgentDirectoryService service;
    private static TransactionTemplate transactions;
    private static final MetadataScope TENANT = MetadataScope.TENANT;

    @BeforeAll
    static void schema() throws Exception {
        var source = new UnpooledDataSource("org.postgresql.Driver", POSTGRES.getJdbcUrl(),
                POSTGRES.getUsername(), POSTGRES.getPassword());
        PlatformSchemaFixture.initialize(source);
        jdbc = new JdbcTemplate(source);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
        var ids = new AtomicLong(4000);
        service = new AgentDirectoryService(new JdbcAgentDirectoryRepository(jdbc),
                mock(AgentPublicationSelectionPort.class), transactions, ids::incrementAndGet, Clock.systemUTC(),
                new AgentManagementAccess(
                        snapshot -> caller(snapshot.sourceAppId(), snapshot.principalId(), "agent:definition:*"),
                        (context, request) -> request.requiredScope() == DataScopeType.ALL
                        && request.resourceTenantId().equals(context.tenantId()) && context.hasPermission(request.permissionCode())
                        ? PermissionDecision.allowed() : PermissionDecision.denied("AUTH_FORBIDDEN", "denied")));
    }

    @BeforeEach
    void reset() {
        jdbc.execute("truncate agent_definition, agent_release, agent_skill_definition, agent_skill_release, "
                + "agent_release_skill, agent_alias, agent_directory_action, agent_mcp_connection, agent_capability");
        for (long app : List.of(21L, 22L)) {
            jdbc.update("""
                    insert into agent_definition(id,app_id,tenant_id,agent_code,agent_name,status,last_release_no,
                        created_by,created_at,updated_at,version_no)
                    values(?,?,11,'same','My Agent','ACTIVE',0,33,now(),now(),0)
                    """, app + 100, app);
        }
    }

    @Test
    void exactOwnerScopedReceiptRechecksPermissionsAndNeverChangesTheOtherApp() {
        var request = new Command(TENANT, 0, " test reason ", "req-1");
        for (long app : List.of(21L, 22L)) {
            var context = caller(app, 33L, "agent:definition:*");
            var row = service.list(context, Kind.DEFINITION, TENANT, null, 20, "Agent").items().getFirst();
            assertThat(row.resourceId()).isEqualTo(app + 100);
            assertThat(service.impact(context, Kind.DEFINITION, TENANT, row.resourceId()).action()).isEqualTo(Action.DISABLE);
            var result = service.apply(context, Kind.DEFINITION, row.resourceId(), Action.DISABLE, request);
            assertThat(service.apply(context, Kind.DEFINITION, row.resourceId(), Action.DISABLE, request)).isEqualTo(result);
            assertThat(service.operation(context, Kind.DEFINITION, TENANT, "req-1")).isEqualTo(result);
            assertThatThrownBy(() -> service.operation(caller(app, 33L, "agent:definition:read"),
                    Kind.DEFINITION, TENANT, "req-1")).extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
            assertThatThrownBy(() -> service.operation(caller(app, 34L, "agent:definition:*"),
                    Kind.DEFINITION, TENANT, "req-1")).extracting("errorCode").isEqualTo("AGENT_DIRECTORY_OPERATION_NOT_FOUND");
            assertThatThrownBy(() -> service.apply(context, Kind.DEFINITION, row.resourceId(), Action.ENABLE,
                    new Command(TENANT, 1, "different", "req-1"))).extracting("errorCode")
                    .isEqualTo("AGENT_DIRECTORY_OPERATION_KEY_CONFLICT");
            assertThatThrownBy(() -> service.apply(context, Kind.DEFINITION, row.resourceId(), Action.ENABLE,
                    new Command(TENANT, 0, "stale", "req-2"))).extracting("errorCode")
                    .isEqualTo("AGENT_DIRECTORY_VERSION_CONFLICT");
            assertThatThrownBy(() -> service.impact(context, Kind.DEFINITION, TENANT, app == 21 ? 122L : 121L))
                    .extracting("errorCode").isEqualTo("AGENT_DIRECTORY_NOT_FOUND");
            assertThat(service.apply(context, Kind.DEFINITION, row.resourceId(), Action.ENABLE,
                    new Command(TENANT, 1, "ready", "req-2")).versionNo()).isEqualTo(2);
        }
        assertThat(jdbc.queryForObject("select count(*) from agent_directory_action where actor_id=33 and reason='test reason'",
                Integer.class)).isEqualTo(2);
        assertThatThrownBy(() -> jdbc.update("delete from agent_directory_action")).hasMessageContaining("immutable");
    }

    @Test
    void readAndActionAreIndependentAndAppManagementRequiresAdmin() {
        jdbc.update("""
                insert into agent_definition(id,app_id,tenant_id,agent_code,agent_name,status,last_release_no,
                    created_by,created_at,updated_at,version_no)
                values(130,21,null,'same','Shared','ACTIVE',0,33,now(),now(),0),
                      (131,21,11,'tenant-b','A_100%','ACTIVE',0,33,now(),now(),0),
                      (132,21,12,'other-tenant','Private','ACTIVE',0,33,now(),now(),0)
                """);
        var operator = caller(21, 33, "agent:definition:*");
        var page = service.list(operator, Kind.DEFINITION, TENANT, null, 1, null);
        assertThat(page.nextId()).isEqualTo(121L);
        assertThat(service.list(operator, Kind.DEFINITION, TENANT, page.nextId(), 1, null).nextId()).isNull();
        assertThat(service.list(operator, Kind.DEFINITION, TENANT, null, 20, "_100%").items())
                .singleElement().satisfies(row -> assertThat(row.resourceId()).isEqualTo(131L));
        assertThat(service.list(operator, Kind.DEFINITION, MetadataScope.APP, null, 20, "same").items())
                .singleElement().satisfies(row -> assertThat(row.resourceId()).isEqualTo(130L));
        assertThatThrownBy(() -> service.impact(operator, Kind.DEFINITION, TENANT, 132L))
                .extracting("errorCode").isEqualTo("AGENT_DIRECTORY_NOT_FOUND");
        assertThatThrownBy(() -> service.apply(operator, Kind.DEFINITION, 130L, Action.DISABLE,
                new Command(MetadataScope.APP, 0, "stop", "app-1")))
                .extracting("errorCode").isEqualTo("AGENT_PLATFORM_ADMIN_REQUIRED");
        assertThatThrownBy(() -> service.list(operator, Kind.MCP, MetadataScope.APP, null, 20, null))
                .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
        assertThatThrownBy(() -> service.list(caller(21, 33, "agent:mcp:*"), Kind.MCP, MetadataScope.APP, null, 20, null))
                .isInstanceOf(IllegalArgumentException.class);
        for (String grant : List.of("agent:definition:read", "agent:definition:disable", "agent:definition:manage")) {
            var restricted = caller(21, 33, grant);
            assertThatThrownBy(() -> service.impact(restricted, Kind.DEFINITION, TENANT, 121L))
                    .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
            assertThatThrownBy(() -> service.apply(restricted, Kind.DEFINITION, 121L, Action.DISABLE,
                    new Command(TENANT, 0, "stop", "op"))).extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
        }
        assertThat(jdbc.queryForObject("select count(*) from agent_directory_action", Integer.class)).isZero();
    }

    @Test
    void receiptAndDirectoryStatusRollbackTogether() {
        var context = caller(21, 33, "agent:definition:*");
        transactions.executeWithoutResult(status -> {
            service.apply(context, Kind.DEFINITION, 121L, Action.DISABLE, new Command(TENANT, 0, "stop", "op"));
            status.setRollbackOnly();
        });
        assertThat(service.impact(context, Kind.DEFINITION, TENANT, 121L).action()).isEqualTo(Action.DISABLE);
        assertThatThrownBy(() -> service.operation(context, Kind.DEFINITION, TENANT, "op"))
                .extracting("errorCode").isEqualTo("AGENT_DIRECTORY_OPERATION_NOT_FOUND");
    }

    @Test
    void activationAndCompetingStateChangeUseTheSameLock() {
        var context = caller(21, 33, "agent:definition:*");
        transactions.executeWithoutResult(status -> {
            jdbc.queryForList("select id from agent_definition where id=121 for share");
            var pending = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(inner -> {
                jdbc.execute("set local lock_timeout='250ms'");
                service.apply(context, Kind.DEFINITION, 121L, Action.DISABLE, new Command(TENANT, 0, "stop", "op"));
            }));
            assertThatThrownBy(pending::join).rootCause().isInstanceOf(java.sql.SQLException.class)
                    .extracting(e -> ((java.sql.SQLException) e).getSQLState()).isEqualTo("55P03");
        });
        assertThat(jdbc.queryForObject("select count(*) from agent_directory_action", Integer.class)).isZero();
    }

    private static SecurityContext caller(long app, long user, String permission) {
        return new SecurityContext(new TenantContext(11L, "admin", "ADMIN", "Admin", 1),
                new AppContext(app, "app", "App", 1), Set.of(11L),
                new SecurityActor(PrincipalType.SYS_USER, user, "Admin", "INTERNAL"),
                Set.of(), Set.of(permission), List.of(), null, Set.of(), Set.of(), "directory",
                AuthenticationMethod.BEARER, 44L);
    }
}
