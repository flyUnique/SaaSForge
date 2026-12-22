package io.saasforge.esign.adapter.persistence.mybatis;

import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignField;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MybatisPlusEsignSignFieldRepositoryTest {

    @Test
    void convertsKeywordOccurrenceAtRepositoryMapperBoundary() {
        EsignSignFieldMapper mapper = mock(EsignSignFieldMapper.class);
        MybatisPlusEsignSignFieldRepository repository = new MybatisPlusEsignSignFieldRepository(mapper);
        EsignSignField field = EsignSignField.create(
                21L, 10L, 1L, 20L, 11L, "company_seal", EsignSignAction.ORG_SEAL,
                EsignSignFieldPositionType.KEYWORD, null, null, null, "120", "50", "Company Seal",
                "10", "-2", 2, Instant.parse("2026-07-30T10:00:00Z")
        );

        repository.saveAll(List.of(field));

        ArgumentCaptor<EsignSignFieldEntity> inserted = ArgumentCaptor.forClass(EsignSignFieldEntity.class);
        verify(mapper).insertSignField(inserted.capture());
        assertThat(inserted.getValue().getKeywordOccurrence()).isEqualTo(2);
        when(mapper.selectSignFieldsByFlowId(10L, 20L)).thenReturn(List.of(inserted.getValue()));
        assertThat(repository.findByFlowId(10L, 20L)).singleElement()
                .extracting(EsignSignField::keywordOccurrence)
                .isEqualTo(2);
    }
}
