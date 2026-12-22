package io.saasforge.fileparsing.application.flow;

import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitProfileBinding;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.port.FileParseDocumentProfilePort;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class FileParseGroupProfileService implements FileParseDocumentProfilePort {
    private final FileParseProfileRepository profiles;
    private final FileParseExecutionUnitRepository units;

    public FileParseGroupProfileService(FileParseProfileRepository profiles, FileParseExecutionUnitRepository units) {
        this.profiles = Objects.requireNonNull(profiles);
        this.units = Objects.requireNonNull(units);
    }

    @Override
    public FileParseProfileVersion resolve(FileParseExecutionScope scope, Long groupId, Long requestProfileVersionId) {
        return resolveForGroups(scope, Collections.singletonList(groupId), requestProfileVersionId).get(groupId);
    }

    @Override
    public Map<Long, FileParseProfileVersion> resolveForGroups(FileParseExecutionScope scope,
            List<Long> groupIds, Long requestProfileVersionId) {
        Objects.requireNonNull(scope);
        var query = new RequestGroups(scope, groupIds, requestProfileVersionId);
        if (query.groupIds().isEmpty()) return Map.of();
        Map<Long, Set<Map.Entry<Long, String>>> targets = new LinkedHashMap<>();
        for (var binding : units.findProfileBindings(scope)) {
            if (!scope.equals(binding.scope())) {
                throw new IllegalArgumentException("document plan belongs to another execution scope");
            }
            addBinding(targets, binding);
        }
        return resolveGroups(query, targets, new LinkedHashMap<>());
    }

    @Override
    public Map<FileParseExecutionScope, Map<Long, FileParseProfileVersion>> resolveForRequests(
            Long tenantId, Long sourceAppId, List<RequestGroups> requests) {
        List<RequestGroups> queries = FileParseDocumentProfilePort.requireRequests(tenantId, sourceAppId, requests);
        Map<FileParseExecutionScope, Map<Long, Set<Map.Entry<Long, String>>>> targets = new LinkedHashMap<>();
        for (RequestGroups query : queries) {
            if (!query.groupIds().isEmpty()) targets.put(query.scope(), new LinkedHashMap<>());
        }
        if (!targets.isEmpty()) {
            for (var binding : units.findProfileBindings(tenantId, sourceAppId,
                    targets.keySet().stream().map(FileParseExecutionScope::requestId).toList())) {
                var groups = targets.get(binding.scope());
                if (groups == null) {
                    throw new IllegalArgumentException("document plan belongs to another execution scope");
                }
                addBinding(groups, binding);
            }
        }
        // Profiles live for this operation only. Every request/group still checks its frozen Handler and publication.
        Map<Long, FileParseProfileVersion> loadedProfiles = new LinkedHashMap<>();
        Map<FileParseExecutionScope, Map<Long, FileParseProfileVersion>> result = new LinkedHashMap<>();
        for (RequestGroups query : queries) {
            result.put(query.scope(), resolveGroups(query, targets.getOrDefault(query.scope(), Map.of()), loadedProfiles));
        }
        return Collections.unmodifiableMap(result);
    }

    private static void addBinding(Map<Long, Set<Map.Entry<Long, String>>> groups, FileParseUnitProfileBinding binding) {
        groups.computeIfAbsent(binding.groupId(), ignored -> new LinkedHashSet<>())
                .add(Map.entry(binding.profileVersionId(), binding.businessHandlerCode()));
    }

    private Map<Long, FileParseProfileVersion> resolveGroups(RequestGroups query,
            Map<Long, Set<Map.Entry<Long, String>>> targets, Map<Long, FileParseProfileVersion> loadedProfiles) {
        FileParseExecutionScope scope = query.scope();
        Map<Long, FileParseProfileVersion> resolved = new LinkedHashMap<>();
        for (Long groupId : new LinkedHashSet<>(query.groupIds())) {
            var bindings = targets.getOrDefault(groupId, Set.of());
            if (bindings.size() > 1) {
                throw new IllegalStateException("a document group cannot bind multiple business profiles");
            }
            var target = bindings.isEmpty() ? null : bindings.iterator().next();
            Long profileId = target == null ? query.requestProfileVersionId() : target.getKey();
            if (profileId == null || profileId < 1) {
                throw new IllegalArgumentException("document profile identity must be positive");
            }
            var profile = loadedProfiles.computeIfAbsent(profileId, id -> profiles.findVersionById(scope.sourceAppId(), id)
                    .orElseThrow(() -> new IllegalStateException("document profile version is unavailable")));
            if (!scope.sourceAppId().equals(profile.appId()) || !profileId.equals(profile.profileVersionId())
                    || profile.status() != FileParseProfileVersion.Status.PUBLISHED
                    || (target != null && !target.getValue().equals(profile.businessHandlerCode()))) {
                throw new IllegalStateException("document profile version does not match frozen target");
            }
            resolved.put(groupId, profile);
        }
        // Root candidates use a genuine null group key, which Map.copyOf does not support.
        return Collections.unmodifiableMap(resolved);
    }
}
