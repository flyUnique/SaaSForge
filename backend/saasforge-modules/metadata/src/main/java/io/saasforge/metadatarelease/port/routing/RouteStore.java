package io.saasforge.metadatarelease.port.routing;

import io.saasforge.metadatarelease.core.routing.RouteModels.Binding;
import io.saasforge.metadatachange.core.MetadataIdentity;

import io.saasforge.metadatarelease.core.routing.RouteModels.Revision;
import io.saasforge.metadatarelease.core.routing.RouteModels.State;
import java.time.Instant;
import java.util.Optional;
import java.util.List;

public interface RouteStore {
    Optional<State> find(MetadataIdentity identity, String environment);
    State lock(MetadataIdentity identity, String environment, Long actor, Instant now, boolean create);
    State append(MetadataIdentity identity, String environment, long expectedVersion, Revision revision,
                 Long activeRevision, boolean paused, Long actor, Instant now);
    Optional<Revision> revision(MetadataIdentity identity, String environment, long revision);
    List<Revision> revisions(MetadataIdentity identity, String environment, int offset, int limit);
    long countRevisions(MetadataIdentity identity, String environment);
    /** Serializes one idempotency key BEFORE selection, holding the lock until the caller commits. */
    Optional<Binding> lockBinding(MetadataIdentity identity, String environment, Long sourceAppId, Long tenantId, String key);
    Optional<Binding> binding(Long sourceAppId, Long tenantId, Long id);
    /** Locks the complete root even when no policy row exists. Shared by create/activate and native application. */
    void lockRoot(MetadataIdentity identity, String environment);
    void insertBinding(MetadataIdentity identity, Binding binding);
}
