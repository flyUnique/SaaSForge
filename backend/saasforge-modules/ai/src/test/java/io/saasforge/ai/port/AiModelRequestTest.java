package io.saasforge.ai.port;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiModelRequestTest {

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();

    @Test
    void rejectsNonFiniteTemperatureBeforeProviderInvocation() {
        assertThatThrownBy(() -> new AiModelRequest("profile", "model", List.of(AiMessage.userText("question")), Double.NaN, 10, Duration.ofSeconds(1), null, java.util.List.of(), io.saasforge.ai.port.AiToolChoiceMode.NONE, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void copiesAuthoritativeMultimodalMessages() {
        List<AiContentPart> parts = new ArrayList<>();
        parts.add(AiContentPart.text("inspect this document"));
        parts.add(AiContentPart.imageUrl(URI.create("https://files.example.test/document.png")));
        parts.add(AiContentPart.fileUrl(
                URI.create("https://files.example.test/document.pdf"),
                "document.pdf",
                "application/pdf"
        ));

        AiModelRequest request = new AiModelRequest("structured-default", "gpt-vision", List.of(
                        AiMessage.systemText("return structured JSON"),
                        new AiMessage(AiMessageRole.USER, parts)
                ), 0.1, 500, Duration.ofSeconds(30), null, java.util.List.of(), io.saasforge.ai.port.AiToolChoiceMode.NONE, null);
        parts.clear();

        assertThat(request.messages().get(0).textContent()).isEqualTo("return structured JSON");
        assertThat(request.messages().get(1).textContent()).isEqualTo("inspect this document");
        assertThat(request.messages()).hasSize(2);
        assertThat(request.messages().get(1).contentParts()).hasSize(3);
        assertThatThrownBy(() -> request.messages().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> request.messages().get(1).contentParts().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void textMessagesUseTheSameExplicitModelContract() {
        AiModelRequest request = new AiModelRequest("structured-default", "gpt-text", java.util.List.of(io.saasforge.ai.port.AiMessage.systemText("system prompt"), io.saasforge.ai.port.AiMessage.userText("user prompt")), 0.1, 500, Duration.ofSeconds(30), null, java.util.List.of(), io.saasforge.ai.port.AiToolChoiceMode.NONE, null);

        assertThat(request.messages()).hasSize(2);
        assertThat(request.messages().get(0).role()).isEqualTo(AiMessageRole.SYSTEM);
        assertThat(request.messages().get(0).contentParts())
                .containsExactly(AiContentPart.text("system prompt"));
        assertThat(request.messages().get(1).role()).isEqualTo(AiMessageRole.USER);
        assertThat(request.messages().get(1).contentParts())
                .containsExactly(AiContentPart.text("user prompt"));
        assertThat(request.responseSchema()).isNull();
        assertThat(request.tools()).isEmpty();
        assertThat(request.toolChoiceMode()).isEqualTo(AiToolChoiceMode.NONE);

        AiModelResponse response = new AiModelResponse(
                "provider-1",
                objectMapper.createObjectNode().put("summary", "ok"),
                1,
                1
        );
        assertThat(response.stopReason()).isEqualTo(AiStopReason.COMPLETED);
        assertThat(response.toolIntents()).isEmpty();
    }

    @Test
    void toolMessagesRequireMetadataAndNonToolMessagesRejectMetadata() throws Exception {
        AiMessage toolResult = AiMessage.toolResult(
                "call-1",
                "company.lookup",
                objectMapper.readTree("{\"companyNo\":\"12345678\"}")
        );

        assertThat(toolResult.role()).isEqualTo(AiMessageRole.TOOL);
        assertThat(toolResult.toolCallId()).isEqualTo("call-1");
        assertThat(toolResult.toolName()).isEqualTo("company.lookup");
        assertThat(toolResult.contentParts()).containsExactly(AiContentPart.text("{\"companyNo\":\"12345678\"}"));

        assertThatThrownBy(() -> new AiMessage(AiMessageRole.TOOL, List.of(AiContentPart.text("{}"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("toolCallId");
        assertThatThrownBy(() -> new AiMessage(
                AiMessageRole.USER,
                List.of(AiContentPart.text("hi")),
                "call-1",
                "company.lookup"
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tool metadata");
    }

    @Test
    void requestToolDefinitionsAndToolIntentsDefensivelyCopyJsonAndCollections() {
        ObjectNode inputSchema = objectMapper.createObjectNode();
        inputSchema.put("type", "object");
        inputSchema.putObject("properties")
                .putObject("companyNo")
                .put("type", "string");
        ObjectNode arguments = objectMapper.createObjectNode().put("companyNo", "12345678");
        ObjectNode responseSchema = objectMapper.createObjectNode().put("type", "object");
        AiToolDefinition definition = new AiToolDefinition(
                "company.lookup",
                1,
                "Lookup company by number.",
                inputSchema
        );
        AiToolIntent intent = new AiToolIntent("company.lookup", 1, arguments);

        AiModelRequest request = new AiModelRequest(
                "structured-default",
                "gpt-tool",
                List.of(AiMessage.userText("lookup")),
                0.1,
                200,
                Duration.ofSeconds(30),
                responseSchema,
                List.of(definition),
                AiToolChoiceMode.AUTO,
                null
        );
        AiModelResponse response = new AiModelResponse(
                "provider-1",
                objectMapper.createObjectNode(),
                1,
                1,
                AiStopReason.TOOL_INTENT,
                List.of(intent)
        );

        inputSchema.put("mutated", true);
        arguments.put("mutated", true);
        responseSchema.put("mutated", true);
        ((ObjectNode) definition.inputSchema()).put("accessorMutated", true);
        ((ObjectNode) intent.arguments()).put("accessorMutated", true);
        ((ObjectNode) request.responseSchema()).put("accessorMutated", true);

        assertThat(definition.inputSchema().has("mutated")).isFalse();
        assertThat(definition.inputSchema().has("accessorMutated")).isFalse();
        assertThat(intent.arguments().has("mutated")).isFalse();
        assertThat(intent.arguments().has("accessorMutated")).isFalse();
        assertThat(request.responseSchema().has("mutated")).isFalse();
        assertThat(request.responseSchema().has("accessorMutated")).isFalse();
        assertThatThrownBy(() -> request.tools().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThat(response.stopReason()).isEqualTo(AiStopReason.TOOL_INTENT);
        assertThat(response.toolIntents()).containsExactly(intent);
        assertThatThrownBy(() -> response.toolIntents().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThat(AiProviderCapability.class.getEnumConstants())
                .containsExactly(
                        AiProviderCapability.MULTI_MESSAGE,
                        AiProviderCapability.STRUCTURED_OUTPUT,
                        AiProviderCapability.NATIVE_TOOL_CALLING,
                        AiProviderCapability.TOKEN_STREAMING
                );
        assertThat(Set.copyOf(request.tools())).containsExactly(definition);
    }
}
