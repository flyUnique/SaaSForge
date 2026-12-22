package io.saasforge.contract.domain;

import tools.jackson.databind.ObjectMapper;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ContractSigningSnapshotTest {
    @Test void normalizesJsonTreesAndRejectsMutableUnknownValuesAndCycles() {
        var node = new tools.jackson.databind.json.JsonMapper().createObjectNode().put("value", "original");
        var snapshot = ContractSigningDomainSupport.immutableSnapshot(Map.of("config", node));
        node.put("value", "changed");
        assertThat(snapshot.get("config")).isEqualTo(Map.of("value", "original"));
        assertThatThrownBy(() -> ContractSigningDomainSupport.immutableSnapshot(Map.of("value", new StringBuilder("mutable"))))
                .isInstanceOf(IllegalArgumentException.class);
        var cycle = new HashMap<String, Object>(); cycle.put("self", cycle);
        assertThatThrownBy(() -> ContractSigningDomainSupport.immutableSnapshot(cycle)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ContractSigningDomainSupport.immutableSnapshot(Map.of("nested", List.of(Map.of("providerId", "private")))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("provider fields");
    }
}
