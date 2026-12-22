package io.saasforge.agent.adapter.persistence.mybatis.session;

import java.time.Instant;

public final class AgentSessionLeaseRow {
    public Long id;
    public long fence;
    public Instant leaseUntil;
}
