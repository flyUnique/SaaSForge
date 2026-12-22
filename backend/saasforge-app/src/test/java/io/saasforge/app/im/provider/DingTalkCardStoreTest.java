package io.saasforge.app.im.provider;

import io.saasforge.app.im.provider.DingTalkCardStore.Route;
import io.saasforge.app.im.provider.DingTalkCardStore.State;
import io.saasforge.app.im.provider.ImProviderAdapter.SendResult;
import io.saasforge.app.im.provider.device.DingTalkCardProtocol.Operation;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.im.autoconfigure.ImClock;
import io.saasforge.im.autoconfigure.ImTransactions;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImIdentityPort;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@Testcontainers(disabledWithoutDocker = true)
class DingTalkCardStoreTest {
    @Container
    static PostgreSQLContainer database = new PostgreSQLContainer("postgres:16-alpine");

    private static final Instant NOW = Instant.parse("2026-11-29T03:00:00Z");
    private static final ImScope PRIMARY = new ImScope(91L, 101L);
    private static final ImScope OTHER_APP = new ImScope(91L, 102L);
    private static DingTalkCardStore cards;
    private static TransactionTemplate transactions;

    @BeforeAll
    static void migrate() {
        var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        cards = new DingTalkCardStore(new JdbcTemplate(source));
        transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
    }

    @Test
    void concurrentWorkersCanReserveOnlyOneOriginalCreateAndUnknownCannotBeReplayed() throws Exception {
        var route = route(PRIMARY, 301L);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> transactions.execute(tx ->
                    cards.reserve(route, null, Operation.CREATE, null, NOW, null)));
            var second = executor.submit(() -> transactions.execute(tx ->
                    cards.reserve(route, null, Operation.CREATE, null, NOW, null)));
            var a = first.get(5, TimeUnit.SECONDS);
            var b = second.get(5, TimeUnit.SECONDS);
            var winner = a == null ? b : a;
            assertThat(winner).isNotNull();
            assertThat(a == null || b == null).isTrue();
            assertThat(cards.start(winner, NOW.plusSeconds(1))).isTrue();
            assertThat(cards.start(winner, NOW.plusSeconds(1))).isFalse();
            cards.recover(route.scope(), route.dispatch(), NOW.plusSeconds(36));
            var unknown = cards.card(route);
            assertThat(unknown.state()).isEqualTo(State.UNKNOWN);
            assertThat(cards.reserve(route, unknown, Operation.CREATE, null, NOW.plusSeconds(37), null)).isNull();
            assertThat(cards.reserve(route, unknown, Operation.FINAL, "FINAL", NOW.plusSeconds(37), null)).isNull();
            assertThat(cards.card(route(OTHER_APP, route.dispatch()))).isNull();

            cards.finish(winner, SendResult.accepted("original-carrier"), true, NOW.plusSeconds(38));
            var recovered = cards.card(route);
            assertThat(recovered.state()).isEqualTo(State.ACTIVE);
            assertThat(recovered.track()).isEqualTo(winner.track());
            assertThat(recovered.receipt()).isEqualTo("original-carrier");
        }
    }

    @Test
    void expiredPreflightMayReserveAgainButOnlyDefiniteCreateRejectionAllowsFallback() {
        var route = route(PRIMARY, 302L);
        var first = cards.reserve(route, null, Operation.CREATE, null, NOW, null);
        cards.recover(route.scope(), route.dispatch(), NOW.plusSeconds(36));
        var recovered = cards.card(route);
        assertThat(recovered.state()).isEqualTo(State.NEW);
        assertThat(recovered.attempt()).isNull();
        assertThat(cards.start(first, NOW.plusSeconds(37))).isFalse();

        var retry = cards.reserve(route, recovered, Operation.CREATE, null, NOW.plusSeconds(37), null);
        assertThat(retry.track()).isEqualTo(first.track());
        assertThat(cards.start(retry, NOW.plusSeconds(38))).isTrue();
        cards.finish(retry, SendResult.rejected("IM_DINGTALK_CARD_TARGET_NOT_DELIVERED"), true, NOW.plusSeconds(39));
        assertThat(cards.card(route).state()).isEqualTo(State.FALLBACK);
        assertThat(cards.card(route).receipt()).isNull();
    }

    @Test
    void updateAndFinalUseOriginalTrackAndOnlyAcceptCurrentOperationReceipts() {
        var route = route(OTHER_APP, 303L);
        var create = cards.reserve(route, null, Operation.CREATE, null, NOW, null);
        assertThat(cards.start(create, NOW)).isTrue();
        cards.finish(create, SendResult.accepted("kept-carrier"), true, NOW);

        var paused = cards.reserve(route, cards.card(route), Operation.UPDATE, "PAUSED", NOW, null);
        assertThat(paused.track()).isEqualTo(create.track());
        assertThat(cards.start(paused, NOW)).isTrue();
        cards.finish(paused, SendResult.accepted(null), true, NOW);
        assertThat(cards.card(route).projection()).isEqualTo("PAUSED");
        assertThat(cards.reserve(route, cards.card(route), Operation.UPDATE, "PAUSED", NOW, null)).isNull();

        var finish = cards.reserve(route, cards.card(route), Operation.FINAL, "FINAL", NOW, null);
        assertThat(finish.track()).isEqualTo(create.track());
        assertThat(finish.attempt()).isNotEqualTo(paused.attempt());
        assertThat(cards.start(finish, NOW)).isTrue();
        cards.finish(paused, SendResult.unknown("LATE"), true, NOW);
        cards.finish(finish, SendResult.accepted(null), true, NOW);
        assertThat(cards.card(route).state()).isEqualTo(State.FINALIZED);
        assertThat(cards.card(route).receipt()).isEqualTo("kept-carrier");
        assertThat(cards.reserve(route, cards.card(route), Operation.FINAL, "FINAL", NOW, null)).isNull();
    }

    @Test
    void scopedPendingQueryIsExecutableWithoutAnyEligibleDispatch() {
        assertThat(cards.recoveryCandidates(NOW, 0, 4)).isEmpty();
        assertThat(cards.expiredCards(NOW, 0, 4)).isEmpty();
    }

    @Test
    void importsCardAssemblyWithoutResolvingStreamAndAgentProvidersEagerly() {
        new ApplicationContextRunner().withUserConfiguration(DingTalkCardConfiguration.class)
                .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .withBean(ImProviderStore.class, () -> mock(ImProviderStore.class))
                .withBean(ImProviderAdapter.Transport.class, () -> mock(ImProviderAdapter.Transport.class))
                .withBean(ImApplicationPolicy.class, () -> mock(ImApplicationPolicy.class))
                .withBean(ImIdentityPort.class, () -> mock(ImIdentityPort.class))
                .withBean(ImProviderJobScheduler.class, () -> mock(ImProviderJobScheduler.class))
                .withBean("imClock", ImClock.class, () -> new ImClock(Clock.systemUTC()))
                .withBean("imTransactions", ImTransactions.class, () -> new ImTransactions(transactions))
                .run(context -> assertThat(context).hasSingleBean(DingTalkCardDelivery.class));
    }

    private static Route route(ImScope scope, Long dispatch) {
        return new Route(scope, dispatch, 401L, 501L, 601L, 701L, null, 801L, 901L, 1001L,
                "fixture-reference", 2, 1, "fixture.template", "RUNNING", "BOT", true, false, false);
    }
}
