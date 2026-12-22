package io.saasforge.dataexchange.application.port;

import java.util.Optional;

public interface QueryVersionBindingRepository {
    Optional<QueryVersionBinding> find(Long appId, Long queryVersionId);
    void insert(Long appId, QueryVersionBinding binding);
}
