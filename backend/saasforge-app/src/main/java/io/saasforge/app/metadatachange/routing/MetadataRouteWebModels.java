package io.saasforge.app.metadatachange.routing;

import io.saasforge.metadatarelease.core.routing.RouteModels.Action;
import io.saasforge.metadatarelease.core.routing.RouteModels.Decision;
import io.saasforge.metadatarelease.core.routing.RouteModels.Descriptor;
import io.saasforge.metadatarelease.core.routing.RouteModels.ExactVersion;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatarelease.core.routing.RouteModels.VersionReference;
import io.saasforge.metadatarelease.core.routing.RouteModels.Mode;
import io.saasforge.metadatarelease.core.routing.RouteModels.Policy;
import io.saasforge.metadatarelease.core.routing.RouteModels.Revision;
import io.saasforge.metadatarelease.core.routing.RouteModels.State;
import io.saasforge.metadatarelease.core.routing.RouteModels.View;
import java.time.Instant;

public final class MetadataRouteWebModels {
    private MetadataRouteWebModels() { }
    public record SaveRequest(Long expectedVersion, Policy policy, String reason) { }
    public record ActionRequest(Long expectedVersion, String reason) { }
    public record RollbackRequest(Long expectedVersion, Long targetRevision, String reason) { }
    public record FullAudienceRequest(Long expectedVersion,VersionReference stableVersion,VersionReference candidate,String dimension,String salt,io.saasforge.metadatarelease.core.routing.RouteModels.HealthPolicy health,String reason) { }
    public record ObservationRequest(Long revision) { }
    public record ExplainRequest(Mode mode, VersionReference reference) { }
    public record RevisionView(long revision, Action action, Policy policy, Long changedBy, Instant changedAt, String reason,String executionReference) { }
    public record PolicyView(Long id, MetadataIdentity identity, String environmentCode, long currentRevision, Long activeRevision,
                             long versionNo, boolean paused, RevisionView current, RevisionView active) { }
    public record RouteView(Descriptor descriptor, PolicyView policy) { }
    public record DecisionView(MetadataIdentity identity, ExactVersion version, Long policyRevision, Mode mode,
                               String ruleKey, String reason, Integer bucket) { }
    public static RouteView view(View value) { return new RouteView(value.descriptor(), policy(value.policy())); }
    public static PolicyView policy(State value) {
        return value == null ? null : new PolicyView(value.id(), value.identity(), value.environmentCode(), value.currentRevision(),
                value.activeRevision(), value.versionNo(), value.paused(), revision(value.current()), revision(value.active()));
    }
    public static RevisionView revision(Revision value) {
        return value == null ? null : new RevisionView(value.revision(), value.action(), value.policy(), value.changedBy(), value.changedAt(), value.reason(),value.executionReference());
    }
    public static DecisionView decision(Decision value) {
        return new DecisionView(value.identity(), value.version(), value.policyRevision(), value.mode(), value.ruleKey(), value.reason(), value.bucket());
    }
}
