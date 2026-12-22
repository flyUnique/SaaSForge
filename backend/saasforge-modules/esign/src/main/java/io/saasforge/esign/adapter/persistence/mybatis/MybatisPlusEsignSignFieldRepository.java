package io.saasforge.esign.adapter.persistence.mybatis;

import io.saasforge.esign.domain.EsignSignField;
import io.saasforge.esign.port.EsignSignFieldRepository;

import java.util.List;
import java.util.Objects;

public final class MybatisPlusEsignSignFieldRepository implements EsignSignFieldRepository {

    private final EsignSignFieldMapper mapper;

    public MybatisPlusEsignSignFieldRepository(EsignSignFieldMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
    }

    @Override
    public void saveAll(List<EsignSignField> signFields) {
        Objects.requireNonNull(signFields, "signFields must not be null");
        for (EsignSignField signField : signFields) {
            mapper.insertSignField(EsignEntityConverter.toSignFieldEntity(
                    Objects.requireNonNull(signField, "signField must not be null")));
        }
    }

    @Override
    public List<EsignSignField> findByFlowId(Long tenantId, Long flowId) {
        return mapper.selectSignFieldsByFlowId(
                        Objects.requireNonNull(tenantId, "tenantId must not be null"),
                        Objects.requireNonNull(flowId, "flowId must not be null"))
                .stream()
                .map(EsignEntityConverter::toSignField)
                .toList();
    }
}
