package io.saasforge.agent.adapter.persistence.mybatis.session;

import io.saasforge.agent.core.session.AgentSessionLease;

import org.apache.ibatis.annotations.Param;

import java.util.List;

/** Implemented by the two fixed-table mappers. Every operation runs under the session row lock. */
public interface AgentScopeContentMapper {
    AgentScopeContentEntity find(
            @Param("lease") AgentSessionLease lease,
            @Param("namespace") String namespace,
            @Param("path") String path);

    List<AgentScopeContentEntity> list(
            @Param("lease") AgentSessionLease lease,
            @Param("namespace") String namespace,
            @Param("limit") int limit,
            @Param("offset") int offset);

    AgentScopeContentEntity write(
            @Param("lease") AgentSessionLease lease,
            @Param("namespace") String namespace,
            @Param("entity") AgentScopeContentEntity entity,
            @Param("expected") long expected);

    int delete(
            @Param("lease") AgentSessionLease lease,
            @Param("namespace") String namespace,
            @Param("path") String path);

    long bytes(@Param("lease") AgentSessionLease lease);

    int count(@Param("lease") AgentSessionLease lease);

    boolean expired(@Param("lease") AgentSessionLease lease);
}
