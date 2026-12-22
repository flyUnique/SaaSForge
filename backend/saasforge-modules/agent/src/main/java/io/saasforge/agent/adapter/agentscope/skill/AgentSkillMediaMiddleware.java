package io.saasforge.agent.adapter.agentscope.skill;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolCallParam;
import io.agentscope.core.tool.Toolkit;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;

/** Runs after the SDK reinstalls its native loader; keeps catalog resolution and tool semantics. */
public final class AgentSkillMediaMiddleware implements MiddlewareBase {
    private static final String LOAD_TOOL = "load_skill_through_path";
    private final ReleasedAgentSkillRepository skills;

    public AgentSkillMediaMiddleware(ReleasedAgentSkillRepository skills) {
        this.skills = Objects.requireNonNull(skills);
    }

    @Override
    public Mono<String> onSystemPrompt(Agent agent, RuntimeContext runtime, String prompt) {
        Toolkit toolkit = agent.getToolkit();
        AgentTool delegate = toolkit.getTool(LOAD_TOOL);
        if (delegate != null && !(delegate instanceof MediaLoadTool)) {
            toolkit.removeTool(LOAD_TOOL);
            toolkit.registerAgentTool(new MediaLoadTool(delegate, skills));
        }
        return Mono.just(prompt);
    }

    private record MediaLoadTool(AgentTool delegate, ReleasedAgentSkillRepository skills) implements AgentTool {
        @Override public String getName() { return delegate.getName(); }
        @Override public String getDescription() { return delegate.getDescription(); }
        @Override public Map<String, Object> getParameters() { return delegate.getParameters(); }
        @Override public Boolean getStrict() { return delegate.getStrict(); }
        @Override public Map<String, Object> getOutputSchema() { return delegate.getOutputSchema(); }
        @Override public boolean isReadOnly() { return delegate.isReadOnly(); }

        @Override
        public Mono<ToolResultBlock> callAsync(ToolCallParam parameter) {
            return delegate.callAsync(parameter).map(result -> {
                // The native loader's text result is normalized by ToolExecutor after this call.
                if ((result.getState() != ToolResultState.SUCCESS && result.getState() != ToolResultState.RUNNING)
                        || result.isSuspended()
                        || !"SKILL.md".equals(parameter.getInput().get("path"))
                        || !(parameter.getInput().get("skillId") instanceof String id)) return result;
                var output = new ArrayList<ContentBlock>(result.getOutput());
                output.addAll(skills.mediaFor(id));
                return new ToolResultBlock(result.getId(), result.getName(), output, result.getMetadata(), result.getState());
            });
        }
    }
}
