package io.saasforge.ai.application;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SynchronousStructuredAiServiceTest {

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();

    @Mock
    private AiUseCaseRepository useCases;
    @Mock
    private AiExecutionService executions;

    private SynchronousStructuredAiService service;

    @BeforeEach
    void setUp() {
        service = new SynchronousStructuredAiService(useCases, executions);
    }

    @Test
    void executesEnabledSynchronousUseCaseAndReturnsStructuredOutputWithoutAsyncJob() throws Exception {
        when(useCases.findEffectiveEnabled(1L, 1L, "document-summary"))
                .thenReturn(Optional.of(useCase(AiExecutionMode.SYNC, true)));
        when(executions.execute(any())).thenReturn(new AiExecutionResult(
                9001L, null, objectMapper.readTree("{\"summary\":\"approved\"}"), false
        ));

        AiExecutionResult result = service.execute(command(contextWith("ai:use-case:invoke-sensitive"), Map.of()));

        assertThat(result.invocationId()).isEqualTo(9001L);
        assertThat(result.asyncJobId()).isNull();
        assertThat(result.output().path("summary").asText()).isEqualTo("approved");
    }

    @Test
    void rejectsAsyncUseCaseBeforeDelegatingExecution() {
        when(useCases.findEffectiveEnabled(1L, 1L, "document-summary"))
                .thenReturn(Optional.of(useCase(AiExecutionMode.ASYNC, true)));

        assertThatThrownBy(() -> service.execute(command(contextWith(), Map.of())))
                .isInstanceOf(AiSynchronousUseCaseRequiredException.class);

        verify(executions, never()).execute(any());
    }

    @Test
    void rejectsMissingUseCase() {
        when(useCases.findEffectiveEnabled(1L, 1L, "document-summary")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.execute(command(contextWith(), Map.of())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("AI use case is unavailable");
    }

    @Test
    void rejectsDisabledUseCaseReturnedByTheRepository() {
        when(useCases.findEffectiveEnabled(1L, 1L, "document-summary"))
                .thenReturn(Optional.of(useCase(AiExecutionMode.SYNC, false)));

        assertThatThrownBy(() -> service.execute(command(contextWith(), Map.of())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("AI use case is unavailable");

        verify(executions, never()).execute(any());
    }

    @Test
    void exposesOnlyTheGovernedExecutionCommandToPreventPromptModelAndSchemaOverrides() {
        assertThat(SynchronousStructuredAiService.class.getDeclaredMethods())
                .filteredOn(method -> method.getName().equals("execute"))
                .singleElement()
                .satisfies(method -> assertThat(method.getParameterTypes()).containsExactly(ExecuteAiUseCaseCommand.class));
    }

    @Test
    void rejectsADelegatedResultWithoutStructuredOutput() {
        when(useCases.findEffectiveEnabled(1L, 1L, "document-summary"))
                .thenReturn(Optional.of(useCase(AiExecutionMode.SYNC, true)));
        when(executions.execute(any())).thenReturn(new AiExecutionResult(9001L, null, null, false));

        assertThatThrownBy(() -> service.execute(command(contextWith(), Map.of())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("AI synchronous execution did not return structured output");
    }

    @Test
    void rejectsADelegatedResultWithAnAsyncJob() throws Exception {
        when(useCases.findEffectiveEnabled(1L, 1L, "document-summary"))
                .thenReturn(Optional.of(useCase(AiExecutionMode.SYNC, true)));
        when(executions.execute(any())).thenReturn(new AiExecutionResult(
                9001L, 8001L, objectMapper.readTree("{\"summary\":\"unexpected\"}"), false
        ));

        assertThatThrownBy(() -> service.execute(command(contextWith(), Map.of())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("AI synchronous execution did not return structured output");
    }

    @Test
    void synchronousFacadeUsesAppAwareUseCaseLookupOnly() throws Exception {
        String source = Files.readString(Path.of(
                "src/main/java/io/saasforge/ai/application/SynchronousStructuredAiService.java"
        ));

        assertThat(source).contains("findEffectiveEnabled(command.context().appId(), command.context().tenantId()");
        assertThat(source).doesNotContain("findEnabled(command.context().tenantId()");
    }

    private ExecuteAiUseCaseCommand command(SecurityContext context, Map<String, JsonNode> variables) {
        return new ExecuteAiUseCaseCommand(context, "document-summary", variables, "kyc", "100", "idem-1");
    }

    private AiUseCase useCase(AiExecutionMode executionMode, boolean enabled) {
        return new AiUseCase(io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), 1L,
                1L,
                "document-summary",
                executionMode,
                true,
                "ai:use-case:invoke-sensitive",
                "structured-default",
                3,
                enabled,
                1L,
                1L,
                Instant.parse("2026-08-23T00:00:00Z"),
                Instant.parse("2026-08-23T00:00:00Z"),
                0L);
    }

    private static SecurityContext contextWith(String... permissions) {
        return new SecurityContext(
                new TenantContext(1L, "tenant-1", "TCSP", "Tenant One", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 100L, "AI operator", "INTERNAL"),
                Set.of("OPS"), Set.of(permissions), List.of(), "trace-sync-ai"
        );
    }
}
