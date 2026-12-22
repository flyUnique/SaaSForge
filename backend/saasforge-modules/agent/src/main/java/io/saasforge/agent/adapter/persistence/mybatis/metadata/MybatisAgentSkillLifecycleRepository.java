package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.skill.AgentSkillDefinition;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.port.metadata.AgentSkillLifecycleRepository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

public final class MybatisAgentSkillLifecycleRepository implements AgentSkillLifecycleRepository {

    private final AgentSkillLifecycleMapper mapper;

    public MybatisAgentSkillLifecycleRepository(AgentSkillLifecycleMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper);
    }

    @Override
    public void lockRequest(Key key) {
        requireTransaction();
        mapper.lockRequest("agent-skill-operation:" + AgentCanonicalJson.sha256Value(key));
    }

    @Override
    public Optional<Receipt> find(Key key) {
        return Optional.ofNullable(mapper.find(Objects.requireNonNull(key)));
    }

    @Override
    public void append(Fact fact) {
        requireTransaction();
        if (mapper.append(fact) != 1) {
            throw new IllegalStateException("agent skill action was not recorded");
        }
    }

    @Override
    public boolean abandonStaged(AgentSkillRelease release, Instant occurredAt) {
        requireTransaction();
        AgentMetadataPersistenceSupport.requireScope(release.scope());
        return mapper.abandonStaged(release, occurredAt) == 1;
    }

    @Override
    public boolean deleteEmptyDefinition(AgentSkillDefinition definition, long expectedVersionNo) {
        requireTransaction();
        AgentMetadataPersistenceSupport.requireScope(definition.scope());
        return mapper.deleteEmptyDefinition(definition, expectedVersionNo) == 1;
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("agent skill lifecycle action requires a writable transaction");
        }
    }
}
