package io.saasforge.esign.adapter.persistence.mybatis;

import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.port.EsignSignerRepository;

import java.util.List;
import java.util.Objects;

public final class MybatisPlusEsignSignerRepository implements EsignSignerRepository {

    private final EsignSignerMapper mapper;

    public MybatisPlusEsignSignerRepository(EsignSignerMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
    }

    @Override
    public void saveAll(List<EsignSigner> signers) {
        Objects.requireNonNull(signers, "signers must not be null");
        for (EsignSigner signer : signers) {
            EsignSignerEntity entity = EsignEntityConverter.toSignerEntity(
                    Objects.requireNonNull(signer, "signer must not be null"));
            if (mapper.updateSigner(entity) == 0) {
                if (mapper.existsByIdAndTenantId(entity.getId(), entity.getTenantId())) {
                    throw new IllegalStateException("esign signer was modified concurrently");
                }
                mapper.insertSigner(entity);
            }
        }
    }

    @Override
    public List<EsignSigner> findByFlowId(Long tenantId, Long flowId) {
        return mapper.selectSignersByFlowId(
                        Objects.requireNonNull(tenantId, "tenantId must not be null"),
                        Objects.requireNonNull(flowId, "flowId must not be null"))
                .stream()
                .map(EsignEntityConverter::toSigner)
                .toList();
    }
}
