package io.saasforge.app.metadatachange.adapter;

import io.saasforge.app.metadatachange.adapter.exchange.ExchangeQueryMetadataVersionProvider;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.domain.common.CodeVersionExecution;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataSnapshot;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ExchangeCodeMetadataVersionProviderTest {
    @Test
    void retirementAtTheSameInstantCannotReuseThePublicationProjection() {
        var published = ExchangeQueryVersion.publishedCode(111L, 101L, 1, "select id from sample", QueryDataScope.PLATFORM,
                201L, 211L, "a".repeat(64), null, "{}", "[]", 100, 30, Instant.EPOCH,
                CodeVersionExecution.system("deployment:exchange:v1"));
        var archived = published.archive(CodeVersionExecution.administrative(704L, "trace:retire"), Instant.EPOCH);
        var parent = new ExchangeQuery(101L, 2L, "audit-query", MetadataScope.APP, null, 111L, true, Instant.EPOCH, Instant.EPOCH);
        var repository = mock(ExchangeQueryRepository.class);
        when(repository.findAppShared(2L, 101L)).thenReturn(Optional.of(parent));
        when(repository.findExactVersion(2L, null, 101L, 111L)).thenReturn(Optional.of(published), Optional.of(archived));
        var cache = new HashMap<MetadataContentReference, MetadataSnapshot>();
        var codec = new MetadataSnapshotCodec(MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES,
                (reference, loader) -> cache.computeIfAbsent(reference, ignored -> loader.get()));
        var reader = new ExchangeQueryMetadataVersionProvider(repository, codec);
        var context = new SecurityContext(new TenantContext(1L, "admin", "ADMIN", "Admin", 1L),
                new AppContext(2L, "app", "App", 1L), new SecurityActor(PrincipalType.SYS_USER, 704L, "Admin", "INTERNAL"),
                Set.of("SUPER_ADMIN"), Set.of("data-exchange:query:read"), List.of(), "trace:read").withSessionId(77L);
        var identity = new MetadataIdentity(MetadataScope.APP, 2L, null, "EXCHANGE_QUERY", "101");
        var before = reader.get(context, identity, 111L);
        var after = reader.get(context, identity, 111L);
        assertThat(before.changedBy()).isNull();
        assertThat(after.changedBy()).isEqualTo(704L);
        assertThat(after.contentRevision()).isNotEqualTo(before.contentRevision());
        assertThat(after.snapshot().canonicalJson()).contains("trace:retire", "\"actorId\":\"704\"");
        assertThat(cache).hasSize(2);
    }
}
