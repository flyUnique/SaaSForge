package io.saasforge.fileparsing.port;

import java.util.Map;

/** Supplies server-resolved reference data for extraction without coupling parsing to business modules. */
@FunctionalInterface
public interface FileParseAiBusinessContextResolver {
    Map<String, Object> resolve(Long tenantId, Long sourceAppId, Long requestId);

    default Map<String, Object> resolve(Long tenantId, Long sourceAppId, Long requestId, String aiUseCaseCode) {
        return resolve(tenantId, sourceAppId, requestId);
    }
}
