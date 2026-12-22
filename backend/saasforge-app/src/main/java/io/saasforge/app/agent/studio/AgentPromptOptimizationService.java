package io.saasforge.app.agent.studio;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.application.AiExecutionResult;
import io.saasforge.ai.application.ExecuteAiUseCaseCommand;
import io.saasforge.ai.application.SynchronousStructuredAiService;
import io.saasforge.security.SecurityContext;

import java.util.Map;
import java.util.Objects;

public final class AgentPromptOptimizationService {

    public static final String USE_CASE_CODE = "agent-prompt-optimizer";

    public record Result(Long invocationId, String optimizedPrompt, JsonNode explanation, boolean idempotent) {}

    private final SynchronousStructuredAiService ai;
    private final ObjectMapper json;

    public AgentPromptOptimizationService(SynchronousStructuredAiService ai, ObjectMapper json) {
        this.ai = Objects.requireNonNull(ai, "ai must not be null");
        this.json = Objects.requireNonNull(json, "json must not be null");
    }

    public Result optimize(
            SecurityContext context,
            Long definitionId,
            String instruction,
            String goal,
            String idempotencyKey
    ) {
        String prompt = requiredText(instruction, "instruction");
        AiExecutionResult result = ai.execute(new ExecuteAiUseCaseCommand(
                context,
                USE_CASE_CODE,
                Map.of(
                        "currentPrompt", json.getNodeFactory().textNode(prompt),
                        "optimizationGoal", json.getNodeFactory().textNode(requiredText(goal, "goal"))
                ),
                "AGENT_DEFINITION",
                Objects.requireNonNull(definitionId, "definitionId must not be null").toString(),
                requiredText(idempotencyKey, "idempotencyKey")
        ));
        JsonNode output = result.output();
        String optimized = output.path("optimizedPrompt").asText("").trim();
        if (optimized.isEmpty()) {
            throw new IllegalStateException("AGENT_PROMPT_OPTIMIZATION_OUTPUT_INVALID");
        }
        return new Result(result.invocationId(), optimized, output.path("explanation").deepCopy(), result.idempotent());
    }

    private static String requiredText(String value, String field) {
        String text = Objects.requireNonNull(value, field + " must not be null").trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return text;
    }
}
