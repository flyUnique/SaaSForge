package io.saasforge.agent.port.metadata;


import io.saasforge.agent.core.mcp.AgentMcpMemberSchemas.MemberType;
import io.saasforge.metadata.MetadataOwner;

import java.util.List;

/** Bounded references to members of each connection's latest current discovery; no credentials. */
public interface AgentMcpBindingCandidateRepository {
    List<Candidate> page(MetadataOwner scope, MemberType type, int offset, int limit, String search);
    record Candidate(Long connectionId, Long snapshotId, String memberCode) { }
}
