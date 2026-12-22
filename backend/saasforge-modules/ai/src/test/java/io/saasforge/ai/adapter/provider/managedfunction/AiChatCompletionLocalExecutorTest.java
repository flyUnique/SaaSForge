package io.saasforge.ai.adapter.provider.managedfunction;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.adapter.provider.ProviderException;
import io.saasforge.ai.adapter.provider.openaicompatible.OpenAiCompatibleModelProvider;
import io.saasforge.ai.port.AiModelResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AiChatCompletionLocalExecutorTest {

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();

    @Mock
    private OpenAiCompatibleModelProvider client;

    @Test
    void supportsOnlyChatCompletionFunction() {
        AiChatCompletionLocalExecutor executor = new AiChatCompletionLocalExecutor(objectMapper, client);

        assertThat(executor.supports("ai.chat-completion")).isTrue();
        assertThat(executor.supports("demo.echo")).isFalse();
    }

    @Test
    void rejectsAnUnownedInputEvenWhenTheClientIsConfigured() {
        var executor = new AiChatCompletionLocalExecutor(objectMapper, client);

        assertThatThrownBy(() -> executor.execute(Map.of(
                "modelProfileCode", "structured-default",
                "model", "qwen",
                "temperature", 0.1,
                "maxTokens", 100,
                "timeoutMillis", 30_000,
                "messages", List.of(Map.of("role", "user", "content", "hi"))
        ))).isInstanceOf(ProviderException.class)
                .extracting(ex -> ((ProviderException) ex).code())
                .isEqualTo("AI_LOCAL_INVOCATION_UNAUTHORIZED");
    }

    @Test
    void boundInvocationCarriesTheAdmittedAttemptAndRejectsASubstitutedApp() {
        var owner = new io.saasforge.common.http.ProviderHttpCredentials.Attempt() {
            @Override public Long sourceAppId() { return 11L; }
            @Override public Long tenantId() { return 71L; }
            @Override public java.time.Instant deadline() { return java.time.Instant.parse("2030-01-01T00:00:00Z"); }
        };
        var target = new io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot(
                "local", io.saasforge.managedfunction.domain.ManagedFunctionPlatform.GENERIC,
                io.saasforge.managedfunction.domain.ManagedFunctionTransport.LOCAL,
                io.saasforge.managedfunction.domain.InvocationMode.SYNC, 1, true, null, null, null, null, null,
                io.saasforge.managedfunction.application.ManagedFunctionSessionRouting.none(),
                java.time.Duration.ofSeconds(5), "v1");
        var command = new io.saasforge.managedfunction.application.ManagedFunctionInvokeCommand(
                "ai.chat-completion", target.invocationMode(),
                Map.of("model", "fixture-model", "messages", List.of(Map.of("role", "user", "content", "hello"))),
                "test-invocation", "no-fabricated-job", "71", "11", null);
        var proof = new ManagedFunctionLocalModelCall.Origin(command, owner);
        var service = new io.saasforge.managedfunction.adapter.binding.DefaultManagedFunctionBoundInvocationService(
                new io.saasforge.managedfunction.application.FunctionDefinitionRegistry(
                        List.of(new AiChatCompletionFunctionDefinitionProvider(java.time.Duration.ofSeconds(5)))),
                List.of(new AiChatCompletionLocalExecutor(objectMapper, client)), List.of(),
                new io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec(objectMapper), java.time.Clock.systemUTC());
        when(client.generate(any())).thenAnswer(call -> {
            io.saasforge.ai.port.AiModelRequest forwarded = call.getArgument(0);
            var admitted = (ManagedFunctionLocalModelCall) forwarded.invocationContext().attempt();
            assertThat(admitted.attempt()).isSameAs(owner);
            assertThat(admitted.target()).isEqualTo(target);
            return new AiModelResponse("fixture-response", objectMapper.readTree("{\"ok\":true}"), 3, 2);
        });
        var headers = io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty();
        var binding = new io.saasforge.managedfunction.application.ManagedFunctionRouteBinding(
                io.saasforge.managedfunction.application.ManagedFunctionRouteReference.app(11L),
                command.functionCode(), "affinity", "v1", target, "fixture-binding");
        assertThat(service.invoke(binding, command, headers, proof).output())
                .containsEntry("providerRequestId", "fixture-response").containsEntry("promptTokens", 3);
        var wrongApp = new io.saasforge.managedfunction.application.ManagedFunctionRouteBinding(
                io.saasforge.managedfunction.application.ManagedFunctionRouteReference.app(12L),
                command.functionCode(), "affinity", "v1", target, "foreign-binding");
        assertThatThrownBy(() -> service.invoke(wrongApp, command, headers, proof)).isInstanceOf(ProviderException.class)
                .extracting(failure -> ((ProviderException) failure).code()).isEqualTo("AI_LOCAL_INVOCATION_UNAUTHORIZED");
    }

    @Test
    void rejectsMissingLocalClient() {
        AiChatCompletionLocalExecutor executor = new AiChatCompletionLocalExecutor(objectMapper, null);

        assertThatThrownBy(() -> executor.execute(Map.of(
                "model", "qwen",
                "messages", List.of(Map.of("role", "user", "content", "hi"))
        )))
                .isInstanceOf(ProviderException.class)
                .extracting(ex -> ((ProviderException) ex).code(), ex -> ((ProviderException) ex).retryable())
                .containsExactly("AI_LOCAL_PROVIDER_UNAVAILABLE", false);
    }
}
