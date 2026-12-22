package io.saasforge.bi.application.port;

import java.util.Optional;
import java.util.function.Supplier;

public interface BiQueryCache {

    Optional<BiDatasetQueryResult> get(BiQueryCacheKey key);

    BiCacheLookupResult getOrLoad(
            BiQueryCacheKey key,
            boolean forceRefresh,
            Supplier<BiDatasetQueryResult> loader
    );

    void invalidateQueryVersion(Long queryVersionId);
}
