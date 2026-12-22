package io.saasforge.esign.port;

import io.saasforge.esign.domain.EsignSignField;

import java.util.List;

public interface EsignSignFieldRepository {
    void saveAll(List<EsignSignField> signFields);
    List<EsignSignField> findByFlowId(Long tenantId, Long flowId);
}
