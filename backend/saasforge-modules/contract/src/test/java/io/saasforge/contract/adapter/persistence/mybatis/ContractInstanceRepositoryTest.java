package io.saasforge.contract.adapter.persistence.mybatis;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.contract.domain.ContractInstance;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ContractInstanceRepositoryTest {

    @Test
    void insertsAndRehydratesImmutableJsonSnapshots() {
        ContractInstanceMapper mapper = mock(ContractInstanceMapper.class);
        MybatisPlusContractInstanceRepository repository =
                new MybatisPlusContractInstanceRepository(mapper, new tools.jackson.databind.json.JsonMapper());
        ContractInstance instance = instance();
        when(mapper.insertIfAbsent(org.mockito.ArgumentMatchers.any())).thenReturn(1);

        assertThat(repository.insertIfAbsent(instance)).isTrue();

        ArgumentCaptor<ContractInstanceEntity> entity = ArgumentCaptor.forClass(ContractInstanceEntity.class);
        verify(mapper).insertIfAbsent(entity.capture());
        assertThat(entity.getValue().getVariableSnapshot()).contains("customerName");
        when(mapper.selectByTenantIdAndId(101L, 5001L)).thenReturn(entity.getValue());
        assertThat(repository.findById(101L, 5001L).orElseThrow()).isEqualTo(instance);
    }

    private static ContractInstance instance() {
        Instant now = Instant.parse("2026-08-09T08:00:00Z");
        return ContractInstance.preparing(
                5001L, 101L, 1L, "ORDER", "ORD-1001", "CT-5001", 2001L, 2101L,
                "create-contract:ORD-1001", 1101L, 1201L, 1401L,
                Map.of("customerName", "Acme Limited"), Map.of("entityName", "Platform Console Limited"),
                List.of(Map.of("signerKey", "ourSide")), Map.of("signMode", "SEQUENTIAL"),
                List.of(Map.of("fieldKey", "ourSideSeal")), now
        );
    }
}
