package io.saasforge.metadatachange.core;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.security.SecurityContext;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Common validation and explicit content projection; resource authorization and ownership remain with its adapter. */
public final class NativeMetadataVersionSupport {
    private final String resourceType;
    private final Set<MetadataScope> scopes;
    private final MetadataSnapshotCodec codec;

    public NativeMetadataVersionSupport(String resourceType, Set<MetadataScope> scopes, MetadataSnapshotCodec codec) {
        if (resourceType == null || !resourceType.matches("[A-Z][A-Z0-9_]{0,63}")
                || scopes == null || scopes.isEmpty()) {
            throw new IllegalArgumentException("Explicit native resource type and scopes required");
        }
        this.resourceType = resourceType;
        this.scopes = Set.copyOf(scopes);
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    public void requireReadContext(SecurityContext context, MetadataIdentity identity) {
        MetadataAccess.requireContext(context, identity);
        requireIdentity(identity);
    }

    public static int requirePage(int pageNo, int pageSize) {
        if (pageNo < 1 || pageNo > 100000 || pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("Invalid metadata pagination");
        }
        return Math.multiplyExact(pageNo - 1, pageSize);
    }

    public static void requireRevisionId(Long id) {
        if (id == null || id <= 0) {
            throw new IllegalArgumentException("Positive revisionId required");
        }
    }

    public MetadataSnapshot snapshot(int schemaVersion, Map<String, ?> explicitlySelectedFields) {
        return codec.project(schemaVersion, explicitlySelectedFields);
    }

    /** Projects existing facts; absent native audit and lifecycle facts remain absent. */
    public MetadataRevision revision(MetadataIdentity identity, Long id, long businessVersionNo, Long changedBy,
            Instant changedAt, String lifecycle, Boolean effective, String sourceContentRevision,
            int schemaVersion, Map<String, ?> explicitlySelectedFields) {
        requireIdentity(identity);
        requireRevisionId(id);
        if (businessVersionNo < 1 || changedBy != null && changedBy <= 0
                || sourceContentRevision == null || sourceContentRevision.isBlank()) {
            throw new IllegalArgumentException("Invalid native version facts");
        }
        return new MetadataRevision(id, identity, businessVersionNo, null, null,
                codec.project(new MetadataContentReference(identity, id, sourceContentRevision, schemaVersion, null, null),
                        explicitlySelectedFields), null, changedBy, null, null, changedAt,
                lifecycle, effective, sourceContentRevision, "RESOURCE_APPLICATION_SERVICE_REQUIRED");
    }

    private void requireIdentity(MetadataIdentity identity) {
        if (identity == null || !resourceType.equals(identity.resourceType()) || !scopes.contains(identity.scope())) {
            throw new IllegalArgumentException("Unsupported native metadata identity");
        }
    }
}
