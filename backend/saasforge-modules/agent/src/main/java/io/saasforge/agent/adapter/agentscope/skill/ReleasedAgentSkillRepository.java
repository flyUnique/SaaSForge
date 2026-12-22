package io.saasforge.agent.adapter.agentscope.skill;


import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillContentHasher;
import io.saasforge.agent.core.skill.AgentSkillApplicability;
import io.saasforge.security.SecurityContext;
import io.saasforge.agent.core.skill.AgentSkillDependencyTraversal;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
import io.saasforge.agent.core.skill.AgentSkillRuntimePolicy;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;

import io.agentscope.core.skill.AgentSkill;
import io.agentscope.core.skill.repository.AgentSkillRepository;
import io.agentscope.core.skill.repository.AgentSkillRepositoryInfo;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** A release-bound, read-only catalog. Resource references never become host filesystem paths. */
public final class ReleasedAgentSkillRepository implements AgentSkillRepository {
    private final MetadataOwner accessScope;
    private final AgentRelease release;
    private final AgentSkillReleaseRepository skills;
    private final Map<Long, String> frozenHashes = new LinkedHashMap<>();
    private final Map<Long, String> selectedHashes = new LinkedHashMap<>();
    private final Map<String, AgentSkillRelease> selectedSkills = new LinkedHashMap<>();
    private java.util.function.Function<AgentSkillRelease, List<io.agentscope.core.message.ContentBlock>> media = skill -> List.of();
    private java.util.function.Supplier<SecurityContext> context = () -> null;
    private java.util.function.Function<AgentSkillRelease, String> bodies = skill -> {
        if (!skill.content().resourceRefs().isEmpty())
            throw new IllegalStateException("AGENT_SKILL_CONTEXT_UNAVAILABLE");
        return skill.content().body();
    };

    public ReleasedAgentSkillRepository withContext(
            java.util.function.Supplier<SecurityContext> context,
            java.util.function.Function<AgentSkillRelease, String> bodies) {
        this.context = Objects.requireNonNull(context);
        this.bodies = Objects.requireNonNull(bodies);
        return this;
    }

    public ReleasedAgentSkillRepository withMedia(
            java.util.function.Function<AgentSkillRelease, List<io.agentscope.core.message.ContentBlock>> media) {
        this.media = Objects.requireNonNull(media);
        return this;
    }

    public synchronized List<io.agentscope.core.message.ContentBlock> mediaFor(String skillId) {
        catalog();
        var skill = selectedSkills.get(skillId);
        if (skill == null) throw unavailable();
        return media.apply(skill);
    }

    public ReleasedAgentSkillRepository(
            MetadataOwner accessScope,
            AgentRelease release,
            AgentSkillReleaseRepository skills) {
        this.accessScope = Objects.requireNonNull(accessScope);
        this.release = Objects.requireNonNull(release);
        this.skills = Objects.requireNonNull(skills);
        requireVisible(release.scope());
    }

    @Override
    public AgentSkill getSkill(String name) {
        AgentSkill skill = catalog().get(name);
        if (skill == null) throw new IllegalArgumentException("AGENT_SKILL_NOT_BOUND");
        return skill;
    }

    @Override
    public List<String> getAllSkillNames() {
        return List.copyOf(catalog().keySet());
    }

    @Override
    public List<AgentSkill> getAllSkills() {
        return List.copyOf(catalog().values());
    }

    @Override
    public boolean skillExists(String name) {
        return catalog().containsKey(name);
    }

    @Override
    public boolean save(List<AgentSkill> value, boolean force) {
        throw readOnly();
    }

    @Override
    public boolean delete(String name) {
        throw readOnly();
    }

    @Override
    public void setWriteable(boolean value) {
        if (value) throw readOnly();
    }

    @Override
    public boolean isWriteable() {
        return false;
    }

    @Override
    public String getSource() {
        return "saasforge-release-" + release.id();
    }

    @Override
    public AgentSkillRepositoryInfo getRepositoryInfo() {
        return new AgentSkillRepositoryInfo("saasforge", getSource(), false);
    }

    public synchronized List<io.saasforge.agent.core.context.AgentSourceReference>
            sourceDependencies(java.time.Instant expiresAt) {
        catalog();
        return selectedHashes.entrySet().stream()
                .map(
                        entry ->
                                new io.saasforge.agent.core.context.AgentSourceReference(
                                        "SKILL", entry.getKey(), entry.getValue(), expiresAt))
                .toList();
    }

