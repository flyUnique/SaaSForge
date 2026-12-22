package io.saasforge.dataexchange.adapter.datasource.jdbc;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.datasource.ExchangeDataSourceAccessDeniedException;
import io.saasforge.dataexchange.application.port.EncryptedSecret;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceLease;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeSecretCipher;
import io.saasforge.dataexchange.application.port.SecretContext;
import io.saasforge.dataexchange.application.port.SecretPlaintext;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JdbcDataSourceConnectionFactoryTest {

    private static final Long APP_ID = 2L;
    private static final Instant NOW = Instant.parse("2026-07-15T06:00:00Z");

    @Test
    void rechecksExactAccessOnEveryAcquireAndReusesOnlyExactVersionDigestPool() throws Exception {
        try (Fixture fixture = new Fixture()) {
            ExchangeDataSourceVersion version = fixture.publishedVersion(201L, "reporting-one");

            ExchangeDataSourceLease first = fixture.factory.acquire(APP_ID, version, 301L);
            ExchangeDataSourceLease second = fixture.factory.acquire(APP_ID, version, 301L);

            assertEquals(1, fixture.poolFactory.pools.size());
            assertNotSame(first.connection(), second.connection());
            verify(fixture.repository, times(2)).findForAcquisition(APP_ID, 101L);
            verify(fixture.repository, times(2)).findVersionForAcquisition(
                    APP_ID,
                    101L,
                    version.versionId(),
                    version.contentDigest()
            );
            assertTrue(allZero(passwordField(fixture.poolFactory.lastProperties.get())));

            first.close();
            first.close();
            assertThrows(IllegalStateException.class, first::connection);
            assertEquals(1, fixture.poolFactory.pools.getFirst().closedConnections.get());
            assertFalse(fixture.poolFactory.pools.getFirst().closed.get());
            second.close();
        }
    }

    @Test
    void deniesWrongTenantDisabledUngrantAndUnpublishedOrChangedVersionBeforePoolCreation() {
        try (Fixture fixture = new Fixture()) {
            ExchangeDataSourceVersion published = fixture.publishedVersion(201L, "reporting-one");

            assertThrows(
                    ExchangeDataSourceAccessDeniedException.class,
                    () -> fixture.factory.acquire(APP_ID, published, 302L)
            );
            fixture.source.set(fixture.source.get().disable(NOW.plusSeconds(3)));
            assertThrows(
                    ExchangeDataSourceAccessDeniedException.class,
                    () -> fixture.factory.acquire(APP_ID, published, 301L)
            );
            fixture.source.set(platformSource());
            fixture.granted.set(false);
            assertThrows(
                    ExchangeDataSourceAccessDeniedException.class,
                    () -> fixture.factory.acquire(APP_ID, published, 301L)
            );
            verify(fixture.repository).hasActiveGrant(APP_ID, 101L, 301L);

            fixture.granted.set(true);
            fixture.versions.clear();
            assertThrows(
                    ExchangeDataSourceAccessDeniedException.class,
                    () -> fixture.factory.acquire(APP_ID, published, 301L)
            );
            ExchangeDataSourceVersion draft = fixture.draftVersion(202L, "reporting-draft");
            fixture.versions.put(draft.versionId(), draft);
            assertThrows(
                    ExchangeDataSourceAccessDeniedException.class,
                    () -> fixture.factory.acquire(APP_ID, draft, 301L)
            );

            assertTrue(fixture.poolFactory.pools.isEmpty());
        }
    }

    @Test
    void separatesDigestPoolsBoundsIdleReuseAndDrainsActivePoolsOnEvictAndClose() {
        try (Fixture fixture = new Fixture()) {
            fixture.properties.getLimits().setMaxCachedPools(1);
            ExchangeDataSourceVersion firstVersion = fixture.publishedVersion(201L, "reporting-one");
            ExchangeDataSourceLease firstLease = fixture.factory.acquire(APP_ID, firstVersion, 301L);
            TestPool firstPool = fixture.poolFactory.pools.getFirst();

            fixture.factory.evict(firstVersion.versionId());
            assertFalse(firstPool.closed.get());
            firstLease.close();
            assertTrue(firstPool.closed.get());

            ExchangeDataSourceVersion archivedVersion = firstVersion.archive(704L, NOW.plusSeconds(3));
            fixture.versions.put(archivedVersion.versionId(), archivedVersion);
            ExchangeDataSourceLease recreated = fixture.factory.acquire(APP_ID, archivedVersion, 301L);
            TestPool recreatedPool = fixture.poolFactory.pools.get(1);
            recreated.close();
            ExchangeDataSourceVersion secondVersion = fixture.publishedVersion(202L, "reporting-two");
            ExchangeDataSourceLease secondLease = fixture.factory.acquire(APP_ID, secondVersion, 301L);
            TestPool secondPool = fixture.poolFactory.pools.get(2);
            assertTrue(recreatedPool.closed.get());
            assertFalse(secondPool.closed.get());

            fixture.factory.close();
            assertFalse(secondPool.closed.get());
            secondLease.close();
            assertTrue(secondPool.closed.get());
            assertThrows(IllegalStateException.class, () -> fixture.factory.acquire(APP_ID, secondVersion, 301L));
        }
    }

    @Test
    void retiredActivePoolConsumesCapacityUntilItsLastLeaseIsReleased() {
        try (Fixture fixture = new Fixture()) {
            fixture.properties.getLimits().setMaxCachedPools(1);
            ExchangeDataSourceVersion firstVersion = fixture.publishedVersion(201L, "reporting-one");
            ExchangeDataSourceVersion secondVersion = fixture.publishedVersion(202L, "reporting-two");
            ExchangeDataSourceLease firstLease = fixture.factory.acquire(APP_ID, firstVersion, 301L);
            TestPool firstPool = fixture.poolFactory.pools.getFirst();

            fixture.factory.evict(firstVersion.versionId());
            assertFalse(firstPool.closed.get());
            assertThrows(
                    IllegalStateException.class,
                    () -> fixture.factory.acquire(APP_ID, secondVersion, 301L)
            );
            assertEquals(1, fixture.poolFactory.pools.size());

            firstLease.close();
            assertTrue(firstPool.closed.get());
            try (ExchangeDataSourceLease ignored = fixture.factory.acquire(APP_ID, secondVersion, 301L)) {
                assertEquals(2, fixture.poolFactory.pools.size());
            }
        }
    }

    @Test
    void concurrentAcquireAndEvictNeverReuseRetiredPoolOrDoubleRelease() throws Exception {
        try (Fixture fixture = new Fixture()) {
            ExchangeDataSourceVersion version = fixture.publishedVersion(201L, "reporting-one");
            ExecutorService executor = Executors.newFixedThreadPool(2);
            CountDownLatch start = new CountDownLatch(1);
            try {
                Future<?> acquireFuture = executor.submit(() -> {
                    await(start);
                    for (int index = 0; index < 100; index++) {
                        try (ExchangeDataSourceLease lease = fixture.factory.acquire(APP_ID, version, 301L)) {
                            lease.connection();
                        }
                    }
                });
                Future<?> evictFuture = executor.submit(() -> {
                    await(start);
                    for (int index = 0; index < 100; index++) {
                        fixture.factory.evict(version.versionId());
                    }
                });
                start.countDown();
                acquireFuture.get();
                evictFuture.get();
            } finally {
                executor.shutdownNow();
            }
            fixture.factory.evict(version.versionId());
            assertTrue(fixture.poolFactory.pools.stream().allMatch(pool -> pool.closed.get()));
            assertTrue(fixture.poolFactory.pools.stream().allMatch(
                    pool -> pool.acquiredConnections.get() == pool.closedConnections.get()
            ));
        }
    }

    @Test
    void poolConstructionFailureDoesNotExposeConnectionOrCredentialDetails() {
        try (Fixture fixture = new Fixture()) {
            ExchangeDataSourceVersion version = fixture.publishedVersion(201L, "reporting-one");
            fixture.poolFactory.failCreation.set(true);

            IllegalStateException failure = assertThrows(
                    IllegalStateException.class,
                    () -> fixture.factory.acquire(APP_ID, version, 301L)
            );

            assertTrue("JDBC pool creation failed".equals(failure.getMessage()));
            assertTrue(failure.getCause() == null);
        }
    }

    @Test
    void acquiresExactPublishedOrArchivedVersionWhenNewerDraftHasSameDigest() {
        try (Fixture fixture = new Fixture()) {
            ExchangeDataSourceVersion published = fixture.publishedVersion(201L, "reporting-one");
            ExchangeDataSourceVersion newerDraft = fixture.draftVersion(202L, "reporting-one");
            fixture.versions.put(newerDraft.versionId(), newerDraft);

            try (ExchangeDataSourceLease ignored = fixture.factory.acquire(APP_ID, published, 301L)) {
                assertEquals(1, fixture.poolFactory.pools.size());
            }

            fixture.factory.evict(published.versionId());
            ExchangeDataSourceVersion archived = published.archive(704L, NOW.plusSeconds(3));
            fixture.versions.put(archived.versionId(), archived);
            try (ExchangeDataSourceLease ignored = fixture.factory.acquire(APP_ID, archived, 301L)) {
                assertEquals(2, fixture.poolFactory.pools.size());
            }

            assertThrows(
                    ExchangeDataSourceAccessDeniedException.class,
                    () -> fixture.factory.acquire(APP_ID, newerDraft, 301L)
            );
        }
    }

    @Test
    void securityRevokedVersionIsRejectedByConnectionFactory() {
        try (Fixture fixture = new Fixture()) {
            ExchangeDataSourceVersion revoked = fixture.publishedVersion(201L, "reporting-one")
                    .securityRevoke(704L, NOW.plusSeconds(3));
            fixture.versions.put(revoked.versionId(), revoked);

            assertThrows(
                    ExchangeDataSourceAccessDeniedException.class,
                    () -> fixture.factory.acquire(APP_ID, revoked, 301L)
            );
        }
    }

    private static ExchangeDataSource tenantSource() {
        return new ExchangeDataSource(101L, APP_ID, "reporting", MetadataScope.TENANT, 301L, 201L, true, NOW, NOW);
    }

    private static ExchangeDataSource platformSource() {
        return new ExchangeDataSource(101L, APP_ID, "reporting", MetadataScope.APP, null, 201L, true, NOW, NOW);
    }

    private static char[] passwordField(ResolvedJdbcConnectionProperties properties) throws Exception {
        Field field = ResolvedJdbcConnectionProperties.class.getDeclaredField("password");
        field.setAccessible(true);
        return (char[]) field.get(properties);
    }

    private static boolean allZero(char[] value) {
        for (char element : value) {
            if (element != '\0') {
                return false;
            }
        }
        return true;
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    private static final class Fixture implements AutoCloseable {

        private final ExchangeDataSourceRepository repository = mock(ExchangeDataSourceRepository.class);
        private final AtomicReference<ExchangeDataSource> source = new AtomicReference<>(tenantSource());
        private final AtomicBoolean granted = new AtomicBoolean(true);
        private final Map<Long, ExchangeDataSourceVersion> versions = new ConcurrentHashMap<>();
        private final DataExchangeProperties properties = properties();
        private final TestPoolFactory poolFactory = new TestPoolFactory();
        private final JdbcDataSourceConnectionFactory factory;

        private Fixture() {
            when(repository.findForAcquisition(APP_ID, 101L)).thenAnswer(invocation -> Optional.ofNullable(source.get()));
            when(repository.hasActiveGrant(anyLong(), anyLong(), anyLong())).thenAnswer(invocation -> granted.get());
            when(repository.findVersionForAcquisition(anyLong(), anyLong(), anyLong(), anyString())).thenAnswer(
                    invocation -> Optional.ofNullable(versions.get(invocation.<Long>getArgument(2)))
                            .filter(version -> version.contentDigest().equals(invocation.getArgument(3)))
            );
            JdbcConnectionPropertiesResolver resolver = new JdbcConnectionPropertiesResolver(
                    new tools.jackson.databind.json.JsonMapper(),
                    properties,
                    rejectingCipher()
            );
            factory = new JdbcDataSourceConnectionFactory(repository, resolver, properties, poolFactory);
        }

        private ExchangeDataSourceVersion publishedVersion(Long versionId, String database) {
            ExchangeDataSourceVersion version = publish(draftVersion(versionId, database));
            versions.put(version.versionId(), version);
            return version;
        }

        private ExchangeDataSourceVersion draftVersion(Long versionId, String database) {
            return ExchangeDataSourceVersion.draft(
                    versionId,
                    101L,
                    Math.toIntExact(versionId - 200),
                    ExchangeConfigSource.ONLINE,
                    "POSTGRESQL",
                    CredentialMode.CONFIG_REF,
                    "saasforge.data-exchange.sources.reporting-hk",
                    "{}",
                    "{\"maxPoolSize\":2,\"connectionTimeout\":1000}",
                    TenantIsolationMode.DATABASE_POLICY,
                    701L,
                    NOW
            );
        }

        private ExchangeDataSourceVersion publish(ExchangeDataSourceVersion draft) {
            return draft.submit(702L, NOW.plusSeconds(1)).approve(703L, NOW.plusSeconds(2));
        }

        @Override
        public void close() {
            factory.close();
            properties.close();
        }

        private static DataExchangeProperties properties() {
            DataExchangeProperties properties = new DataExchangeProperties();
            properties.getLimits().setMaxCachedPools(4);
            DataExchangeProperties.Source source = new DataExchangeProperties.Source();
            source.setHost("localhost");
            source.setPort(5432);
            source.setDatabase("reporting");
            source.setSslMode("DISABLE");
            source.setUsername("config-user");
            source.setPassword("config-password".toCharArray());
            properties.getSources().put("reporting-hk", source);
            return properties;
        }

        private static ExchangeSecretCipher rejectingCipher() {
            return new ExchangeSecretCipher() {
                @Override
                public EncryptedSecret encrypt(SecretPlaintext plaintext, SecretContext context) {
                    throw new AssertionError("cipher must not be used");
                }

                @Override
                public SecretPlaintext decrypt(EncryptedSecret encryptedSecret, SecretContext context) {
                    throw new AssertionError("cipher must not be used");
                }

                @Override
                public void close() {
                }
            };
        }
    }

    private static final class TestPoolFactory implements JdbcPoolFactory {

        private final List<TestPool> pools = new ArrayList<>();
        private final AtomicReference<ResolvedJdbcConnectionProperties> lastProperties = new AtomicReference<>();
        private final AtomicBoolean failCreation = new AtomicBoolean();

        @Override
        public synchronized JdbcPool create(
                Long versionId,
                ResolvedJdbcConnectionProperties properties
        ) {
            lastProperties.set(properties);
            if (failCreation.get()) {
                throw new IllegalStateException(
                        "jdbc:postgresql://untrusted.internal/private?sslmode=disable config-password"
                );
            }
            TestPool pool = new TestPool();
            pools.add(pool);
            return pool;
        }
    }

    private static final class TestPool implements JdbcPool {

        private final AtomicBoolean closed = new AtomicBoolean();
        private final AtomicInteger acquiredConnections = new AtomicInteger();
        private final AtomicInteger closedConnections = new AtomicInteger();

        @Override
        public Connection connection() throws SQLException {
            if (closed.get()) {
                throw new SQLException("pool is closed");
            }
            acquiredConnections.incrementAndGet();
            Connection connection = mock(Connection.class);
            AtomicBoolean connectionClosed = new AtomicBoolean();
            try {
                when(connection.isClosed()).thenAnswer(invocation -> connectionClosed.get());
                org.mockito.Mockito.doAnswer(invocation -> {
                    if (connectionClosed.compareAndSet(false, true)) {
                        closedConnections.incrementAndGet();
                    }
                    return null;
                }).when(connection).close();
            } catch (SQLException exception) {
                throw new IllegalStateException(exception);
            }
            return connection;
        }

        @Override
        public void close() {
            closed.set(true);
        }
    }
}
