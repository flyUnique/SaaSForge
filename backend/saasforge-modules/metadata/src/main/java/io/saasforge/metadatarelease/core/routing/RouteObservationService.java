package io.saasforge.metadatarelease.core.routing;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatarelease.core.routing.RouteModels.Action;
import io.saasforge.metadatarelease.core.routing.RouteModels.Revision;
import io.saasforge.metadatarelease.port.routing.RouteStore;
import io.saasforge.security.SecurityContext;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Health mechanism receives actual module outcomes; it has no REPORT tables or release-set assumptions. */
public final class RouteObservationService {
    private final RouteService routes;private final RouteStore store;private final Clock clock;private final String environment;
    private final Map<String,ObservationPort> ports;
    public RouteObservationService(RouteService routes,RouteStore store,List<ObservationPort> ports,Clock clock,String environment) {
        this.routes=routes;this.store=store;this.clock=clock;this.environment=environment;
        this.ports=ports.stream().collect(Collectors.toUnmodifiableMap(ObservationPort::resourceType,Function.identity()));
    }
    public Observation observe(SecurityContext context,MetadataIdentity identity,long revision,String executionReference) {
        var view=routes.get(context,identity);var state=view.policy();
        Revision selected=store.revision(identity,environment,revision).orElseThrow(()->RouteChecks.unavailable("OBSERVATION_REVISION_MISSING"));
        if(selected.policy()==null || selected.policy().health()==null || (selected.action()!=Action.ACTIVATE && selected.action()!=Action.ROLLBACK)) throw RouteChecks.bad("An activated health policy is required");
        var health=selected.policy().health();Instant end=selected.changedAt().plusSeconds(health.windowSeconds());Instant now=clock.instant();Instant effective=now.isBefore(end)?now:end;
        var candidateVersions=selected.policy().rules().stream().flatMap(r->r.candidates().stream()).map(c->c.reference().version()).distinct().toList();
        ObservationPort port=ports.get(identity.resourceType());if(port==null) throw RouteChecks.unavailable("OBSERVATION_UNSUPPORTED");
        Summary summary=!selected.changedAt().isBefore(effective) || candidateVersions.isEmpty()?new Summary(0,0):port.summarize(identity,revision,candidateVersions,selected.changedAt(),effective);
        if(state==null || !Objects.equals(state.activeRevision(),revision)) return new Observation(summary.sampleCount(),summary.failureCount(),!now.isBefore(end),Outcome.SUPERSEDED);
        if(state.paused()) return new Observation(summary.sampleCount(),summary.failureCount(),!now.isBefore(end),Outcome.PAUSED);
        if(summary.sampleCount()<health.minimumSamples()) return new Observation(summary.sampleCount(),summary.failureCount(),!now.isBefore(end),now.isBefore(end)?Outcome.WAIT:Outcome.INSUFFICIENT_SAMPLES);
        long rate=BigInteger.valueOf(summary.failureCount()).multiply(BigInteger.valueOf(10000)).divide(BigInteger.valueOf(summary.sampleCount())).longValueExact();
        if(rate>health.maximumFailureBasisPoints()) {
            boolean rollback=health.automaticRollback() && selected.policy().stableVersion()!=null && state.currentRevision()==revision;
            boolean changed=routes.pauseByObservation(context,identity,revision,executionReference,rollback);
            return new Observation(summary.sampleCount(),summary.failureCount(),!now.isBefore(end),!changed?Outcome.SUPERSEDED:rollback?Outcome.ROLLED_BACK:Outcome.PAUSED);
        }
        return new Observation(summary.sampleCount(),summary.failureCount(),!now.isBefore(end),now.isBefore(end)?Outcome.WAIT:Outcome.HEALTHY);
    }
    public enum Outcome { WAIT,INSUFFICIENT_SAMPLES,HEALTHY,PAUSED,ROLLED_BACK,SUPERSEDED }
    public record Observation(long sampleCount,long failureCount,boolean windowComplete,Outcome outcome) { }
    public record Summary(long sampleCount,long failureCount) { public Summary { if(sampleCount<0 || failureCount<0 || failureCount>sampleCount) throw RouteChecks.bad("Invalid health sample counts"); } }
    public interface ObservationPort { String resourceType();Summary summarize(MetadataIdentity identity,long revision,List<String> candidateVersions,Instant from,Instant to); }
}
