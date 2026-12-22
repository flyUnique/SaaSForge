package io.saasforge.metadatarelease.port.publication;

import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.security.SecurityContext;

import java.util.List;

/** Bridges publication to the resource's authoritative application service; never another content store. */
public interface MetadataPublicationProvider {
    String resourceType();

    /** Authorize the native resource and describe its real lifecycle actions. */
    List<Capability> actions(SecurityContext context, MetadataRevision revision);

    /**
     * Recheck native write authorization, ownership and the expected content under the resource's lock/CAS.
     * Own the transaction boundary (some resources compile/probe before opening a write transaction).
     * Return the actual native revision ID after applying the action. No implicit alias or scope changes.
     */
    Long execute(SecurityContext context, MetadataRevision expected, Action action, String reason);
}
