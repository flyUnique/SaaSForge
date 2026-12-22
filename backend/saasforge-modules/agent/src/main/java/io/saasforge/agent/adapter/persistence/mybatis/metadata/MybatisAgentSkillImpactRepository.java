package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import io.saasforge.agent.port.metadata.AgentSkillImpactRepository;

import java.util.Objects;
import java.util.Optional;

public final class MybatisAgentSkillImpactRepository implements AgentSkillImpactRepository {
    private final AgentSkillImpactMapper mapper;

    public MybatisAgentSkillImpactRepository(AgentSkillImpactMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper);
    }

    @Override
    public Optional<Page> page(Target target, Visibility visibility, long offset, int limit) {
        var rows = mapper.page(target, visibility, offset, limit);
        if (rows.isEmpty()) return Optional.empty();
        var first = rows.getFirst();
        var references = rows.stream().filter(row -> row.kind() != null)
                .map(row -> new Reference(row.kind(), row.scope(), row.code(), row.id(), row.status(),
                        row.depth(), row.blocking(), row.inFlight()))
                .toList();
        return Optional.of(new Page(first.rootStatus(), first.versionNo(), first.blocked(), first.hidden(),
                first.total(), first.blockingTotal(), first.inFlightTotal(), references));
    }

    @Override
    public Optional<Evidence> evidence(Target target, boolean captureBlocked) {
        return Optional.ofNullable(mapper.evidence(target, captureBlocked))
                .map(row -> new Evidence(row.blocked(), row.impactJson()));
    }
}
