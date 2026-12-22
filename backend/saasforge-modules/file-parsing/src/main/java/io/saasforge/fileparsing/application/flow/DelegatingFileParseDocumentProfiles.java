package io.saasforge.fileparsing.application.flow;

import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.port.FileParseDocumentProfilePort;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/** Defers assembly dependencies while retaining the delegate's batch query contract. */
public final class DelegatingFileParseDocumentProfiles implements FileParseDocumentProfilePort {
    private final Supplier<FileParseDocumentProfilePort> delegate;
    public DelegatingFileParseDocumentProfiles(Supplier<FileParseDocumentProfilePort> delegate) {
        this.delegate = Objects.requireNonNull(delegate);
    }
    @Override public FileParseProfileVersion resolve(FileParseExecutionScope scope, Long groupId, Long fallbackId) {
        return delegate.get().resolve(scope, groupId, fallbackId);
    }
    @Override public Map<Long, FileParseProfileVersion> resolveForGroups(FileParseExecutionScope scope, List<Long> groups, Long fallbackId) {
        return delegate.get().resolveForGroups(scope, groups, fallbackId);
    }
    @Override public Map<FileParseExecutionScope, Map<Long, FileParseProfileVersion>> resolveForRequests(
            Long tenantId, Long sourceAppId, List<RequestGroups> requests) {
        return delegate.get().resolveForRequests(tenantId, sourceAppId, requests);
    }
}
