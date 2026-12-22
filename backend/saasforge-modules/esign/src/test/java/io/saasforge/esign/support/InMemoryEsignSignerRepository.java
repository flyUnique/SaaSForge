package io.saasforge.esign.support;

import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.port.EsignSignerRepository;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class InMemoryEsignSignerRepository implements EsignSignerRepository {

    private final Map<Long, EsignSigner> signers = new LinkedHashMap<>();

    @Override
    public synchronized void saveAll(List<EsignSigner> signers) {
        signers.forEach(signer -> this.signers.put(signer.id(), signer));
    }

    @Override
    public synchronized List<EsignSigner> findByFlowId(Long tenantId, Long flowId) {
        return signers.values().stream()
                .filter(signer -> signer.tenantId().equals(tenantId))
                .filter(signer -> signer.flowId().equals(flowId))
                .toList();
    }
}
