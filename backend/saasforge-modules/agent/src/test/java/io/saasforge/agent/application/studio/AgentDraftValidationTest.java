package io.saasforge.agent.application.studio;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.definition.AgentDraftContent;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AgentDraftValidationTest {

    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    private final AgentDraftValidation validation = new AgentDraftValidation();

    @Test
    void reportsApprovalTtlLongerThanRunDeadlineBeforePreviewOrPublish() throws Exception {
        AgentDraftViews.ValidationResult result = validation.validate(content("PT5M0.001S"));

        assertThat(result.valid()).isFalse();
        assertThat(result.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.path()).isEqualTo("timingPolicy.approvalTtl");
            assertThat(issue.code()).isEqualTo("AGENT_APPROVAL_TTL_EXCEEDS_RUN_LIFETIME");
        });
    }

    @Test
    void allowsApprovalTtlEqualToRunDeadline() throws Exception {
        assertThat(validation.validate(content("PT5M")).valid()).isTrue();
    }

    private AgentDraftContent content(String approvalTtl) throws Exception {
        ObjectNode tree = mapper.valueToTree(AgentDraftContent.empty());
        tree.put("modelProfileCode", "structured-default");
        tree.put("systemInstruction", "Answer the user.");
        tree.put("maxWallClockMillis", 300_000L);
        tree.putObject("timingPolicy").put("approvalTtl", approvalTtl);
        return mapper.treeToValue(tree, AgentDraftContent.class);
    }
}
