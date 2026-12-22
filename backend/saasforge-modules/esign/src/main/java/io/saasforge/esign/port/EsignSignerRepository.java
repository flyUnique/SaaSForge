package io.saasforge.esign.port;

import io.saasforge.esign.domain.EsignSigner;

import java.util.List;

public interface EsignSignerRepository {
    void saveAll(List<EsignSigner> signers);
    List<EsignSigner> findByFlowId(Long tenantId, Long flowId);
}
