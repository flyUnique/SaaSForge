package io.saasforge.metadatarelease.port.publication;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationHead;
import io.saasforge.metadatarelease.core.publication.MetadataInstallationSelection;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Publication pointers for metadata_resource_revision only; native version lifecycles remain native. */
public interface MetadataPublicationHeadRepository {
    Optional<MetadataPublicationHead> find(MetadataIdentity identity);

    /** Exact head locked in the caller-owned write transaction. Absence is fenced by unique namespace on insertion. */
    Optional<MetadataPublicationHead> lock(MetadataIdentity identity);

    /** Exact owned revision has a genuine current selection or immutable prior publication action. */
    boolean wasPublished(MetadataIdentity identity, Long revisionId);

    /** At most 100 identities, all in the same scope/app/tenant/type namespace. */
    List<MetadataPublicationHead> findAll(List<MetadataIdentity> identities);

    /** Exact namespace, deterministic resource-key ordering; limit must be between 1 and 100. */
    List<MetadataPublicationHead> list(MetadataScope scope, Long appId, Long tenantId,
            String resourceType, int offset, int limit);

    /** Requires a caller-owned write transaction. New version is expectedVersion + 1; preserves published pointer. */
    void stage(MetadataPublicationHead head, long expectedVersion);

    /**
     * Publishes the currently staged revision and appends an immutable SYS_USER publication action atomically.
     * The owning application service supplies actorId from trusted SecurityContext and at from its Clock.
     * Requires a caller-owned write transaction; head has no draft and publishedRevisionId equals revisionId.
     */
    void publish(MetadataPublicationHead head, Long revisionId, long expectedVersion, Long actorId, Instant at);

    /** Atomically selects/restores an installation revision, preserving authored drafts and appending its immutable action. */
    void selectInstallation(MetadataInstallationSelection selection);
}
