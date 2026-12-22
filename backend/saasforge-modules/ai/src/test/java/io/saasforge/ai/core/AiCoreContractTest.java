package io.saasforge.ai.core;

import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.ai.application.ExecuteAiUseCaseCommand;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiCoreContractTest {

    @Test
    void useCaseKeepsItsExplicitAppNamespace() {
        java.time.Instant now = java.time.Instant.parse("2026-09-20T00:00:00Z");
        for (Long appId : java.util.List.of(1L, 2L)) {
            AiUseCase useCase = new AiUseCase(io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), appId,
                10L,
                "test",
                AiExecutionMode.SYNC,
                false,
                null,
                "test-model",
                1,
                true,
                1L,
                1L,
                now,
                now,
                0L);
            assertThat(useCase.appId()).isEqualTo(appId);
        }
    }

    @Test
    void commandRejectsCallerControlledTenantProviderAndBlankUseCase() {
        assertThatThrownBy(() -> new ExecuteAiUseCaseCommand(
                contextWith(), " ", Map.of(), null, null, "idem-1"
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("useCaseCode");

        assertThat(ExecuteAiUseCaseCommand.class.getRecordComponents())
                .extracting(RecordComponent::getName)
                .doesNotContain("tenantId", "providerCode", "modelName", "prompt", "allowRawInput");
    }

    @Test
    void useCaseRequiresSensitivePermissionBeforeRestrictedVariablesCanBeRendered() {
        AiUseCase useCase = new AiUseCase(io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), 1L,
                1L,
                "document-summary",
                AiExecutionMode.SYNC,
                true,
                "ai:use-case:invoke-sensitive",
                "structured-default",
                3,
                true,
                1L,
                1L,
                Instant.parse("2026-07-11T00:00:00Z"),
                Instant.parse("2026-07-11T00:00:00Z"),
                1L);

        assertThat(useCase.allowsRawInput(contextWith())).isFalse();
        assertThat(useCase.allowsRawInput(contextWith("ai:use-case:invoke-sensitive"))).isTrue();
    }

    @Test
    void commandCopiesVariableMapBeforeExecution() {
        Map<String, tools.jackson.databind.JsonNode> variables = new java.util.LinkedHashMap<>();
        variables.put("document", JsonNodeFactory.instance.textNode("safe"));

        ExecuteAiUseCaseCommand command = new ExecuteAiUseCaseCommand(
                contextWith(), "document-summary", variables, "kyc", "100", "idem-1"
        );
        variables.clear();

        assertThat(command.variables()).containsKey("document");
        assertThatThrownBy(() -> command.variables().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void domainsExposeExplicitAppScopeLifecycleAndStoredPayloadContract() throws Exception {
        assertThat(recordComponentNames(AiUseCase.class))
                .contains("appId", "tenantId", "useCaseCode")
                .doesNotContain("providerCode", "modelName");
        assertThat(recordComponentNames(AiPromptTemplate.class))
                .contains("appId", "tenantId", "useCaseCode", "templateVersion");
        assertThat(recordComponentNames(AiInvocation.class))
                .contains(
                        "sourceAppId", "tenantId", "invocationType", "status", "attemptCount",
                        "requestPayload", "requestRedactedAt", "responsePayload", "responseRedactedAt"
                )
                .doesNotContain("inputPayload", "resultPayload", "templateSnapshotPayload");

        assertThat(enumConstantNames("io.saasforge.ai.core.AiInvocationType"))
                .containsExactly("STRUCTURED_USE_CASE", "AGENT_MODEL_TURN");
        assertThat(enumConstantNames("io.saasforge.ai.core.AiInvocationStatus"))
                .containsExactly("PENDING", "RUNNING", "SUCCEEDED", "FAILED");
        assertThat(recordComponentNames(Class.forName("io.saasforge.ai.core.AiPayloadDigest")))
                .containsExactly("digest");
        assertThat(recordComponentNames(Class.forName("io.saasforge.ai.core.AiStoredPayload")))
                .containsExactly("payload", "fingerprint");
    }

    private static List<String> recordComponentNames(Class<?> type) {
        return Arrays.stream(type.getRecordComponents())
                .map(RecordComponent::getName)
                .toList();
    }

    private static List<String> enumConstantNames(String className) throws Exception {
        return Arrays.stream(Class.forName(className).getEnumConstants())
                .map(value -> ((Enum<?>) value).name())
                .toList();
    }

    private static SecurityContext contextWith(String... permissions) {
        return new SecurityContext(
                new TenantContext(1L, "tenant-1", "TCSP", "Tenant One", 0L),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 100L, "AI operator", "INTERNAL"),
                Set.of("OPS"),
                Set.of(permissions),
                List.of(),
                "trace-ai-core"
        );
    }
}
