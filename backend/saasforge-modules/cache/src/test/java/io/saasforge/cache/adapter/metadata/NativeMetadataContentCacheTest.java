package io.saasforge.cache.adapter.metadata;

import io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer;
import io.saasforge.cache.adapter.transaction.SpringCacheReadGuard;
import io.saasforge.cache.core.CacheDataScope;
import io.saasforge.cache.core.CacheLoadCoordinator;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.DefaultCacheGateway;
import io.saasforge.cache.core.ResolvedCachePolicy;
import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NativeMetadataContentCacheTest {
    private final Clock clock = Clock.systemUTC();
    private final CacheLoadCoordinator loads = new CacheLoadCoordinator(4, Duration.ofSeconds(2));
    private CacheMode mode = CacheMode.LOCAL;
    private final DefaultCacheGateway gateway = new DefaultCacheGateway("test",
            (scene, scope) -> new ResolvedCachePolicy(mode == CacheMode.OFF ? CachePolicy.off()
                    : new CachePolicy(mode, Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ZERO,
                            100, 1048576, 262144, true), mode.name()),
            new CaffeineCacheLayer(clock, 1048576), null, loads, new SpringCacheReadGuard(), clock);
    private final NativeMetadataContentCache cache = new NativeMetadataContentCache(gateway);
    private final NativeMetadataContentDefinition<Row> definition = NativeMetadataContentDefinition.create(
            "TEST", "测试正文", List.of(new MetadataBodyField<>("body", Row::body, Row::body)), Row::reference);
    private final AtomicInteger headers = new AtomicInteger();
    private final AtomicInteger bodies = new AtomicInteger();
    private final AtomicInteger direct = new AtomicInteger();
    private List<Row> source = List.of(new Row(1L, null, 10L, "1", "ENABLED", "original"));

    @AfterEach void cleanup() { TransactionSynchronizationManager.clear(); loads.close(); }

    @Test void warmReadRetainsFreshStatusAndNeverSharesMutableRow() {
        var first = read(CacheDataScope.app(1L));
        first.getFirst().body("caller mutation");
        source.getFirst().status = "DISABLED";
        var second = read(CacheDataScope.app(1L));
        assertThat(second.getFirst().status).isEqualTo("DISABLED");
        assertThat(second.getFirst().body).isEqualTo("original");
        assertThat(headers).hasValue(2); assertThat(bodies).hasValue(1); assertThat(direct).hasValue(0);
    }

    @Test void bulkColdReadLoadsSelectedBodiesOnceAndWarmReadsOnlyHeaders() {
        source = List.of(new Row(1L, null, 10L, "1", "ENABLED", "first"),
                new Row(1L, null, 11L, "1", "ENABLED", "second"));
        assertThat(read(CacheDataScope.app(1L))).extracting(Row::body).containsExactly("first", "second");
        assertThat(read(CacheDataScope.app(1L))).extracting(Row::body).containsExactly("first", "second");
        assertThat(bodies).hasValue(1); assertThat(headers).hasValue(2);
    }

    @Test void ownersAndActualRevisionsCannotReuseAnotherBody() {
        for (Row row : List.of(new Row(1L, null, 10L, "1", "ENABLED", "app-one"),
                new Row(2L, null, 10L, "1", "ENABLED", "app-two"),
                new Row(1L, 3L, 10L, "1", "ENABLED", "tenant-three"),
                new Row(1L, 4L, 10L, "1", "ENABLED", "tenant-four"),
                new Row(null, null, 10L, "1", "ENABLED", "global"),
                new Row(1L, null, 10L, "2", "ENABLED", "new revision"))) {
            source = List.of(row);
            assertThat(read(NativeMetadataContentCache.scope(row.reference())).getFirst().body).isEqualTo(row.body);
        }
        assertThat(bodies).hasValue(6);
    }

    @Test void offAndWriteTransactionsUseSingleOriginalQueryWithoutWarming() {
        mode = CacheMode.OFF; assertThat(read(CacheDataScope.app(1L)).getFirst().body).isEqualTo("original");
        mode = CacheMode.LOCAL; TransactionSynchronizationManager.setActualTransactionActive(true);
        read(CacheDataScope.app(1L)); read(CacheDataScope.app(1L));
        assertThat(direct).hasValue(3); assertThat(headers).hasValue(0); assertThat(bodies).hasValue(0);
        TransactionSynchronizationManager.clear(); read(CacheDataScope.app(1L));
        assertThat(bodies).hasValue(1);
    }

    @Test void readOnlyMissKeepsCallingThreadAndWarmContentWorks() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
        Thread thread = Thread.currentThread();
        var first = cache.readAll(definition, CacheDataScope.app(1L), this::full, this::headers, refs -> {
            assertThat(Thread.currentThread()).isSameAs(thread);
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            return bodies(refs);
        });
        assertThat(first.getFirst().body).isEqualTo("original"); read(CacheDataScope.app(1L));
        assertThat(bodies).hasValue(1);
    }

    @Test void revisionRaceCannotFillOldKeyAndRetriesAreBounded() {
        AtomicInteger attempts = new AtomicInteger();
        var result = cache.readAll(definition, CacheDataScope.app(1L), this::full, this::headers, refs -> {
            attempts.incrementAndGet();
            source = List.of(new Row(1L, null, 10L, "2", "ENABLED", "changed"));
            return bodies(refs);
        });
        assertThat(result.getFirst().body).isEqualTo("changed");
        assertThat(attempts).hasValue(2);
        source = List.of(new Row(1L, null, 10L, "1", "ENABLED", "original"));
        assertThat(read(CacheDataScope.app(1L)).getFirst().body).isEqualTo("original");
        assertThat(bodies).hasValue(3);
    }

    @Test void missingExactBodiesAndSourceFailuresNeverBecomeCachedAbsence() {
        assertThat(cache.readAll(definition, CacheDataScope.app(1L), this::full, this::headers,
                refs -> List.of()).getFirst().body).isEqualTo("original");
        assertThat(headers).hasValue(2); assertThat(direct).hasValue(1);
        assertThatThrownBy(() -> cache.readAll(definition, CacheDataScope.app(1L), this::full, this::headers,
                refs -> { throw new IllegalStateException("database unavailable"); })).hasMessage("database unavailable");
        assertThat(read(CacheDataScope.app(1L)).getFirst().body).isEqualTo("original");
        assertThat(bodies).hasValue(1);
    }

    @Test void malformedCachedBodyIsInvalidatedBeforeItCanHydrateAHeader() {
        var reference = source.getFirst().reference();
        var forged = NativeMetadataBody.fromSource(reference.cacheKey(), java.util.Map.of("unexpected", "wrong body"));
        gateway.getOrLoad(definition.scene(), CacheDataScope.app(1L), reference,
                () -> io.saasforge.cache.core.CacheLoadResult.found(forged));
        assertThat(read(CacheDataScope.app(1L)).getFirst().body()).isEqualTo("original");
        assertThat(headers).hasValue(2); assertThat(bodies).hasValue(1);
        read(CacheDataScope.app(1L)); assertThat(bodies).hasValue(1);
    }

    @Test void wrongContentReferenceCannotReuseAnotherOwnersCachedBody() {
        var reference = source.getFirst().reference();
        gateway.getOrLoad(definition.scene(), CacheDataScope.app(1L), reference,
                () -> io.saasforge.cache.core.CacheLoadResult.found(NativeMetadataBody.fromSource("another-reference", java.util.Map.of("body", "wrong body"))));
        assertThat(read(CacheDataScope.app(1L)).getFirst().body()).isEqualTo("original");
        assertThat(headers).hasValue(2); assertThat(bodies).hasValue(1);
    }

    @Test void legitimateOverBudgetBodyReturnsFromSourceWithoutBeingCached() {
        String oversized = "x".repeat(262145);
        source = List.of(new Row(1L, null, 10L, "1", "ENABLED", oversized));
        assertThat(read(CacheDataScope.app(1L)).getFirst().body()).isEqualTo(oversized);
        assertThat(read(CacheDataScope.app(1L)).getFirst().body()).isEqualTo(oversized);
        assertThat(bodies).hasValue(2); assertThat(headers).hasValue(2); assertThat(direct).hasValue(0);
    }

    @Test void nativeIntegrityEnvelopeUsesANewCodecIdentityWithoutChangingSharedDefaults() {
        var reference = source.getFirst().reference();
        var oldScene = io.saasforge.cache.core.CacheSceneDefinition.metadataContent(definition.scene().code(),
                MetadataContentReference::cacheKey, new io.saasforge.cache.adapter.serialization.JsonValueCodec<>(NativeMetadataBody.class), 1048576);
        assertThat(oldScene.codecVersion()).isEqualTo(1);
        assertThat(definition.scene().codecVersion()).isEqualTo(2);
        assertThat(io.saasforge.cache.core.CacheAddress.of("test", definition.scene(), CacheDataScope.app(1L), reference, "LOCAL"))
                .isNotEqualTo(io.saasforge.cache.core.CacheAddress.of("test", oldScene, CacheDataScope.app(1L), reference, "LOCAL"));
        assertThat(definition.scene().defaultPolicy()).isEqualTo(oldScene.defaultPolicy());
    }

    @Test void corruptedNumericValueInValidOuterJsonRecoversBeforeHydration() throws Exception {
        source = List.of(new Row(1L, null, 10L, "1", "ENABLED", "42"));
        var numeric = NativeMetadataContentDefinition.create("TEST", "Numeric body",
                List.of(new MetadataBodyField<Row>("body", Row::body,
                        (row, value) -> row.body(Long.valueOf(value).toString()))), Row::reference);
        injectTransportCorruption(numeric, "broken");
        assertThat(readWith(numeric).getFirst().body()).isEqualTo("42");
        assertThat(headers).hasValue(2); assertThat(bodies).hasValue(1);
        assertThat(readWith(numeric).getFirst().body()).isEqualTo("42");
        assertThat(bodies).hasValue(1);
    }

    @Test void corruptedNestedJsonRecoversBeforeOwnerConversionOutsideHelper() throws Exception {
        source = List.of(new Row(1L, null, 10L, "1", "ENABLED", "{\"healthy\":true}"));
        injectTransportCorruption(definition, "{broken");
        var mapper = new tools.jackson.databind.json.JsonMapper();
        assertThat(mapper.readTree(readWith(definition).getFirst().body()).get("healthy").asBoolean()).isTrue();
        assertThat(headers).hasValue(2); assertThat(bodies).hasValue(1);
        assertThat(mapper.readTree(readWith(definition).getFirst().body()).get("healthy").asBoolean()).isTrue();
        assertThat(bodies).hasValue(1);
    }

    @Test void invalidAuthoritativeNumericAndJsonStillPropagate() {
        var numeric = NativeMetadataContentDefinition.create("TEST", "Numeric body",
                List.of(new MetadataBodyField<Row>("body", Row::body,
                        (row, value) -> row.body(Long.valueOf(value).toString()))), Row::reference);
        source = List.of(new Row(1L, null, 10L, "1", "ENABLED", "broken"));
        assertThatThrownBy(() -> readWith(numeric)).isInstanceOf(NumberFormatException.class);
        source = List.of(new Row(1L, null, 10L, "2", "ENABLED", "{broken"));
        assertThatThrownBy(() -> new tools.jackson.databind.json.JsonMapper()
                .readTree(readWith(definition).getFirst().body())).isInstanceOf(tools.jackson.core.JacksonException.class);
    }

    @Test void corruptEntryRecoveryDoesNotMaskAuthoritativeAccessFailure() throws Exception {
        injectTransportCorruption(definition, "corrupt");
        var failure = new IllegalStateException("exact source unavailable");
        assertThatThrownBy(() -> cache.readAll(definition, CacheDataScope.app(1L), this::full, this::headers,
                refs -> { throw failure; })).isSameAs(failure);
        assertThat(readWith(definition).getFirst().body()).isEqualTo("original");
        assertThat(bodies).hasValue(1);
    }

    private void injectTransportCorruption(NativeMetadataContentDefinition<Row> target, String invalidValue) throws Exception {
        var reference = source.getFirst().reference();
        var mapper = new tools.jackson.databind.json.JsonMapper();
        // Preserve a source-created envelope and all reference/field names; alter one transported value only.
        var outer = (tools.jackson.databind.node.ObjectNode) mapper.readTree(target.scene().valueCodec()
                .encode(target.extract(source.getFirst(), reference)));
        ((tools.jackson.databind.node.ObjectNode) outer.get("fields")).put("body", invalidValue);
        var corrupted = target.scene().valueCodec().decode(mapper.writeValueAsBytes(outer));
        gateway.getOrLoad(target.scene(), CacheDataScope.app(1L), reference,
                () -> io.saasforge.cache.core.CacheLoadResult.found(corrupted));
    }

    private List<Row> readWith(NativeMetadataContentDefinition<Row> target) {
        return cache.readAll(target, CacheDataScope.app(1L), this::full, this::headers, this::bodies);
    }

    private List<Row> read(CacheDataScope scope) { return cache.readAll(definition, scope, this::full, this::headers, this::bodies); }
    private List<Row> full() { direct.incrementAndGet(); return source.stream().map(row -> row.copy(true)).toList(); }
    private List<Row> headers() { headers.incrementAndGet(); return source.stream().map(row -> row.copy(false)).toList(); }
    private List<Row> bodies(List<MetadataContentReference> refs) {
        bodies.incrementAndGet(); return source.stream().map(row -> row.copy(true)).toList();
    }
    private static final class Row {
        private final Long app; private final Long tenant; private final Long id; private final String revision;
        private String status; private String body;
        Row(Long app, Long tenant, Long id, String revision, String status, String body) {
            this.app = app; this.tenant = tenant; this.id = id; this.revision = revision; this.status = status; this.body = body;
        }
        String body() { return body; } void body(String value) { body = value; }
        Row copy(boolean withBody) { return new Row(app, tenant, id, revision, status, withBody ? body : null); }
        MetadataContentReference reference() {
            return new MetadataContentReference(new MetadataIdentity(app == null ? MetadataScope.GLOBAL
                    : tenant == null ? MetadataScope.APP : MetadataScope.TENANT, app, tenant, "TEST", "resource"), id, revision, 1, null, null);
        }
    }
}
