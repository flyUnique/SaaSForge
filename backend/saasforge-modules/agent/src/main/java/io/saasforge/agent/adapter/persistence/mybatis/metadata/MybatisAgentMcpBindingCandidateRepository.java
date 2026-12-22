package io.saasforge.agent.adapter.persistence.mybatis.metadata;


import io.saasforge.agent.core.mcp.AgentMcpMemberSchemas.MemberType;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentMcpBindingCandidateRepository;

import java.util.List;
import java.util.Objects;

public final class MybatisAgentMcpBindingCandidateRepository implements AgentMcpBindingCandidateRepository {
    private final AgentMcpConnectionMapper mapper;
    public MybatisAgentMcpBindingCandidateRepository(AgentMcpConnectionMapper mapper) { this.mapper = Objects.requireNonNull(mapper); }
    @Override public List<Candidate> page(MetadataOwner scope, MemberType type, int offset, int limit, String search) {
        Objects.requireNonNull(scope); Objects.requireNonNull(type);
        if (!(scope.scope() == io.saasforge.metadata.MetadataScope.TENANT) || offset < 0 || limit < 1 || limit > 100 || search == null || search.length() > 256)
            throw new IllegalArgumentException("invalid MCP binding candidate page");
        return List.copyOf(mapper.selectBindingCandidates(scope.appId(), scope.tenantId(), type.name(), offset, limit, search));
    }
}
