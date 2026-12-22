package io.saasforge.workflow.core.graph;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import java.util.Map;

import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowDataContractOwnerTest {
    @Test
    void keepsExactAppTenantFlowVersionAndCandidateIdentity() {
        var owner = new WorkflowDataContractOwner(11L, null, " Flow中 ", 3, null);
        var candidate = new WorkflowTemplate(null, 11L, null, " Flow中 ", "Flow", WorkflowFlowMode.GRAPH, 3, WorkflowTemplateStatus.DRAFT, null, List.of(), Map.of(), io.saasforge.workflow.core.graph.WorkflowGraphDefinition.empty(), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowDataContractOwnerTest"), java.time.Instant.EPOCH));
        assertThat(WorkflowDataContractOwner.from(candidate)).isEqualTo(owner);
        assertThat(owner.templateId()).isNull();
        assertThat(owner.flowCode()).isEqualTo(" Flow中 ");
        assertThat(List.of(new WorkflowDataContractOwner(22L, null, " Flow中 ", 3, null),
                new WorkflowDataContractOwner(11L, 101L, " Flow中 ", 3, null),
                new WorkflowDataContractOwner(11L, 202L, " Flow中 ", 3, null),
                new WorkflowDataContractOwner(11L, null, "Flow中", 3, null),
                new WorkflowDataContractOwner(11L, null, " Flow中 ", 4, null),
                new WorkflowDataContractOwner(11L, null, " Flow中 ", 3, 1L)))
                .doesNotContain(owner).doesNotHaveDuplicates();
    }

    @Test
    void rejectsInvalidIdentityWithoutDefaultingOrEchoingIt() {
        for (Long invalid : new Long[]{null, 0L, -1L}) {
            assertThatThrownBy(() -> new WorkflowDataContractOwner(invalid, null, "flow", 1, null))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        for (long invalid : new long[]{0, -1}) {
            assertThatThrownBy(() -> new WorkflowDataContractOwner(11L, invalid, "flow", 1, null))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new WorkflowDataContractOwner(11L, null, "flow", 1, invalid))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new WorkflowDataContractOwner(11L, null, "flow", (int) invalid, null))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        for (String invalid : new String[]{null, "", " ", "\uD800", "x".repeat(257), "中".repeat(86)}) {
            assertThatThrownBy(() -> new WorkflowDataContractOwner(11L, null, invalid, 1, null))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(new WorkflowDataContractOwner(11L, null, "中".repeat(85) + "x", 1, 1L).flowCode())
                .hasSize(86);
        assertThatThrownBy(() -> WorkflowDataContractOwner.from(null)).isInstanceOf(IllegalArgumentException.class);
    }
}
