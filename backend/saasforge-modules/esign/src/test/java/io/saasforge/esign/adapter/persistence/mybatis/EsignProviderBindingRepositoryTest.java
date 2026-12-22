package io.saasforge.esign.adapter.persistence.mybatis;

import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignProviderBindingStatus;
import io.saasforge.esign.domain.EsignProviderSealBinding;
import io.saasforge.esign.domain.EsignProviderSubjectBinding;
import io.saasforge.esign.domain.EsignProviderSubjectType;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EsignProviderBindingRepositoryTest {

    @Test
    void queriesActiveBindingsWithinAppAndConvertsRuntimeIds() {
        EsignProviderSubjectBindingMapper subjectMapper = mock(EsignProviderSubjectBindingMapper.class);
        EsignProviderSealBindingMapper sealMapper = mock(EsignProviderSealBindingMapper.class);
        EsignProviderSubjectBindingEntity subjectEntity = subjectEntity();
        EsignProviderSealBindingEntity sealEntity = sealEntity();
        when(subjectMapper.selectActive(1L, "ESIGNBAO", "SIGNER_PROFILE", "1201"))
                .thenReturn(subjectEntity);
        when(sealMapper.selectActive(1L, "ESIGNBAO", 1301L)).thenReturn(sealEntity);
        MybatisPlusEsignProviderBindingRepositories repositories =
                new MybatisPlusEsignProviderBindingRepositories(subjectMapper, sealMapper);

        assertThat(repositories.subjects().findActive(
                1L, EsignProvider.ESIGNBAO, EsignProviderSubjectType.SIGNER_PROFILE, "1201"))
                .get().extracting(EsignProviderSubjectBinding::providerAccountId)
                .isEqualTo("account-1201");
        assertThat(repositories.seals().findActive(1L, EsignProvider.ESIGNBAO, 1301L))
                .get().extracting(EsignProviderSealBinding::providerSealId)
                .isEqualTo("seal-1301");
    }

    @Test
    void updatesUseAppScopeAndOptimisticVersion() {
        EsignProviderSubjectBindingMapper subjectMapper = mock(EsignProviderSubjectBindingMapper.class);
        EsignProviderSealBindingMapper sealMapper = mock(EsignProviderSealBindingMapper.class);
        when(subjectMapper.updateByAppIdAndVersion(any(), org.mockito.ArgumentMatchers.eq(2L))).thenReturn(1);
        when(sealMapper.updateByAppIdAndVersion(any(), org.mockito.ArgumentMatchers.eq(3L))).thenReturn(0);
        MybatisPlusEsignProviderBindingRepositories repositories =
                new MybatisPlusEsignProviderBindingRepositories(subjectMapper, sealMapper);

        assertThat(repositories.subjects().update(subjectBinding(), 2L)).isTrue();
        assertThat(repositories.seals().update(sealBinding(), 3L)).isFalse();
        verify(subjectMapper).updateByAppIdAndVersion(any(), org.mockito.ArgumentMatchers.eq(2L));
        verify(sealMapper).updateByAppIdAndVersion(any(), org.mockito.ArgumentMatchers.eq(3L));
    }

    private static EsignProviderSubjectBinding subjectBinding() {
        return new EsignProviderSubjectBinding(
                99L, 1L, EsignProvider.ESIGNBAO, EsignProviderSubjectType.SIGNER_PROFILE, "1201",
                "account-1201", null, EsignProviderBindingStatus.ACTIVE, Instant.EPOCH, Instant.EPOCH, 3L
        );
    }

    private static EsignProviderSealBinding sealBinding() {
        return new EsignProviderSealBinding(
                100L, 1L, EsignProvider.ESIGNBAO, 1301L, "seal-1301",
                EsignProviderBindingStatus.ACTIVE, Instant.EPOCH, Instant.EPOCH, 4L
        );
    }

    private static EsignProviderSubjectBindingEntity subjectEntity() {
        EsignProviderSubjectBindingEntity entity = new EsignProviderSubjectBindingEntity();
        entity.setId(99L);
        entity.setAppId(1L);
        entity.setProvider("ESIGNBAO");
        entity.setSubjectType("SIGNER_PROFILE");
        entity.setSubjectId("1201");
        entity.setProviderAccountId("account-1201");
        entity.setStatus("ACTIVE");
        entity.setCreatedAt(Instant.EPOCH);
        entity.setUpdatedAt(Instant.EPOCH);
        entity.setVersionNo(0L);
        return entity;
    }

    private static EsignProviderSealBindingEntity sealEntity() {
        EsignProviderSealBindingEntity entity = new EsignProviderSealBindingEntity();
        entity.setId(100L);
        entity.setAppId(1L);
        entity.setProvider("ESIGNBAO");
        entity.setSealProfileId(1301L);
        entity.setProviderSealId("seal-1301");
        entity.setStatus("ACTIVE");
        entity.setCreatedAt(Instant.EPOCH);
        entity.setUpdatedAt(Instant.EPOCH);
        entity.setVersionNo(0L);
        return entity;
    }
}
