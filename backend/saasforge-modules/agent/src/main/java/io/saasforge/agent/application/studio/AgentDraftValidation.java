package io.saasforge.agent.application.studio;

import io.saasforge.agent.core.definition.AgentDraftContent;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class AgentDraftValidation {

    public AgentDraftViews.ValidationResult validate(AgentDraftContent content) {
        List<AgentDraftViews.ValidationIssue> issues = new ArrayList<>();
        if (content.modelProfileCode() == null) {
            issues.add(issue("model", "modelProfileCode", "AGENT_MODEL_REQUIRED", "请选择模型档案"));
        }
        if (content.systemInstruction().isBlank()) {
            issues.add(issue("prompt", "systemInstruction", "AGENT_INSTRUCTION_REQUIRED", "请填写角色指令"));
        }
        if (content.timingPolicy().approvalTtl().compareTo(Duration.ofMillis(content.maxWallClockMillis())) > 0) {
            issues.add(issue(
                    "policy", "timingPolicy.approvalTtl", "AGENT_APPROVAL_TTL_EXCEEDS_RUN_LIFETIME",
                    "审批有效期不能超过单次运行时限"
            ));
        }
        requireUniqueIds(
                content.capabilityBindings().stream().map(binding -> binding.capabilityVersionId()).toList(),
                "tools",
                "capabilityBindings",
                "AGENT_CAPABILITY_DUPLICATED",
                issues
        );
        requireUniqueIds(
                content.skillBindings().stream().map(binding -> binding.skillReleaseId()).toList(),
                "skills",
                "skillBindings",
                "AGENT_SKILL_DUPLICATED",
                issues
        );
        return new AgentDraftViews.ValidationResult(issues.isEmpty(), issues);
    }

    private static void requireUniqueIds(
            List<Long> ids,
            String section,
            String path,
            String code,
            List<AgentDraftViews.ValidationIssue> issues
    ) {
        Set<Long> distinct = new HashSet<>(ids);
        if (distinct.size() != ids.size()) {
            issues.add(issue(section, path, code, "资源不能重复绑定"));
        }
    }

    private static AgentDraftViews.ValidationIssue issue(
            String section,
            String path,
            String code,
            String message
    ) {
        return new AgentDraftViews.ValidationIssue(section, path, code, message);
    }
}
