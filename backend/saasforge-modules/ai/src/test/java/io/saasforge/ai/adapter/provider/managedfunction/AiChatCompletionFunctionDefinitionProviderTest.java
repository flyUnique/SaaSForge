package io.saasforge.ai.adapter.provider.managedfunction;

import io.saasforge.managedfunction.application.FunctionDefinition;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class AiChatCompletionFunctionDefinitionProviderTest {

    private final AiChatCompletionFunctionDefinitionProvider provider =
            new AiChatCompletionFunctionDefinitionProvider(Duration.ofSeconds(60));

    @Test
    void registersSyncOnlyChatCompletionFunction() {
        FunctionDefinition definition = provider.definitions().getFirst();

        assertThat(definition.functionCode()).isEqualTo("ai.chat-completion");
        assertThat(definition.allowedModes()).isEqualTo(Set.of(InvocationMode.SYNC));
        assertThat(definition.allowedTransports()).containsExactlyInAnyOrder(
                ManagedFunctionTransport.LOCAL,
                ManagedFunctionTransport.DIRECT_HTTP,
                ManagedFunctionTransport.ALIYUN_FC,
                ManagedFunctionTransport.TENCENT_SCF,
                ManagedFunctionTransport.HUAWEI_FUNCTIONGRAPH
        );
        assertThat(definition.timeout()).isEqualTo(Duration.ofSeconds(60));
        assertThat(definition.maxInputBytes()).isEqualTo(256 * 1024);
        assertThat(definition.maxOutputBytes()).isEqualTo(256 * 1024);
    }

    @Test
    void rejectsMissingModelOrMessagesAndCredentialOverrides() {
        FunctionDefinition definition = provider.definitions().getFirst();

        assertThat(definition.inputValidator().test(Map.of())).isFalse();
        assertThat(definition.inputValidator().test(Map.of(
                "model", "qwen",
                "messages", List.of(Map.of("role", "user", "content", "hi")),
                "apiKey", "secret"
        ))).isFalse();
        assertThat(definition.inputValidator().test(Map.of(
                "model", "qwen",
                "messages", List.of(Map.of("role", "user", "content", "hi"))
        ))).isTrue();
    }

    @Test
    void requiresJsonObjectContentInOutput() {
        FunctionDefinition definition = provider.definitions().getFirst();

        assertThat(definition.outputValidator().test(Map.of("content", "plain"))).isFalse();
        assertThat(definition.outputValidator().test(Map.of("content", Map.of("summary", "ok")))).isTrue();
    }
}
