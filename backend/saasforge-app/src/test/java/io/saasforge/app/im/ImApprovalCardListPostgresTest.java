package io.saasforge.app.im;

import io.saasforge.app.im.agent.ImApprovalBridge;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.im.adapter.persistence.ImActionMapper;
import io.saasforge.im.application.ImAccess;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.security.SecurityContext;
import org.apache.ibatis.session.Configuration;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Testcontainers
class ImApprovalCardListPostgresTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    private static final long FIRST = 9_007_199_254_740_993L;
    private static final Instant EXPIRES = Instant.parse("2026-05-06T08:00:00Z");
    private static DataSource source;

    @BeforeAll
    static void database() {
        source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        var jdbc = new JdbcTemplate(source);
        seed(jdbc, FIRST, 11L, 22L, 33L, 44L, 22L);
        seed(jdbc, FIRST + 1, 11L, 23L, 33L, 44L, 23L);
        seed(jdbc, FIRST + 2, 12L, 22L, 33L, 44L, 22L);
        seed(jdbc, FIRST + 3, 11L, 22L, 34L, 44L, 22L);
        seed(jdbc, FIRST + 4, 11L, 22L, 33L, 45L, 22L);
        seed(jdbc, FIRST + 5, 11L, 22L, 33L, 44L, 22L);
        seed(jdbc, FIRST + 6, 11L, 22L, 33L, 46L, 23L);
        jdbc.update("update im_action set claimed_by = subject_id, claimed_at = created_at where id = ?", FIRST + 5);
    }

    @Test
    void oneReadPerPageKeepsActorScopeCursorOrderAndClaimState() throws Exception {
        var supplied = reviewer(11L, 22L);
        var counted = spy(source);
        var access = mock(ImAccess.class);
        var bridge = bridge(supplied, counted, access);
        clearInvocations(counted);
        assertThat(bridge.list(supplied, 44L, 0L, 20)).containsExactly(
                new ImApprovalBridge.Card(FIRST, FIRST + 100, FIRST + 200, FIRST + 300, EXPIRES, false),
                new ImApprovalBridge.Card(FIRST + 5, FIRST + 105, FIRST + 205, FIRST + 305, EXPIRES, true));
        verify(access).member(ImActor.from(supplied), 44L);
        verify(counted).getConnection();
        assertThat(bridge.list(supplied, 44L, FIRST - 1, 1)).extracting(ImApprovalBridge.Card::actionId)
                .containsExactly(FIRST);
        assertThat(bridge.list(supplied, 44L, FIRST, 1)).extracting(ImApprovalBridge.Card::actionId)
                .containsExactly(FIRST + 5);
        assertThat(bridge.list(supplied, 44L, FIRST + 5, 1)).isEmpty();
    }

    @Test
    void anotherAppSeesOnlyItsOwnCardsAndAnInvalidBindingCannotShortenThePage() throws Exception {
        var other = reviewer(11L, 23L);
        assertThat(bridge(other, source, mock(ImAccess.class))
                .list(other, 44L, 0L, 20)).extracting(ImApprovalBridge.Card::actionId).containsExactly(FIRST + 1);
        var supplied = reviewer(11L, 22L);
        var bridge = bridge(supplied, source, mock(ImAccess.class));
        assertThatThrownBy(() -> bridge.list(supplied, 46L, 0L, 20))
                .isInstanceOf(ImException.class).hasMessage("IM_ACTION_REFERENCE_DENIED");
    }

    private static SecurityContext reviewer(Long tenant, Long app) {
        var user = ImIdentityAdapterTest.context(tenant, app, 33L, 55L);
        return new SecurityContext(user.tenantContext(), user.appContext(), user.tenantIds(), user.actor(), user.roleCodes(),
                Set.of("im:action:read", "agent:approval:read"), user.dataScopes(), null, Set.of(), Set.of(),
                user.traceId(), user.authMethod(), user.sessionId());
    }

    private static ImApprovalBridge bridge(SecurityContext user, DataSource database, ImAccess access) throws Exception {
        var configuration = new Configuration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(ImActionMapper.class);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(database);
        factory.setConfiguration(configuration);
        var rows = new SqlSessionTemplate(factory.getObject()).getMapper(ImActionMapper.class);
        var actor = ImActor.from(user);
        var identity = new ImExecutionIdentity("test", actor.scope(), actor.principalId(), actor.sessionId());
        var identities = mock(ImIdentityPort.class);
        when(identities.capture(user)).thenReturn(identity);
        when(identities.validate(identity)).thenReturn(user);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(database));
        return new ImApprovalBridge(new ImApplicationPolicy(actor.scope()::equals), identities, access,
                null, rows, null, null, null, null, null, null, null, new JdbcTemplate(database),
                tx, tx, () -> 99L, Clock.systemUTC());
    }

    private static void seed(JdbcTemplate jdbc, long action, long tenant, long app, long user, long conversation, long cardApp) {
        jdbc.update("""
                insert into im_event_cursor (tenant_id, source_app_id, conversation_id, cursor)
                values (?, ?, ?, 0) on conflict do nothing
                """, tenant, app, conversation);
        jdbc.update("""
                insert into im_action (id, tenant_id, source_app_id, conversation_id, subject_id, run_id, approval_id,
                                       expires_at, created_by, created_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, action, tenant, app, conversation, user, action + 200, action + 300, java.sql.Timestamp.from(EXPIRES),
                user, java.sql.Timestamp.from(EXPIRES.minusSeconds(60)));
        jdbc.update("""
                insert into im_action_card (action_id, tenant_id, source_app_id, message_id, published_by, published_at)
                values (?, ?, ?, ?, ?, ?)
                """, action, tenant, cardApp, action + 100, user, java.sql.Timestamp.from(EXPIRES.minusSeconds(60)));
    }
}
