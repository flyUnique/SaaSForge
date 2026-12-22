package io.saasforge.esign.support;

import io.saasforge.esign.domain.EsignSignField;
import io.saasforge.esign.port.EsignSignFieldRepository;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class InMemoryEsignSignFieldRepository implements EsignSignFieldRepository {

    private final Map<Long, EsignSignField> signFields = new LinkedHashMap<>();

    @Override
    public synchronized void saveAll(List<EsignSignField> signFields) {
        signFields.forEach(signField -> this.signFields.put(signField.id(), signField));
    }

    @Override
    public synchronized List<EsignSignField> findByFlowId(Long tenantId, Long flowId) {
        return signFields.values().stream()
                .filter(signField -> signField.tenantId().equals(tenantId))
                .filter(signField -> signField.flowId().equals(flowId))
                .toList();
    }
}