    private synchronized Map<String, AgentSkill> catalog() {
        Map<Long, AgentSkillRelease> graph = new LinkedHashMap<>();
        Map<String, Long> identities = new LinkedHashMap<>();
        var traversal = new AgentSkillDependencyTraversal();
        for (var binding : release.skillBindings()) {
            load(binding.skillReleaseId(), binding.skillRef(), binding.contentHash(),
                    graph, identities, traversal);
        }
        SecurityContext current = context.get();
        Map<Long, Boolean> eligible = new LinkedHashMap<>();
        Map<String, AgentSkill> result = new LinkedHashMap<>();
        selectedHashes.clear();
        selectedSkills.clear();
        for (var binding : release.skillBindings()) {
            if (eligible(binding.skillReleaseId(), graph, eligible, current))
                select(binding.skillReleaseId(), binding.skillRef(), graph, result);
        }
        return result;
    }

    private boolean eligible(Long id, Map<Long, AgentSkillRelease> graph,
            Map<Long, Boolean> memo, SecurityContext current) {
        if (memo.containsKey(id)) return memo.get(id);
        var skill = graph.get(id);
        boolean matches = AgentSkillApplicability.matches(skill.content().applicability(), current)
                && skill.skillDependencies().stream()
                        .allMatch(dependency -> eligible(dependency.skillReleaseId(), graph, memo, current));
        memo.put(id, matches);
        return matches;
    }

    private void select(Long id, AgentSkillRef ref, Map<Long, AgentSkillRelease> graph,
            Map<String, AgentSkill> result) {
        if (selectedHashes.containsKey(id)) return;
        var current = graph.get(id);
        selectedHashes.put(id, current.contentHash());
        AgentSkill nativeSkill = new AgentSkill(ref.skillCode(),
                "Released skill " + ref.skillCode(), current.content().body(), Map.of(), getSource()) {
            @Override
            public String getSkillContent() {
                if (!AgentSkillApplicability.matches(current.content().applicability(), context.get()))
                    throw unavailable();
                return bodies.apply(current);
            }
        };
        result.put(ref.skillCode(), nativeSkill);
        selectedSkills.put(nativeSkill.getSkillId(), current);
        for (var dependency : current.skillDependencies())
            select(dependency.skillReleaseId(), dependency.skillRef(), graph, result);
    }

    private void load(Long id, AgentSkillRef ref, String expectedHash,
            Map<Long, AgentSkillRelease> graph, Map<String, Long> identities,
            AgentSkillDependencyTraversal traversal) {
        AgentSkillRelease current = skills.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), id)
                .orElseThrow(ReleasedAgentSkillRepository::unavailable);
        requireVisible(current.scope());
        if (!current.id().equals(id)
                || skills.findVisibleByDefinitionCodeAndReleaseNo(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(current.scope()), ref.skillCode(), ref.releaseNo())
                        .filter(row -> row.id().equals(id) && row.scope().equals(current.scope()))
                        .isEmpty()
                || current.releaseNo() != ref.releaseNo()
                || current.status() != AgentSkillReleaseStatus.ACTIVE
                || expectedHash != null && !expectedHash.equals(current.contentHash())
                || !current.contentHash().equals(AgentSkillContentHasher.sha256Hex(
                        current.content(), current.skillDependencies(), current.capabilityDependencies())))
            throw unavailable();
        AgentSkillRuntimePolicy.requireSupported(current.content());
        String frozen = frozenHashes.putIfAbsent(id, current.contentHash());
        if (frozen != null && !frozen.equals(current.contentHash())) throw unavailable();
        Long previous = identities.putIfAbsent(ref.skillCode(), id);
        if (previous != null && !previous.equals(id)) throw unavailable();
        if (traversal.enter(id)) {
            graph.put(id, current);
            for (var dependency : current.skillDependencies())
                load(dependency.skillReleaseId(), dependency.skillRef(), null, graph, identities, traversal);
            traversal.leave(id);
        }
    }

    private void requireVisible(MetadataOwner scope) {
        if (!scope.appId().equals(accessScope.appId())
                || scope.tenantId() != null && !scope.tenantId().equals(accessScope.tenantId())) {
            throw unavailable();
        }
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("AGENT_SKILL_BINDING_UNAVAILABLE");
    }

    private static UnsupportedOperationException readOnly() {
        return new UnsupportedOperationException("AGENT_SKILL_READ_ONLY");
    }
}
