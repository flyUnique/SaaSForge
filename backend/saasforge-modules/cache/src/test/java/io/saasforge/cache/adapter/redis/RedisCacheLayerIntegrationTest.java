package io.saasforge.cache.adapter.redis;

import io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer;
import io.saasforge.cache.core.CacheAddress;
import io.saasforge.cache.core.CacheEntry;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CacheNodeStatus;
import io.saasforge.cache.core.CachePolicy;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.redisson.config.Config;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class RedisCacheLayerIntegrationTest {
    @Container static final GenericContainer<?> REDIS = new StableRedisContainer();
    /** Docker reassigns an ephemeral host binding on restart; pin the fixture endpoint for reconnect testing. */
    static final class StableRedisContainer extends GenericContainer<StableRedisContainer> {
        StableRedisContainer() {
            super("redis:7-alpine");
            try (var socket = new java.net.ServerSocket(0)) { addFixedExposedPort(socket.getLocalPort(), 6379); }
            catch (java.io.IOException failure) { throw new IllegalStateException(failure); }
        }
    }
    static RedissonClient client;
    static RedisCacheLayer layer;
    static final CacheAddress KEY = new CacheAddress("a".repeat(64), "fixture");
    static final CachePolicy POLICY = new CachePolicy(CacheMode.TIERED, Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ZERO, 100, 1048576, 1024, true);
    static final Duration MARKER = Duration.ofMinutes(1);
    @BeforeAll static void setup() {
        var config = new Config(); config.useSingleServer().setAddress("redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
        client = Redisson.create(config); layer = new RedisCacheLayer(client, Clock.systemUTC());
    }
    @BeforeEach void reset() { client.getKeys().flushdb(); }
    @AfterAll static void close() { if (client != null) client.shutdown(); }
    @Test void missingGenerationNeverAcceptsOldLoadAndInvalidationRejectsIt() {
        var token = layer.read(KEY, POLICY, MARKER).generation();
        client.getBucket(RedisCacheKeyCodec.generation(KEY), StringCodec.INSTANCE).delete();
        assertThat(layer.putIfCurrent(KEY, token, entry(), POLICY, MARKER, Duration.ofSeconds(30))).isFalse();
        var next = layer.read(KEY, POLICY, MARKER).generation(); assertThat(next).isNotEqualTo(token);
        assertThat(layer.putIfCurrent(KEY, next, entry(), POLICY, MARKER, Duration.ofSeconds(30))).isTrue();
        layer.invalidate(KEY, POLICY, MARKER);
        assertThat(layer.read(KEY, POLICY, MARKER).entry()).isNull();
        assertThat(layer.putIfCurrent(KEY, next, entry(), POLICY, MARKER, Duration.ofSeconds(30))).isFalse();
    }
    @Test void payloadIsBoundedCheckedAndSharesHashTagWithGeneration() {
        var token = layer.read(KEY, POLICY, MARKER).generation();
        assertThat(layer.putIfCurrent(KEY, token, entry(), POLICY, MARKER, Duration.ofSeconds(30))).isTrue();
        assertThat(layer.read(KEY, POLICY, MARKER).entry().bytes()).containsExactly((byte) 42);
        client.getBucket(RedisCacheKeyCodec.data(KEY), StringCodec.INSTANCE).set("invalid-json");
        assertThat(layer.read(KEY, POLICY, MARKER).entry()).isNull();
        client.getBucket(RedisCacheKeyCodec.data(KEY), StringCodec.INSTANCE).set("x".repeat(1600000));
        assertThat(layer.read(KEY, POLICY, MARKER).entry()).isNull();
        assertThat(RedisCacheKeyCodec.data(KEY)).contains("{" + KEY.digest() + "}");
        assertThat(RedisCacheKeyCodec.generation(KEY)).contains("{" + KEY.digest() + "}");
    }
    @Test void backfillKeepsOriginalHardExpiry() {
        Instant observed = Instant.now().minusSeconds(25);
        var entry = new CacheEntry(true, new byte[]{42}, observed, observed.plusSeconds(30), 1);
        var local = new CaffeineCacheLayer(Clock.systemUTC(), 1048576);
        var token = layer.read(KEY, POLICY, MARKER).generation();
        layer.putIfCurrent(KEY, token, entry, POLICY, MARKER, Duration.ofSeconds(30));
        var localToken = local.read(KEY, POLICY, MARKER).generation();
        var remote = layer.read(KEY, POLICY, MARKER).entry();
        local.putIfCurrent(KEY, localToken, remote, POLICY, MARKER, POLICY.localTtl());
        assertThat(local.read(KEY, POLICY, MARKER).entry().hardExpiresAt()).isEqualTo(entry.hardExpiresAt());
        assertThat(client.getBucket(RedisCacheKeyCodec.data(KEY)).remainTimeToLive()).isBetween(1L, 5000L);
    }
    @Test void twoNodesShareL2AndInvalidateBothLocalCaches() throws Exception {
        var localA = new CaffeineCacheLayer(Clock.systemUTC(), 1048576);
        var localB = new CaffeineCacheLayer(Clock.systemUTC(), 1048576);
        var secondConfig = new Config();
        secondConfig.useSingleServer().setAddress("redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
        var secondClient = Redisson.create(secondConfig);
        var clearsA = new java.util.concurrent.atomic.AtomicInteger();
        var clearsB = new java.util.concurrent.atomic.AtomicInteger();
        try (var busA = new RedisInvalidationBus(client, "test", () -> { localA.clear(); clearsA.incrementAndGet(); });
             var busB = new RedisInvalidationBus(secondClient, "test", () -> { localB.clear(); clearsB.incrementAndGet(); });
             var loadsA = new io.saasforge.cache.core.CacheLoadCoordinator(4, Duration.ofSeconds(2));
             var loadsB = new io.saasforge.cache.core.CacheLoadCoordinator(4, Duration.ofSeconds(2))) {
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> clearsA.get() > 0 && clearsB.get() > 0);
            var scene = new io.saasforge.cache.core.CacheSceneDefinition<String, String>("test-content", java.util.Set.of(CacheMode.values()), 1,
                    key -> key, new io.saasforge.cache.adapter.serialization.JsonValueCodec<>(String.class), false, Duration.ofMinutes(5), 1000, 1048576, 1024, CachePolicy.off(), false);
            io.saasforge.cache.core.CachePolicyResolver resolver = (code, scope) -> new io.saasforge.cache.core.ResolvedCachePolicy(POLICY, "g1");
            var a = new io.saasforge.cache.core.DefaultCacheGateway("test", resolver, localA, layer, loadsA, () -> true, Clock.systemUTC(), busA::publish);
            var b = new io.saasforge.cache.core.DefaultCacheGateway("test", resolver, localB, new RedisCacheLayer(secondClient, Clock.systemUTC()), loadsB, () -> true, Clock.systemUTC(), busB::publish);
            var scope = io.saasforge.cache.core.CacheDataScope.app(2L);
            var calls = new java.util.concurrent.atomic.AtomicInteger();
            java.util.function.Supplier<io.saasforge.cache.core.CacheLoadResult<String>> source = () -> io.saasforge.cache.core.CacheLoadResult.found("value-" + calls.incrementAndGet());
            assertThat(a.getOrLoad(scene, scope, "one", source).value()).isEqualTo("value-1");
            assertThat(b.getOrLoad(scene, scope, "one", source).origin()).isEqualTo(io.saasforge.cache.core.CacheRead.Origin.L2);
            assertThat(b.getOrLoad(scene, scope, "one", source).origin()).isEqualTo(io.saasforge.cache.core.CacheRead.Origin.L1);
            int beforeA = clearsA.get(), beforeB = clearsB.get();
            a.invalidate(scene, scope, "one");
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> clearsA.get() > beforeA && clearsB.get() > beforeB);
            assertThat(b.getOrLoad(scene, scope, "one", source).value()).isEqualTo("value-2");
            assertThat(calls).hasValue(2);
        } finally { secondClient.shutdown(); }
    }
    @Test void redisRestartResubscriptionClearsLocalAndOldNodeEvidenceExpires() {
        var local = new CaffeineCacheLayer(Clock.systemUTC(), 1048576);
        var clears = new java.util.concurrent.atomic.AtomicInteger();
        try (var bus = new RedisInvalidationBus(client, "restart", () -> { local.clear(); clears.incrementAndGet(); })) {
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> clears.get() > 0);
            var token = local.read(KEY, POLICY, MARKER).generation();
            local.putIfCurrent(KEY, token, entry(), POLICY, MARKER, Duration.ofSeconds(30));
            int before = clears.get();
            REDIS.getDockerClient().restartContainerCmd(REDIS.getContainerId()).withTimeout(1).exec();

            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(15)).until(() -> clears.get() > before);
            assertThat(local.read(KEY, POLICY, MARKER).entry()).isNull();
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                    client.getBucket("restart-ready", StringCodec.INSTANCE).set("ready"));
            var observedAt = Instant.now();
            var clock = Clock.fixed(observedAt, ZoneOffset.UTC);
            var ttl = Duration.ofMinutes(1);
            var status = new CacheNodeStatus("node", observedAt, observedAt, true, false, null, Map.of("GLOBAL", 1L));
            var nodes = new RedisCacheNodeStatusStore(client, "test", clock, ttl);
            nodes.write(status);
            assertThat(nodes.readFresh()).containsExactly(status);

            var laterReader = new RedisCacheNodeStatusStore(client, "test", Clock.offset(clock, ttl), ttl);
            assertThat(laterReader.readFresh()).isEmpty();
        }
    }
    private CacheEntry entry() { Instant now = Instant.now(); return new CacheEntry(true, new byte[]{42}, now, now.plusSeconds(30), 1); }
}
