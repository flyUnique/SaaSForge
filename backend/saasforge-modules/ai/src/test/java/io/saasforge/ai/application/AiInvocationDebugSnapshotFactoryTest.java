package io.saasforge.ai.application;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.core.AiInvocationPayloadContext;
import io.saasforge.ai.core.AiInvocationType;
import io.saasforge.ai.core.AiPayloadDigest;
import io.saasforge.ai.port.AiInvocationPayloadCodec;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AiInvocationDebugSnapshotFactoryTest {

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
    private final AiInvocationPayloadCodec codec = mock(AiInvocationPayloadCodec.class);

    @Test
    void createsUsefulSnapshotWithoutPersistingPromptSchemaOrUrls() throws Exception {
        when(codec.fingerprint(any(), any())).thenReturn(new AiPayloadDigest("a".repeat(64)));
        JsonNode request = objectMapper.readTree("""
                {
                  "modelProfileCode":"agent-default",
                  "modelName":"gpt-private",
                  "temperature":0.2,
                  "maxOutputTokens":512,
                  "timeoutMillis":30000,
                  "toolChoiceMode":"AUTO",
                  "responseJsonSchema":{"type":"object","properties":{"secret":{"type":"string"}}},
                  "messages":[
                    {"role":"SYSTEM","contentParts":[{"type":"TEXT","text":"private system prompt"}]},
                    {"role":"USER","contentParts":[{"type":"FILE_URL","url":"https://secret.example/file","filename":"bank.pdf","contentType":"application/pdf"}]}
                  ],
                  "tools":[{"code":"bank.lookup","version":2,"description":"private tool text","inputSchema":{"secret":"value"}}]
                }
                """);

        String snapshot = new AiInvocationDebugSnapshotFactory(objectMapper, codec).create(
                new AiInvocationPayloadContext(1L, 10L, 9001L, AiInvocationType.AGENT_MODEL_TURN,
                        AiInvocationPayloadContext.Purpose.REQUEST),
                request
        );

        assertThat(snapshot)
                .contains("agent-default", "gpt-private", "messageCount", "contentFingerprint", "bank.lookup")
                .doesNotContain("private system prompt", "secret.example", "bank.pdf", "private tool text", "\"secret\":\"value\"");
    }
}
