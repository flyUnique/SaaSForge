package io.saasforge.contract.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ContractInstanceTest {

    private static final Instant NOW = Instant.parse("2026-08-09T08:00:00Z");

    @Test
    void freezesEveryBusinessSnapshotWhenEnteringPreparing() {
        Map<String, Object> variables = new LinkedHashMap<>(Map.of("customer", Map.of("name", "Alice")));
        List<Map<String, Object>> signers = new ArrayList<>(List.of(new LinkedHashMap<>(Map.of(
                "signerKey", "OUR_COMPANY", "name", "Director"
        ))));

        ContractInstance instance = instance(variables, signers);
        variables.put("customer", Map.of("name", "Changed"));
        signers.getFirst().put("name", "Changed");

        assertThat(instance.status()).isEqualTo(ContractInstanceStatus.PREPARING);
        assertThat(instance.variableSnapshot()).containsEntry("customer", Map.of("name", "Alice"));
        assertThat(instance.signerSnapshot().getFirst()).containsEntry("name", "Director");
        assertThatThrownBy(() -> instance.variableSnapshot().put("other", "value"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> instance.signerSnapshot().add(Map.of()))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void failedGenerationRetriesOnlyOriginalSnapshot() {
        ContractInstance failed = instance(Map.of("customerName", "Alice"), List.of(Map.of("name", "Director")))
                .markGenerationFailed(NOW.plusSeconds(1));

        ContractInstance retried = failed.retryGeneration(NOW.plusSeconds(2));

        assertThat(retried.status()).isEqualTo(ContractInstanceStatus.PREPARING);
        assertThat(retried.variableSnapshot()).isEqualTo(failed.variableSnapshot());
        assertThat(retried.signerSnapshot()).isEqualTo(failed.signerSnapshot());
        assertThat(retried.signingEntitySnapshot()).isEqualTo(failed.signingEntitySnapshot());
        assertThat(retried.versionNo()).isEqualTo(2L);
    }

    @Test
    void enforcesGenerationTransitionsAndGeneratedFile() {
        ContractInstance preparing = instance(Map.of(), List.of(Map.of("name", "Director")));
        ContractInstance generated = preparing.markGenerated("F-CONTRACT-1", NOW.plusSeconds(1));

        assertThat(generated.status()).isEqualTo(ContractInstanceStatus.GENERATED);
        assertThat(generated.generatedFileCode()).isEqualTo("F-CONTRACT-1");
        assertThatThrownBy(() -> preparing.markGenerated(" ", NOW.plusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("generatedFileCode");
        assertThatThrownBy(() -> generated.markGenerationFailed(NOW.plusSeconds(2)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot fail generation");
        assertThatThrownBy(() -> generated.retryGeneration(NOW.plusSeconds(2)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("only failed");
    }

    @Test
    void rejectsProviderFieldsAnywhereInContractSnapshots() {
        assertThatThrownBy(() -> instance(
                Map.of("nested", Map.of("providerAccountId", "should-not-enter-contract")),
                List.of(Map.of("name", "Director"))
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("provider fields are not allowed");
    }

    private static ContractInstance instance(
            Map<String, Object> variables,
            List<Map<String, Object>> signers
    ) {
        return ContractInstance.preparing(
                9001L, 101L, 1L, "ORDER", "O-1001", "CT202608090001", 2001L, 2101L,
                "contract:order:O-1001", 1101L, 1201L, 1301L, variables,
                Map.of("entityName", "Platform Console Limited"), signers,
                Map.of("signMode", "SEQUENTIAL", "signDeadlineDays", 7),
                List.of(Map.of("fieldKey", "our_seal", "action", "ORG_SEAL")), NOW
        );
    }
}
