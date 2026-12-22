package io.saasforge.event.action;

import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.event.catalog.EventFieldType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DefaultActionCatalogTest {

    @ParameterizedTest(name = "rejects invalid definition metadata {0}")
    @MethodSource("invalidDefinitionMetadata")
    void rejectsInvalidDefinitionMetadata(
            String fieldName,
            String displayName,
            String description,
            String sourceModule
    ) {
        assertThatThrownBy(() -> new ActionDefinition(
                "workflow.node.submit",
                displayName,
                description,
                sourceModule,
                ActionOutcome.SUCCEEDED,
                1,
                true,
                Map.of()
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(fieldName);
    }

    @ParameterizedTest(name = "rejects invalid provider metadata {0}")
    @MethodSource("invalidProviders")
    void rejectsInvalidProviderMetadata(
            String fieldName,
            ActionDefinitionProvider provider
    ) {
        assertThatThrownBy(() -> new DefaultActionCatalog(List.of(provider)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(fieldName);
    }

    @Test
    void rejectsRequiredSensitiveField() {
        EventFieldDefinition sensitive = new EventFieldDefinition(
                "bankAccount",
                EventFieldType.STRING,
                true,
                false,
                false,
                true,
                "银行账号"
        );

        assertThatThrownBy(() -> definition(
                "workflow.node.submit",
                "workflow",
                true,
                Map.of(sensitive.fieldName(), sensitive)
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("required")
                .hasMessageContaining("sensitive")
                .hasMessageContaining("bankAccount");
    }

    @Test
    void exposesOnlyNotificationDefinitions() {
        ActionDefinition workflowAction = definition("workflow.node.submit", "workflow", true);
        ActionDefinition internalAction = definition("workflow.node.recalculate", "workflow", false);
        ActionDefinition paymentAction = definition("payment.capture.confirm", "payment", true);
        ActionCatalog catalog = new DefaultActionCatalog(List.of(
                provider("workflow", "workflow-actions", workflowAction, internalAction),
                provider("payment", "payment-actions", paymentAction)
        ));

        assertThat(catalog.find("workflow.node.submit", ActionOutcome.SUCCEEDED, 1)).contains(workflowAction);
        assertThat(catalog.notificationDefinitions()).containsExactly(paymentAction, workflowAction);
    }

    @Test
    void exposesProviderIdentityAsPartOfContract() {
        ActionDefinitionProvider provider = provider("workflow", "workflow-actions");

        assertThat(provider.sourceModule()).isEqualTo("workflow");
        assertThat(provider.providerId()).isEqualTo("workflow-actions");
    }

    @Test
    void rejectsDefinitionOwnedByDifferentModule() {
        ActionDefinition workflowAction = definition("workflow.node.submit", "workflow", true);

        assertThatThrownBy(() -> new DefaultActionCatalog(List.of(
                provider("payment", "payment-actions", workflowAction)
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("providerId=payment-actions")
                .hasMessageContaining("providerSourceModule=payment")
                .hasMessageContaining("definitionSourceModule=workflow");
    }

    @Test
    void rejectsDuplicateCodeOutcomeAndVersionWithBothProviderIds() {
        ActionDefinition duplicated = definition("workflow.node.submit", "workflow", true);

        assertThatThrownBy(() -> new DefaultActionCatalog(List.of(
                provider("workflow", "workflow-primary-actions", duplicated),
                provider("workflow", "workflow-shadow-actions", duplicated)
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("actionCode=workflow.node.submit")
                .hasMessageContaining("outcome=SUCCEEDED")
                .hasMessageContaining("schemaVersion=1")
                .hasMessageContaining("existingProviderId=workflow-primary-actions")
                .hasMessageContaining("conflictingProviderId=workflow-shadow-actions");
    }

    @Test
    void rejectsInvalidActionCode() {
        assertThatThrownBy(() -> definition("WorkflowNodeSubmit", "workflow", true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("invalid actionCode");
    }

    @Test
    void rejectsNonPositiveSchemaVersion() {
        assertThatThrownBy(() -> new ActionDefinition(
                "workflow.node.submit",
                "提交节点",
                "提交流程节点",
                "workflow",
                ActionOutcome.SUCCEEDED,
                0,
                true,
                Map.of()
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("schemaVersion");
    }

    @Test
    void rejectsFieldMapKeyThatDoesNotMatchFieldName() {
        EventFieldDefinition nodeKey = field("nodeKey", EventFieldType.STRING, true, false);

        assertThatThrownBy(() -> definition(
                "workflow.node.submit",
                "workflow",
                true,
                Map.of("wrongKey", nodeKey)
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("field key must match fieldName")
                .hasMessageContaining("wrongKey");
    }

    @Test
    void copiesDefinitionFields() {
        EventFieldDefinition nodeKey = field("nodeKey", EventFieldType.STRING, true, false);
        Map<String, EventFieldDefinition> fields = new LinkedHashMap<>();
        fields.put(nodeKey.fieldName(), nodeKey);

        ActionDefinition definition = definition("workflow.node.submit", "workflow", true, fields);
        fields.clear();

        assertThat(definition.fields()).containsOnlyKeys("nodeKey");
        assertThatThrownBy(() -> definition.fields().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void actionDefinitionDefaultsMetadataForExistingConstructor() {
        ActionDefinition definition = definition("workflow.node.submit", "workflow", true);

        assertThat(definition.recommendedStrategyTypes()).isEmpty();
        assertThat(definition.sampleVariables()).isEmpty();
    }

    @Test
    void actionDefinitionCopiesRecommendationMetadata() {
        Map<String, String> sampleVariables = new LinkedHashMap<>();
        sampleVariables.put("nodeKey", "review");
        ActionDefinition definition = new ActionDefinition(
                "workflow.node.submit",
                "提交节点",
                "提交流程节点",
                "workflow",
                ActionOutcome.SUCCEEDED,
                1,
                true,
                Map.of("nodeKey", field("nodeKey", EventFieldType.STRING, true, false)),
                List.of("FIXED_RECIPIENTS"),
                sampleVariables
        );
        sampleVariables.clear();

        assertThat(definition.recommendedStrategyTypes()).containsExactly("FIXED_RECIPIENTS");
        assertThat(definition.sampleVariables()).containsEntry("nodeKey", "review");
        assertThatThrownBy(() -> definition.recommendedStrategyTypes().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> definition.sampleVariables().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    private static ActionDefinition definition(
            String actionCode,
            String sourceModule,
            boolean notificationTriggerable
    ) {
        EventFieldDefinition nodeKey = field("nodeKey", EventFieldType.STRING, true, false);
        return definition(
                actionCode,
                sourceModule,
                notificationTriggerable,
                Map.of(nodeKey.fieldName(), nodeKey)
        );
    }

    private static ActionDefinition definition(
            String actionCode,
            String sourceModule,
            boolean notificationTriggerable,
            Map<String, EventFieldDefinition> fields
    ) {
        return new ActionDefinition(
                actionCode,
                "测试动作",
                "确定性动作测试",
                sourceModule,
                ActionOutcome.SUCCEEDED,
                1,
                notificationTriggerable,
                fields
        );
    }

    private static EventFieldDefinition field(
            String fieldName,
            EventFieldType fieldType,
            boolean required,
            boolean sensitive
    ) {
        return new EventFieldDefinition(
                fieldName,
                fieldType,
                required,
                !sensitive,
                !sensitive,
                sensitive,
                fieldName
        );
    }

    private static ActionDefinitionProvider provider(
            String sourceModule,
            String providerId,
            ActionDefinition... definitions
    ) {
        return new TestActionDefinitionProvider(sourceModule, providerId, List.of(definitions));
    }

    private static Stream<Arguments> invalidDefinitionMetadata() {
        return Stream.of(
                Arguments.of("displayName", null, "确定性动作测试", "workflow"),
                Arguments.of("displayName", " ", "确定性动作测试", "workflow"),
                Arguments.of("description", "测试动作", null, "workflow"),
                Arguments.of("description", "测试动作", " ", "workflow"),
                Arguments.of("sourceModule", "测试动作", "确定性动作测试", null),
                Arguments.of("sourceModule", "测试动作", "确定性动作测试", " ")
        );
    }

    private static Stream<Arguments> invalidProviders() {
        ActionDefinition definition = definition("workflow.node.submit", "workflow", true);
        return Stream.of(
                Arguments.of("sourceModule", new TestActionDefinitionProvider(
                        null, "workflow-actions", List.of(definition)
                )),
                Arguments.of("sourceModule", new TestActionDefinitionProvider(
                        " ", "workflow-actions", List.of(definition)
                )),
                Arguments.of("providerId", new TestActionDefinitionProvider(
                        "workflow", null, List.of(definition)
                )),
                Arguments.of("providerId", new TestActionDefinitionProvider(
                        "workflow", " ", List.of(definition)
                )),
                Arguments.of("definitions", new TestActionDefinitionProvider(
                        "workflow", "workflow-actions", null
                )),
                Arguments.of("definitions", new TestActionDefinitionProvider(
                        "workflow", "workflow-actions", List.of()
                )),
                Arguments.of("definitions", new TestActionDefinitionProvider(
                        "workflow", "workflow-actions", Collections.singletonList(null)
                ))
        );
    }

    private record TestActionDefinitionProvider(
            String sourceModule,
            String providerId,
            Collection<ActionDefinition> definitions
    ) implements ActionDefinitionProvider {
    }
}
