package io.saasforge.metadatarelease.core.publication;

import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadatachange.core.MetadataIdentity;
import java.time.Instant;
import java.util.Objects;

/** Exact installation selection; the owning service supplies a trusted SYS_USER and entry context. */
public record MetadataInstallationSelection(NativeInstallationReference preparation, MetadataIdentity identity,
        Long headId, MetadataPublicationHead before, Long selectedRevisionId, Kind kind,
        Long actorId, Long entryAppId, Long entryTenantId, Instant at) {
    public enum Kind { INSTALL, RESTORE }

    public MetadataInstallationSelection {
        Objects.requireNonNull(preparation, "preparation");
        Objects.requireNonNull(identity, "identity");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(at, "at");
        requirePositive(headId, "headId");
        requirePositive(actorId, "actorId");
        requirePositive(entryAppId, "entryAppId");
        requirePositive(entryTenantId, "entryTenantId");
        if (selectedRevisionId != null) requirePositive(selectedRevisionId, "selectedRevisionId");
        if (kind == Kind.INSTALL && selectedRevisionId == null) {
            throw new IllegalArgumentException("Installation requires an exact stored revision");
        }
        if (before != null && (!before.id().equals(headId) || !before.identity().equals(identity))) {
            throw new IllegalArgumentException("Publication baseline must belong to the exact head and owner");
        }
        if (kind == Kind.RESTORE && before == null) {
            throw new IllegalArgumentException("Restoration requires the actual installed publication baseline");
        }
    }

    public MetadataPublicationHead after() {
        return new MetadataPublicationHead(headId, identity, before == null ? null : before.draftRevisionId(),
                selectedRevisionId, before == null ? 1 : Math.addExact(before.versionNo(), 1));
    }

    private static void requirePositive(Long value, String name) {
        if (value == null || value <= 0) throw new IllegalArgumentException("Positive " + name + " required");
    }
}
