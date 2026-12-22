package io.saasforge.metadatachange.core;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicInteger;
import io.saasforge.metadatachange.port.MetadataSnapshotCache;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NativeMetadataVersionSupportTest {
    private final MetadataSnapshotCodec codec = new MetadataSnapshotCodec();
    private final NativeMetadataVersionSupport support = new NativeMetadataVersionSupport("NATIVE",
            Set.of(MetadataScope.APP, MetadataScope.TENANT), codec);
    public record Content(long userId, Long modelId, BigDecimal amount) { }

    @Test void sharedProjectionCacheKeepsLifecycleLiveAndSeparatesFullOwnerAndActualDraftRevision() {
        var cached = new HashMap<MetadataContentReference, MetadataSnapshot>();
        var loads = new AtomicInteger();
        MetadataSnapshotCache cache = (reference, loader) -> cached.computeIfAbsent(reference, ignored -> {
            loads.incrementAndGet();
            return loader.get();
        });
        var caching = new NativeMetadataVersionSupport("NATIVE", Set.of(MetadataScope.APP, MetadataScope.TENANT, MetadataScope.GLOBAL),
                new MetadataSnapshotCodec(MetadataSnapshotCodec.DEFAULT_MAXIMUM_BYTES, cache));
        var app = new MetadataIdentity(MetadataScope.APP, 2L, "NATIVE", "same");
        var published = caching.revision(app, 10L, 1L, null, Instant.EPOCH, "PUBLISHED", true, "10:1:raw", 1, Map.of("title", "one"));
        var archived = caching.revision(app, 10L, 1L, null, Instant.EPOCH, "ARCHIVED", false, "10:1:raw", 1, Map.of("title", "one"));
        assertThat(archived.snapshot()).isSameAs(published.snapshot());
        assertThat(archived.lifecycle()).isEqualTo("ARCHIVED");
        assertThat(archived.effective()).isFalse();
        caching.revision(app, 10L, 1L, null, Instant.EPOCH, "DRAFT", false, "10:2:changed", 1, Map.of("title", "changed"));
        for (var identity : List.of(new MetadataIdentity(MetadataScope.APP, 3L, "NATIVE", "same"),
                new MetadataIdentity(MetadataScope.TENANT, 2L, 9L, "NATIVE", "same"),
                new MetadataIdentity(MetadataScope.TENANT, 2L, 10L, "NATIVE", "same"),
                new MetadataIdentity(MetadataScope.GLOBAL, null, "NATIVE", "same"))) {
            caching.revision(identity, 10L, 1L, null, Instant.EPOCH, "PUBLISHED", true, "10:1:raw", 1, Map.of("title", "one"));
        }
        assertThat(loads).hasValue(6);
    }

    @Test void explicitProjectionKeepsNestedLongIdsAndDecimalPrecision() {
        var fields = Map.of("id", 9007199254740993L, "content", Map.of("referenceId", 2102946655291572226L),
                "amount", new BigDecimal("12345678901234567890.1234567890123456789"));
        assertThat(support.snapshot(1, fields).canonicalJson()).isEqualTo("{\"amount\":12345678901234567890.1234567890123456789,\"content\":{\"referenceId\":\"2102946655291572226\"},\"id\":\"9007199254740993\"}");
        var content = new Content(9007199254740993L, 2102946655291572226L, new BigDecimal("0.1234567890123456789"));
        assertThat(support.snapshot(1, Map.of("content", codec.contentValue(content))).canonicalJson())
                .isEqualTo("{\"content\":{\"amount\":0.1234567890123456789,\"modelId\":\"2102946655291572226\",\"userId\":\"9007199254740993\"}}");
        assertThat(support.snapshot(1, Map.of("content", content)).canonicalJson())
                .isEqualTo("{\"content\":{\"amount\":0.1234567890123456789,\"modelId\":\"2102946655291572226\",\"userId\":\"9007199254740993\"}}");
    }
    @Test void nativeFactsDoNotInferAuditOrPublicationFromTheLatestEditingVersion() {
        var identity = new MetadataIdentity(MetadataScope.APP, 2L, "NATIVE", "one");
        var draft = support.revision(identity, 202L, 2, null, null, "DRAFT", false, "native:202:3", 1, Map.of("title", "edited"));
        var published = support.revision(identity, 101L, 1, 42L, Instant.EPOCH, "PUBLISHED", true, "native:101:1", 1, Map.of("title", "published"));
        assertThat(draft.effective()).isFalse();
        assertThat(published.effective()).isTrue();
        assertThat(draft.changedBy()).isNull();
        assertThat(draft.changedAt()).isNull();
        assertThat(draft.entryAppId()).isNull();
        assertThat(draft.entryTenantId()).isNull();
        assertThat(draft.operation()).isNull();
        assertThat(draft.contentRevision()).isEqualTo("native:202:3");
        var editedAgain = support.revision(identity, 202L, 2, null, null, "DRAFT", false, "native:202:4", 1, Map.of("title", "changed"));
        assertThat(editedAgain.contentRevision()).isNotEqualTo(draft.contentRevision());
        assertThat(editedAgain.snapshot().digest()).isNotEqualTo(draft.snapshot().digest());
    }
    @Test void nativeValidationRejectsWrongResourceScopeTenantIdsAndPagination() {
        var context = new SecurityContext(new TenantContext(9L, "t", "ADMIN", "Tenant", 1),
                new AppContext(2L, "app", "App", 1), new SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "test");
        support.requireReadContext(context, new MetadataIdentity(MetadataScope.TENANT, 2L, 9L, "NATIVE", "one"));
        assertThatThrownBy(() -> support.requireReadContext(context, new MetadataIdentity(MetadataScope.TENANT, 2L, 10L, "NATIVE", "one")))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThatThrownBy(() -> support.requireReadContext(context, new MetadataIdentity(MetadataScope.APP, 2L, "OTHER", "one")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> support.requireReadContext(context, new MetadataIdentity(MetadataScope.GLOBAL, null, "NATIVE", "one")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(NativeMetadataVersionSupport.requirePage(3, 20)).isEqualTo(40);
        assertThatThrownBy(() -> NativeMetadataVersionSupport.requirePage(0, 20)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> NativeMetadataVersionSupport.requirePage(100001, 20)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> NativeMetadataVersionSupport.requirePage(1, 101)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> NativeMetadataVersionSupport.requireRevisionId(0L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> NativeMetadataVersionSupport.requireRevisionId(null)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void explicitNestedJsonRemainsCanonicalBoundedAndNeverExecutesTypeMarkers() {
        assertThat(support.snapshot(1, Map.of("content", codec.jsonValue("{\"z\":null,\"a\":[true,1.25]}"))).canonicalJson())
                .isEqualTo("{\"content\":{\"a\":[true,1.25],\"z\":null}}");
        var small = new NativeMetadataVersionSupport("NATIVE", Set.of(MetadataScope.APP), new MetadataSnapshotCodec(32));
        assertThatThrownBy(() -> small.snapshot(1, Map.of("text", "x".repeat(32)))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> codec.jsonValue("[".repeat(129) + "null" + "]".repeat(129))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> codec.jsonValue("{\"x\":1,\"x\":2}")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> codec.jsonValue("{} {}")).isInstanceOf(IllegalArgumentException.class);
        assertThat(codec.jsonValue("{\"@class\":\"java.lang.Runtime\"}").get("@class").textValue()).isEqualTo("java.lang.Runtime");
    }
}
