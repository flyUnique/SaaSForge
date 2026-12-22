package io.saasforge.sandbox.adapter.persistence.mybatis;

import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.MybatisSandboxProfileRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProfileEntity;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProfileEntityConverter;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProfileMapper;
import io.saasforge.sandbox.core.scope.SandboxAppMetadataScope;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SandboxNativeMetadataCacheTest {
    private final NativeCacheFixture cacheFixture = new NativeCacheFixture();
    @org.junit.jupiter.api.AfterEach void closeCache() { cacheFixture.close(); }
    @Test void repeatedNativeProfileReadDoesNotReloadUnchangedBody() {
        var mapper = mock(SandboxProfileMapper.class);
        when(mapper.selectNative(any(), org.mockito.ArgumentMatchers.anyBoolean())).thenAnswer(call -> java.util.List.of(profile()));
        when(mapper.selectExactContent(any())).thenAnswer(call -> java.util.List.of(profile()));
        var repository = new MybatisSandboxProfileRepository(mapper, new SandboxProfileEntityConverter(), cacheFixture.cache);
        assertThat(repository.findAppProfileByCodeVersion(new SandboxAppMetadataScope(1L), "standard", 1).orElseThrow().ttl().toSeconds()).isEqualTo(60);
        assertThat(repository.findAppProfileByCodeVersion(new SandboxAppMetadataScope(1L), "standard", 1).orElseThrow().ttl().toSeconds()).isEqualTo(60);
        verify(mapper, times(1)).selectExactContent(any());
        verify(mapper, times(2)).selectNative(any(), org.mockito.ArgumentMatchers.eq(false));
    }
    private static SandboxProfileEntity profile() {
        var row = new SandboxProfileEntity(); row.setId(10L); row.setMetadataScope("APP"); row.setAppId(1L); row.setCode("standard");
        row.setProfileVersion(1); row.setDigest("sha256:" + "a".repeat(64)); row.setTtlSeconds(60L); row.setNetworkAllowed(false);
        row.setBackgroundProcessAllowed(false); row.setEnabled(true); row.setPublishedAt(Instant.EPOCH); row.setVersionNo(0L);
        return row;
    }
}
