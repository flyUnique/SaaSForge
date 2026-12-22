package io.saasforge.app.agent.schedule;

import io.saasforge.agent.core.scope.AgentRuntimeScope;

import java.util.List;
import java.util.Optional;

public interface AgentScheduleBindingRepository {

    void insert(AgentScheduleBinding binding);

    Optional<AgentScheduleBinding> findById(AgentRuntimeScope scope, Long bindingId);

    List<AgentScheduleBinding> listByDefinition(AgentRuntimeScope scope, Long definitionId);
}
