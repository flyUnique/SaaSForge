package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import java.util.Collections;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Resolves only the frozen request/group binding, never a Handler named in candidate JSON. */
@FunctionalInterface
public interface FileParseDocumentProfilePort {
    FileParseProfileVersion resolve(FileParseExecutionScope scope, Long groupId, Long requestProfileVersionId);

    /** Per-call resolution only; a null group key represents the request root, never a synthetic ID. */
    default Map<Long, FileParseProfileVersion> resolveForGroups(FileParseExecutionScope scope, List<Long> groupIds,
            Long requestProfileVersionId) {
        Map<Long, FileParseProfileVersion> resolved = new LinkedHashMap<>();
        for (Long groupId : Objects.requireNonNull(groupIds, "groupIds must not be null")) {
            if (!resolved.containsKey(groupId)) {
                resolved.put(groupId, resolve(scope, groupId, requestProfileVersionId));
            }
        }
        return Collections.unmodifiableMap(resolved);
    }

    /** A page operation owns all reuse; implementations must still check each frozen binding. */
    default Map<FileParseExecutionScope, Map<Long, FileParseProfileVersion>> resolveForRequests(
            Long tenantId, Long sourceAppId, List<RequestGroups> requests) {
        List<RequestGroups> queries = requireRequests(tenantId, sourceAppId, requests);
        Map<FileParseExecutionScope, Map<Long, FileParseProfileVersion>> result = new LinkedHashMap<>();
        for (RequestGroups query : queries) {
            result.put(query.scope(), resolveForGroups(query.scope(), query.groupIds(), query.requestProfileVersionId()));
        }
        return Collections.unmodifiableMap(result);
    }

    record RequestGroups(FileParseExecutionScope scope, List<Long> groupIds, Long requestProfileVersionId) {
        public RequestGroups {
            Objects.requireNonNull(scope, "scope must not be null");
            // A real null group represents the request root.
            groupIds = Collections.unmodifiableList(new ArrayList<>(Objects.requireNonNull(groupIds)));
            if (groupIds.stream().anyMatch(id -> id != null && id < 1)) {
                throw new IllegalArgumentException("document group identity must be positive");
            }
        }
    }

    static List<RequestGroups> requireRequests(Long tenantId, Long sourceAppId, List<RequestGroups> requests) {
        if (tenantId == null || tenantId < 1 || sourceAppId == null || sourceAppId < 1) {
            throw new IllegalArgumentException("trusted tenant and App must be positive");
        }
        List<RequestGroups> queries = List.copyOf(Objects.requireNonNull(requests));
        java.util.Set<FileParseExecutionScope> scopes = new java.util.HashSet<>();
        for (RequestGroups query : queries) {
            if (!tenantId.equals(query.scope().tenantId()) || !sourceAppId.equals(query.scope().sourceAppId())
                    || !scopes.add(query.scope())) {
                throw new IllegalArgumentException("document requests must have distinct identities in the trusted scope");
            }
        }
        return queries;
    }
}
