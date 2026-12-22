package io.saasforge.iam.adapter.persistence.mybatis.initialization;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.adapter.transaction.SpringCacheReadGuard;
import io.saasforge.cache.core.CacheLoadCoordinator;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.DefaultCacheGateway;
import io.saasforge.cache.core.ResolvedCachePolicy;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationVersionStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class IamInitializationRuntimeCacheTest {
    @Test
    void standaloneExactReadsAlsoRejectMissingTemplateIdentityBeforeAnySql() {
        var versions = mock(IamTenantAppInitializationTemplateVersionMapper.class);
        var repository = new MybatisPlusIamTenantAppInitializationRepository(mock(IamTenantAppInitializationTemplateMapper.class),
                versions, mock(IamTenantAppInitializationExecutionMapper.class), new tools.jackson.databind.json.JsonMapper(), mock(IamInitializationPublicationMapper.class));
        assertThatThrownBy(() -> repository.findExactVersion(1L, null, 10L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> repository.pageExactVersions(1L, null, 0, 20)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> repository.listExactVersions(1L, null)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(versions);
    }

    @ParameterizedTest
    @EnumSource(value = CacheMode.class, names = { "LOCAL", "OFF" })
    void exactReadsRejectMissingTemplateIdentityBeforeAnySqlWithInjectedHelper(CacheMode mode) {
        var clock = Clock.systemUTC();
        try (var loads = new CacheLoadCoordinator(4, Duration.ofSeconds(2))) {
            var policy = mode == CacheMode.OFF ? CachePolicy.off() : IamInitializationContent.DEFINITION.scene().defaultPolicy();
            var cache = new NativeMetadataContentCache(new DefaultCacheGateway("iam-test",
                    (scene, scope) -> new ResolvedCachePolicy(policy, "one"),
                    new CaffeineCacheLayer(clock, 1048576), null, loads, new SpringCacheReadGuard(), clock));
            var versions = mock(IamTenantAppInitializationTemplateVersionMapper.class);
            var repository = new MybatisPlusIamTenantAppInitializationRepository(mock(IamTenantAppInitializationTemplateMapper.class),
                    versions, mock(IamTenantAppInitializationExecutionMapper.class), new tools.jackson.databind.json.JsonMapper(), mock(IamInitializationPublicationMapper.class), cache);
            assertThatThrownBy(() -> repository.findExactVersion(1L, null, 10L)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> repository.findExactVersion(1L, 0L, 10L)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> repository.pageExactVersions(1L, null, 0, 20)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> repository.listExactVersions(1L, null)).isInstanceOf(IllegalArgumentException.class);
            verifyNoInteractions(versions);
        }
    }

    @Test void publishedDigestReusesDefinitionButNeverCachesWithdrawalOrAppAdmission() {
        var clock = Clock.systemUTC();
        try (var loads = new CacheLoadCoordinator(4, Duration.ofSeconds(2))) {
            var cache = new NativeMetadataContentCache(new DefaultCacheGateway("iam-test",
                    (scene, scope) -> new ResolvedCachePolicy(IamInitializationContent.DEFINITION.scene().defaultPolicy(), "one"),
                    new CaffeineCacheLayer(clock, 1048576), null, loads, new SpringCacheReadGuard(), clock));
            var versions = mock(IamTenantAppInitializationTemplateVersionMapper.class); var status = new AtomicReference<>("PUBLISHED");
            when(versions.selectVersionDescriptor(1L, 2L, 10L)).thenAnswer(call -> row(1L, status.get(), false));
            when(versions.selectVersionDescriptor(3L, 2L, 10L)).thenReturn(null);
            when(versions.selectExactContent(any())).thenAnswer(call -> List.of(row(1L, status.get(), true)));
            var repository = new MybatisPlusIamTenantAppInitializationRepository(mock(IamTenantAppInitializationTemplateMapper.class),
                    versions, mock(IamTenantAppInitializationExecutionMapper.class), new tools.jackson.databind.json.JsonMapper(), mock(IamInitializationPublicationMapper.class), cache);
            assertThat(repository.findExactVersion(1L, 2L, 10L).orElseThrow().status()).isEqualTo(IamTenantAppInitializationVersionStatus.PUBLISHED);
            repository.findExactVersion(1L, 2L, 10L);
            status.set("DISABLED");
            assertThat(repository.findExactVersion(1L, 2L, 10L).orElseThrow().status()).isEqualTo(IamTenantAppInitializationVersionStatus.DISABLED);
            assertThat(repository.findExactVersion(3L, 2L, 10L)).isEmpty();
            verify(versions, times(1)).selectExactContent(any()); verify(versions, times(3)).selectVersionDescriptor(1L, 2L, 10L);
        }
    }

    private static IamTenantAppInitializationTemplateVersionEntity row(Long app, String status, boolean content) {
        var row = new IamTenantAppInitializationTemplateVersionEntity(); row.setId(10L); row.setAppId(app); row.setTemplateId(2L);
        row.setVersionNo(1L); row.setStatus(status); row.setCreatedByType("SYS_USER"); row.setCreatedById(4L);
        row.setCreatedAt(Instant.EPOCH); row.setPublishedAt(Instant.EPOCH); row.setPublicationDigest("a".repeat(64));
        if (content) {
            row.setRoleDefinitions("[]"); row.setDataScopeDefinitions("[]"); row.setRolePermissionGrants("[]"); row.setRoleDataScopeGrants("[]");
        }
        return row;
    }
}
