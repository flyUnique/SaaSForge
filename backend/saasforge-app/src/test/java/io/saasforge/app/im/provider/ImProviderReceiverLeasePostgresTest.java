package io.saasforge.app.im.provider;

import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImScope;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

@Testcontainers(disabledWithoutDocker = true)
class ImProviderReceiverLeasePostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private static final Instant NOW = Instant.parse("2026-11-29T03:00:00Z");
    private static final Instant LEASE_END = NOW.plusSeconds(90);
    private static final Instant NEXT_END = LEASE_END.plusSeconds(90);
    private static final String TOKEN = "fixture-upstream-token";
    private static JdbcTemplate jdbc;
    private static TransactionTemplate transactions;
    private ImProviderStore store;
    private ImChannel first;
    private ImProviderStore.Key firstKey;
    private ImProviderStore.Key otherKey;

    @BeforeAll
    static void schema() {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(source);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
    }

    @BeforeEach
    void channels() {
        jdbc.execute("truncate table im_provider_channel, im_provider_runtime");
        store = new ImProviderStore(jdbc, null, new JsonMapper(), () -> null, transactions);
        first = channel(new ImScope(8L, 11L));
        var other = channel(new ImScope(8L, 12L));
        firstKey = ImProviderStore.Key.of(first);
        otherKey = ImProviderStore.Key.of(other);
        store.insert(first, "wechat", config(firstKey), Set.of());
        store.insert(other, "wechat", config(otherKey), Set.of());
    }

    @Test
    void reconfigurationKeepsTheLiveReceiverReservationUntilThatWorkerExits() {
        acquire(firstKey, "first", NOW, LEASE_END);
        reserve(firstKey, "first", NOW);
        acquire(otherKey, "other", NOW, NEXT_END);

        transactions.executeWithoutResult(tx -> store.update(first, "wechat", config(firstKey), Set.of("new-group"), 1));
        assertThat(store.state(firstKey).leaseToken()).isEqualTo("first");
        assertConflict(otherKey, "other", NOW.plusSeconds(1));
        assertThat(reservation(firstKey)).isNotBlank();

        store.release(firstKey, "first", NOW.plusSeconds(2), null);
        reserve(otherKey, "other", NOW.plusSeconds(2));
        assertThat(reservation(firstKey)).isNull();
        assertThat(reservation(otherKey)).isNotBlank();
    }

    @Test
    void anExpiredReceiverReservationCanMoveAcrossAppsWithoutAWorkerRelease() {
        acquire(firstKey, "first", NOW, LEASE_END);
        reserve(firstKey, "first", NOW);
        acquire(otherKey, "other", NOW, NEXT_END);

        reserve(otherKey, "other", LEASE_END);
        assertThat(reservation(firstKey)).isNull();
        assertThat(reservation(otherKey)).isNotBlank();
    }

    @Test
    void lateReleaseCannotClearTheReplacementLeaseReservation() {
        acquire(firstKey, "first", NOW, LEASE_END);
        reserve(firstKey, "first", NOW);
        acquire(firstKey, "replacement", LEASE_END, NEXT_END);
        assertThat(reservation(firstKey)).isNull();
        reserve(firstKey, "replacement", LEASE_END);
        store.release(firstKey, "first", LEASE_END.plusSeconds(1), null);

        acquire(otherKey, "other", LEASE_END, NEXT_END);
        assertConflict(otherKey, "other", LEASE_END.plusSeconds(1));
        assertThat(store.state(firstKey).leaseToken()).isEqualTo("replacement");
        assertThat(reservation(firstKey)).isNotBlank();
    }

    @Test
    void anExpiryReclaimWaitsForAConcurrentRenewalAndKeepsTheRenewedReservation() throws Exception {
        acquire(firstKey, "first", NOW, LEASE_END);
        reserve(firstKey, "first", NOW);
        acquire(otherKey, "other", NOW, NEXT_END);

        try (var workers = Executors.newSingleThreadExecutor()) {
            var contender = transactions.execute(tx -> {
                assertThat(store.renew(firstKey, "first", LEASE_END.minusSeconds(1), NEXT_END)).isTrue();
                int renewer = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
                var pending = workers.submit(() -> assertConflict(otherKey, "other", LEASE_END));
                await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
                    assertThat(pending.isDone()).isFalse();
                    assertThat(jdbc.queryForObject("""
                            select count(*) from pg_stat_activity where ?=any(pg_blocking_pids(pid))
                            """, Integer.class, renewer)).isPositive();
                });
                return pending;
            });
            contender.get(10, TimeUnit.SECONDS);
        }
        assertThat(reservation(firstKey)).isNotBlank();
        assertThat(reservation(otherKey)).isNull();
    }

    private void assertConflict(ImProviderStore.Key key, String lease, Instant now) {
        assertThatThrownBy(() -> reserve(key, lease, now)).isInstanceOfSatisfying(ImException.class,
                denied -> assertThat(denied.code()).isEqualTo("IM_PROVIDER_ACCOUNT_IN_USE"));
    }

    private void acquire(ImProviderStore.Key key, String lease, Instant now, Instant end) {
        assertThat(store.acquire(key, lease, now, end)).isTrue();
    }

    private void reserve(ImProviderStore.Key key, String lease, Instant now) {
        store.reserveReceiver(store.find(key), config(key), lease, now);
    }

    private String reservation(ImProviderStore.Key key) {
        return jdbc.queryForObject("""
                select receiver_credential_digest from im_provider_channel
                where tenant_id=? and source_app_id=? and channel_id=?
                """, String.class, key.scope().tenantId(), key.scope().sourceAppId(), key.channelId());
    }

    private static ImProviderAdapter.Config config(ImProviderStore.Key key) {
        return new ImProviderAdapter.Config("account-" + key.scope().sourceAppId(), ImProviderAdapter.Mode.POLLING,
                Map.of(), Map.of("bot_token", TOKEN));
    }

    private static ImChannel channel(ImScope scope) {
        return new ImChannel(50L, scope.tenantId(), scope.sourceAppId(), "fixture-" + scope.sourceAppId(),
                ImChannelType.PROVIDER, ImChannelStatus.ACTIVE, 20L, "main", null, false, 4L, 4L, NOW, NOW, 0);
    }
}
