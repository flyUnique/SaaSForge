package io.saasforge.workflow.core;

import io.saasforge.workflow.core.graph.WorkflowNodeType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowNodeTemplateTest {

    @Test
    void keepsNullAndPreciseNestedValuesWhileRemovingTrustedToolIdentity() {
        List<Object> nestedValues = new ArrayList<>();
        nestedValues.add(new BigDecimal("1234567890.123456789012345678901234567890"));
        nestedValues.add(null);
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("values", nestedValues);
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("principalId", 901L);
        config.put("optional", null);
        config.put("settings", nested);
        AtomicReference<WorkflowNodeTemplate> nodeReference = new AtomicReference<>();

        assertThatCode(() -> nodeReference.set(node(WorkflowNodeType.TOOL, config))).doesNotThrowAnyException();
        WorkflowNodeTemplate node = nodeReference.get();
        nestedValues.set(0, BigDecimal.ZERO);
        nested.put("mutated", true);

        assertThat(node.config()).doesNotContainKey("principalId").containsKey("optional");
        assertThat(node.config().get("optional")).isNull();
        Map<String, Object> frozenSettings = objectMap(node.config().get("settings"));
        assertThat(objectList(frozenSettings.get("values")))
                .containsExactly(new BigDecimal("1234567890.123456789012345678901234567890"), null);
        assertThat(frozenSettings).doesNotContainKey("mutated");
        assertThatThrownBy(() -> objectList(frozenSettings.get("values")).add("mutated"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void removesBrowserSuppliedExecutionIdentityFromAgentAndToolConfiguration() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("capabilityCode", "customer.lookup");
        config.put("capabilityVersion", 1);
        config.put("principalId", 901L);
        config.put("principal_id", 902L);
        config.put("sessionId", 801L);
        config.put("tenantId", 101L);
        config.put("source_app_id", 201L);
        config.put("appCode", "untrusted-app");
        config.put("trace_id", "untrusted-trace");

        WorkflowNodeTemplate node = node(WorkflowNodeType.TOOL, config);

        assertThat(node.config())
                .containsEntry("capabilityCode", "customer.lookup")
                .containsEntry("capabilityVersion", 1)
                .doesNotContainKeys(
                        "principalId",
                        "principal_id",
                        "sessionId",
                        "tenantId",
                        "source_app_id",
                        "appCode",
                        "trace_id"
                );
    }

    @Test
    void preservesSameNamedBusinessFieldsForNodesWithoutTrustedExecutionAuthority() {
        WorkflowNodeTemplate form = node(WorkflowNodeType.FORM, Map.of(
                "tenantId", "form-field-reference",
                "principal_id", "legacy-form-field"
        ));

        assertThat(form.config())
                .containsEntry("tenantId", "form-field-reference")
                .containsEntry("principal_id", "legacy-form-field");
    }

    private static WorkflowNodeTemplate node(WorkflowNodeType type, Map<String, Object> config) {
        return new WorkflowNodeTemplate(
                "node",
                "Node",
                type,
                WorkflowOwnerType.PLATFORM,
                "node",
                10,
                true,
                Map.of(),
                Map.of(),
                config,
                Map.of("nodeType", type.name())
        );
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> objectMap(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> objectList(Object value) {
        return (List<Object>) value;
    }
}
