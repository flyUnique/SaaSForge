package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.dataexchange.application.port.QueryVersionBinding;
import io.saasforge.dataexchange.application.port.QueryVersionBindingRepository;

import java.util.Objects;
import java.util.Optional;

public final class MybatisQueryVersionBindingRepository implements QueryVersionBindingRepository {
    private final QueryVersionBindingMapper mapper;

    public MybatisQueryVersionBindingRepository(QueryVersionBindingMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    @Override
    public Optional<QueryVersionBinding> find(Long appId, Long queryVersionId) {
        requirePositive(appId, "appId");
        requirePositive(queryVersionId, "queryVersionId");
        return Optional.ofNullable(mapper.find(appId, queryVersionId));
    }

    @Override
    public void insert(Long appId, QueryVersionBinding binding) {
        requirePositive(appId, "appId");
        Objects.requireNonNull(binding, "binding");
        if (mapper.insert(MybatisPlusIdGenerator.nextId(), appId, binding) != 1) {
            throw new IllegalStateException("QUERY_VERSION_BINDING_MISMATCH");
        }
    }

    private static void requirePositive(Long value, String field) {
        if (value == null || value <= 0) throw new IllegalArgumentException(field + " must be positive");
    }
}
