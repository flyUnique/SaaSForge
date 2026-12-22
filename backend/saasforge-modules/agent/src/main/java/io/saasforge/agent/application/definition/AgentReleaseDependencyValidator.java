package io.saasforge.agent.application.definition;


import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding;
import io.saasforge.agent.core.definition.AgentReleaseSkillBinding;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillContentHasher;
import io.saasforge.agent.core.skill.AgentSkillDependencyTraversal;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
import io.saasforge.agent.core.skill.AgentSkillRuntimePolicy;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Rechecks immutable dependency bindings against current availability immediately before
 * activation.
 */
public final class AgentReleaseDependencyValidator {
    private final AgentCapabilityRepository capabilities;
    private final AgentSkillReleaseRepository skills;
    private final List<CapabilityExecutor> executors;

    public AgentReleaseDependencyValidator(
            AgentCapabilityRepository capabilities,
            AgentSkillReleaseRepository skills,
            List<CapabilityExecutor> executors) {
        this.capabilities = capabilities;
        this.skills = skills;
        this.executors = List.copyOf(executors);
    }

    void validate(
            SecurityContext context,
            MetadataOwner accessScope,
            AgentRelease release,
            AgentModelProfileCompatibilityPort models) {
        models.requireCompatible(context, release.content());
        lockForPublication(accessScope, validate(accessScope, release.capabilityBindings(), release.skillBindings()));
    }

    /** Also fence capability-only releases, including their MCP/compensation dependencies. */
    public void lockForPublication(MetadataOwner owner, DependencyClosure closure) {
        if (!closure.skills().isEmpty() || !closure.capabilities().isEmpty()) {
            skills.lockPublicationDependencies(owner,
                    closure.capabilities().stream().map(AgentCapabilityVersion::id).toList(),
                    closure.skills().stream().map(AgentSkillRelease::id).toList());
        }
    }

    public DependencyClosure validateContent(SecurityContext original, MetadataOwner owner,
            AgentReleaseContent content, List<AgentReleaseCapabilityBinding> capabilityBindings,
            List<AgentReleaseSkillBinding> skillBindings, AgentModelProfileCompatibilityPort models) {
        models.requireCompatible(original, content);
        return validate(owner, capabilityBindings, skillBindings);
    }

    public DependencyClosure validateSkillContent(MetadataOwner owner, String code,
            io.saasforge.agent.core.skill.AgentSkillContent content,
            List<io.saasforge.agent.core.skill.AgentSkillDependency> skillDependencies,
            List<io.saasforge.agent.core.skill.AgentSkillCapabilityDependency> capabilityDependencies) {
        AgentSkillRuntimePolicy.requireSupported(content);
        if (skillDependencies.size() > AgentSkillDependencyTraversal.MAX_SKILLS || capabilityDependencies.size() > AgentSkillDependencyTraversal.MAX_SKILLS)
            throw invalid("AGENT_SKILL_DEPENDENCY_LIMIT", "AGENT_SKILL_DEPENDENCY_LIMIT");
        Map<Long, AgentCapabilityVersion> closureCapabilities = new LinkedHashMap<>();
        Map<Long, AgentSkillRelease> closureSkills = new LinkedHashMap<>();
        var traversal = new AgentSkillDependencyTraversal();
        for (var dependency : capabilityDependencies) {
            var row = capability(owner, dependency.capabilityVersionId(), dependency.capabilityRef());
            closureCapabilities.put(row.id(), row);
        }
        for (var dependency : skillDependencies) {
            if (dependency.skillRef().skillCode().equals(code)) throw invalid("AGENT_SKILL_DEPENDENCY_SELF_REFERENCE", "AGENT_SKILL_DEPENDENCY_SELF_REFERENCE");
            validateSkill(skill(owner, dependency.skillReleaseId(), dependency.skillRef()), traversal, closureCapabilities, closureSkills);
        }
        if (closureCapabilities.size() > AgentSkillDependencyTraversal.MAX_SKILLS || closureSkills.size() > AgentSkillDependencyTraversal.MAX_SKILLS)
            throw invalid("AGENT_SKILL_DEPENDENCY_LIMIT", "AGENT_SKILL_DEPENDENCY_LIMIT");
        return new DependencyClosure(List.copyOf(closureCapabilities.values()), List.copyOf(closureSkills.values()));
    }

    private DependencyClosure validate(MetadataOwner accessScope,
            List<AgentReleaseCapabilityBinding> capabilityBindings,
            List<AgentReleaseSkillBinding> skillBindings) {
        Map<Long, AgentCapabilityVersion> closureCapabilities = new LinkedHashMap<>();
        Map<Long, AgentSkillRelease> closureSkills = new LinkedHashMap<>();
        if ((capabilityBindings.size() > AgentSkillDependencyTraversal.MAX_SKILLS
                        || skillBindings.size() > AgentSkillDependencyTraversal.MAX_SKILLS)) {
            throw invalid("AGENT_SKILL_DEPENDENCY_LIMIT", "AGENT_SKILL_DEPENDENCY_LIMIT");
        }
        for (var binding : capabilityBindings) {
            var capability =
                    capability(
                            accessScope,
                            binding.capabilityVersionId(),
                            binding.capabilityRef());
            if (capability.riskLevel() != binding.riskLevel()
                    || capability.minimumApprovalMode() != binding.minimumApprovalMode()) {
                throw invalid(
                        "AGENT_CAPABILITY_BINDING_CHANGED", "agent capability binding has changed");
            }
            closureCapabilities.put(capability.id(), capability);
        }
        var traversal = new AgentSkillDependencyTraversal();
        for (var binding : skillBindings) {
            var skill = skill(accessScope, binding.skillReleaseId(), binding.skillRef());
            if (!skill.contentHash().equals(binding.contentHash())) {
                throw invalid(
                        "AGENT_SKILL_BINDING_CHANGED", "agent skill content binding has changed");
            }
            validateSkill(
                    skill,
                    traversal,
                    closureCapabilities,
                    closureSkills);
        }
        return new DependencyClosure(
                List.copyOf(closureCapabilities.values()), List.copyOf(closureSkills.values()));
    }

