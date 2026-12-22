package io.saasforge.esign.adapter.persistence.mybatis;

import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.domain.EsignSignerType;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Update;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MybatisPlusEsignSignerRepositoryTest {

    @Test
    void rejectsStaleSignerUpdateInsteadOfInsertingDuplicate() {
        EsignSignerMapper mapper = mock(EsignSignerMapper.class);
        when(mapper.updateSigner(any())).thenReturn(0);
        when(mapper.existsByIdAndTenantId(11L, 10L)).thenReturn(true);
        MybatisPlusEsignSignerRepository repository = new MybatisPlusEsignSignerRepository(mapper);

        assertThatThrownBy(() -> repository.saveAll(List.of(signer())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("esign signer was modified concurrently");

        verify(mapper).updateSigner(any());
        verify(mapper).existsByIdAndTenantId(11L, 10L);
        verify(mapper, never()).insertSigner(any());
    }

    @Test
    void signerSqlPersistsProviderSmsNoticeFields() throws NoSuchMethodException {
        Method insert = EsignSignerMapper.class.getMethod("insertSigner", EsignSignerEntity.class);
        Method update = EsignSignerMapper.class.getMethod("updateSigner", EsignSignerEntity.class);

        String insertSql = String.join("\n", insert.getAnnotation(Insert.class).value());
        String updateSql = String.join("\n", update.getAnnotation(Update.class).value());

        assertThat(insertSql)
                .contains("provider_sms_notice_status")
                .contains("provider_sms_notice_updated_at")
                .contains("provider_sms_notice_failure_reason");
        assertThat(updateSql)
                .contains("provider_sms_notice_status = #{providerSmsNoticeStatus}")
                .contains("provider_sms_notice_updated_at = #{providerSmsNoticeUpdatedAt}")
                .contains("provider_sms_notice_failure_reason = #{providerSmsNoticeFailureReason}");
    }

    private static EsignSigner signer() {
        return EsignSigner.create(
                11L, 10L, 1L, 1L, "customer_1001", EsignSignerType.PERSON, "CUSTOMER",
                "Zhang San", "13800000000", null, null, null, null, null, null,
                "customer", "1001", 1, true, null, null, null, Instant.parse("2026-07-30T10:00:00Z")
        );
    }
}
