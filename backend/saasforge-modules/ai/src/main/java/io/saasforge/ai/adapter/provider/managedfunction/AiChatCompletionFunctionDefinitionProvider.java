package io.saasforge.ai.adapter.provider.managedfunction;

import io.saasforge.managedfunction.application.FunctionDefinition;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.FunctionDefinitionProvider;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class AiChatCompletionFunctionDefinitionProvider implements FunctionDefinitionProvider {

    public static final String FUNCTION_CODE = "ai.chat-completion";
    public static final int MAX_PAYLOAD_BYTES = 256 * 1024;
    private static final Set<String> FORBIDDEN_INPUT_KEYS = Set.of("baseUrl", "apiKey", "tenantId", "userId");
    private static final Set<String> ALLOWED_ROLES = Set.of("system", "user", "assistant");

    private final Duration timeout;

    public AiChatCompletionFunctionDefinitionProvider(Duration timeout) {
        this.timeout = Objects.requireNonNull(timeout, "timeout must not be null");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    @Override
    public List<FunctionDefinition> definitions() {
        return List.of(new FunctionDefinition(
                FUNCTION_CODE,
                Set.of(InvocationMode.SYNC),
                Set.of(
                        ManagedFunctionTransport.LOCAL,
                        ManagedFunctionTransport.DIRECT_HTTP,
                        ManagedFunctionTransport.ALIYUN_FC,
                        ManagedFunctionTransport.TENCENT_SCF,
                        ManagedFunctionTransport.HUAWEI_FUNCTIONGRAPH
                ),
                timeout,
                MAX_PAYLOAD_BYTES,
                MAX_PAYLOAD_BYTES,
                AiChatCompletionFunctionDefinitionProvider::validInput,
                AiChatCompletionFunctionDefinitionProvider::validOutput
        ));
    }

    static boolean validInput(Map<String, Object> input) {
        if (input == null || input.isEmpty()) {
            return false;
        }
        for (String forbidden : FORBIDDEN_INPUT_KEYS) {
            if (input.containsKey(forbidden)) {
                return false;
            }
        }
        if (!(input.get("model") instanceof String model) || model.isBlank()) {
            return false;
        }
        if (!(input.get("messages") instanceof List<?> messages) || messages.isEmpty()) {
            return false;
        }
        for (Object message : messages) {
            if (!validMessage(message)) {
                return false;
            }
        }
        return true;
    }

    static boolean validOutput(Map<String, Object> output) {
        if (output == null || !(output.get("content") instanceof Map<?, ?>)) {
            return false;
        }
        return validOptionalTokenCount(output.get("promptTokens"))
                && validOptionalTokenCount(output.get("completionTokens"));
    }

    private static boolean validMessage(Object message) {
        if (!(message instanceof Map<?, ?> rawMessage)) {
            return false;
        }
        Object role = rawMessage.get("role");
        if (!(role instanceof String roleText) || !ALLOWED_ROLES.contains(roleText)) {
            return false;
        }
        return rawMessage.containsKey("content") && rawMessage.get("content") != null;
    }

    private static boolean validOptionalTokenCount(Object value) {
        if (value == null) {
            return true;
        }
        if (!(value instanceof Number number)) {
            return false;
        }
        return number.intValue() >= 0;
    }
}