    private AgentCapabilityVersion capability(
            MetadataOwner scope, Long id, AgentCapabilityRef ref) {
        var version =
                capabilities
                        .findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), id)
                        .filter(row -> row.ref().equals(ref))
                        .orElseThrow(
                                () ->
                                        new AgentMetadataNotFoundException(
                                                "agent bound capability version not found"));
        if (!visible(scope, version.scope())) {
            String code = "AGENT_CAPABILITY_BINDING_UNAVAILABLE";
            throw invalid(code, code);
        }
        if (version.status() != AgentCapabilityVersionStatus.ACTIVE) {
            throw invalid("AGENT_CAPABILITY_NOT_ACTIVE", "agent capability version is not ACTIVE");
        }
        if (executors.stream()
                .noneMatch(
                        executor ->
                                executor.executionTarget() == version.executionTarget()
                                        && executor.supports(version))) {
            throw invalid(
                    "AGENT_CAPABILITY_EXECUTOR_UNAVAILABLE",
                    "agent capability executor is unavailable");
        }
        return version;
    }

    private AgentSkillRelease skill(
            MetadataOwner scope, Long id, AgentSkillRef ref) {
        var release =
                skills.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), id)
                        .filter(row -> row.releaseNo() == ref.releaseNo())
                        .orElseThrow(
                                () ->
                                        new AgentMetadataNotFoundException(
                                                "agent bound skill release not found"));
        if (release.status() != AgentSkillReleaseStatus.ACTIVE) {
            throw invalid("AGENT_SKILL_NOT_ACTIVE", "agent skill release is not ACTIVE");
        }
        if ((!visible(scope, release.scope())
                        || skills.findVisibleByDefinitionCodeAndReleaseNo(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(release.scope()), ref.skillCode(), ref.releaseNo())
                                .filter(
                                        row ->
                                                row.id().equals(id)
                                                        && row.scope().equals(release.scope()))
                                .isEmpty()
                        || !release.contentHash()
                                .equals(
                                        AgentSkillContentHasher.sha256Hex(
                                                release.content(),
                                                release.skillDependencies(),
                                                release.capabilityDependencies())))) {
            String code = "AGENT_SKILL_BINDING_INVALID";
            throw invalid(code, code);
        }
        return release;
    }

    private void validateSkill(
            AgentSkillRelease release,
            AgentSkillDependencyTraversal traversal,
            Map<Long, AgentCapabilityVersion> closureCapabilities,
            Map<Long, AgentSkillRelease> closureSkills) {
        if (!traversal.enter(release.id())) return;
        MetadataOwner scope = release.scope();
        AgentSkillRuntimePolicy.requireSupported(release.content());
        closureSkills.put(release.id(), release);
        if ((closureSkills.size() > AgentSkillDependencyTraversal.MAX_SKILLS
                        || release.capabilityDependencies().size() > AgentSkillDependencyTraversal.MAX_SKILLS
                        || release.skillDependencies().size() > AgentSkillDependencyTraversal.MAX_SKILLS)) {
            throw invalid("AGENT_SKILL_DEPENDENCY_LIMIT", "AGENT_SKILL_DEPENDENCY_LIMIT");
        }
        for (var dependency : release.capabilityDependencies()) {
            // Availability is checked here; this never grants capabilities beyond the Agent
            // release's tool whitelist.
            var capability =
                    capability(
                            scope,
                            dependency.capabilityVersionId(),
                            dependency.capabilityRef());
            closureCapabilities.put(capability.id(), capability);
            if (closureCapabilities.size() > AgentSkillDependencyTraversal.MAX_SKILLS) {
                throw invalid("AGENT_SKILL_DEPENDENCY_LIMIT", "AGENT_SKILL_DEPENDENCY_LIMIT");
            }
        }
        for (var dependency : release.skillDependencies()) {
            validateSkill(
                    skill(scope, dependency.skillReleaseId(), dependency.skillRef()),
                    traversal,
                    closureCapabilities,
                    closureSkills);
        }
        traversal.leave(release.id());
    }

    public record DependencyClosure(
            List<AgentCapabilityVersion> capabilities, List<AgentSkillRelease> skills) {
        public DependencyClosure {
            capabilities = List.copyOf(capabilities);
            skills = List.copyOf(skills);
        }
    }

    public static boolean visible(MetadataOwner access, MetadataOwner row) {
        return access.appId().equals(row.appId())
                && ((row.scope() == io.saasforge.metadata.MetadataScope.APP) || Objects.equals(access.tenantId(), row.tenantId()));
    }

    private static ApplicationException invalid(String code, String message) {
        return new ApplicationException(ErrorType.BUSINESS, code, message);
    }
}
