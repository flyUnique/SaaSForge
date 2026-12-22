package io.saasforge.iam.adapter.retention;

import io.saasforge.iam.adapter.persistence.mybatis.app.IamAppMapper;
import io.saasforge.retention.port.RetentionAppProvider;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;

public final class IamRetentionAppProvider implements RetentionAppProvider {

    private final IamAppMapper mapper;

    public IamRetentionAppProvider(IamAppMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
    }

    @Override
    public List<Long> findAppIds(Long tenantId) {
        if (tenantId == null || tenantId <= 0) {
            throw new IllegalArgumentException("tenantId must be positive");
        }
        List<Long> ids = List.copyOf(mapper.findRetentionAppIds());
        if (ids.stream().anyMatch(id -> id <= 0) || new HashSet<>(ids).size() != ids.size()) {
            throw new IllegalStateException("registered retention App IDs must be distinct and positive");
        }
        return ids;
    }
}
