package io.saasforge.metadatarelease.adapter.async;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.routing.RouteChecks;
import io.saasforge.metadatarelease.core.routing.RouteObservationService;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** The job stores an explicit owner and restores fresh authorization from its trusted source scope. */
public final class RouteObservationJobHandler implements AsyncJobHandler {
    public static final String JOB_TYPE="METADATA_ROUTE_OBSERVATION";
    public static final String BIZ_TYPE="METADATA_VERSION_ROUTE";
    private final RouteObservationService observations;
    private final AccessResolver resolver;
    private final Clock clock;
    public RouteObservationJobHandler(RouteObservationService observations,AccessResolver resolver,Clock clock) {
        this.observations=Objects.requireNonNull(observations);this.resolver=Objects.requireNonNull(resolver);this.clock=Objects.requireNonNull(clock);
    }
    public String jobType() { return JOB_TYPE; }
    public AsyncJobResult handle(AsyncJob job) {
        if(job==null || !BIZ_TYPE.equals(job.bizType())) return AsyncJobResult.permanentFailure("METADATA_ROUTE_JOB_IDENTITY_INVALID");
        var payload=job.payload();
        if(!payload.keySet().equals(Set.of("policyId","revision","owner","resourceType","resourceKey"))) throw RouteChecks.bad("Invalid route observation payload");
        String policyId=text(payload,"policyId");positive(policyId);
        if(!policyId.equals(job.bizId())) throw RouteChecks.bad("Route observation business reference differs");
        long revision=positive(text(payload,"revision"));
        if(!(payload.get("owner") instanceof Map<?,?> rawOwner)) throw RouteChecks.bad("Typed owner is required");
        var scopeValue=rawOwner.get("scope");if(!(scopeValue instanceof String ownerScope)) throw RouteChecks.bad("Explicit owner scope is required");
        var scope=MetadataScope.valueOf(ownerScope);
        var keys=switch(scope){case GLOBAL->Set.of("scope");case APP->Set.of("scope","appId");case TENANT->Set.of("scope","appId","tenantId");};
        if(!rawOwner.keySet().equals(keys)) throw RouteChecks.bad("Route owner fields differ from scope");
        var identity=new MetadataIdentity(scope,scope==MetadataScope.GLOBAL?null:ownerId(rawOwner,"appId"),scope==MetadataScope.TENANT?ownerId(rawOwner,"tenantId"):null,text(payload,"resourceType"),text(payload,"resourceKey"));
        SecurityContext context=resolver.resolve(job);
        if(!job.sourceAppId().equals(context.appId()) || !job.tenantId().equals(context.tenantId())) return AsyncJobResult.permanentFailure("METADATA_ROUTE_JOB_SCOPE_MISMATCH");
        RouteChecks.context(context,identity);
        var result=observations.observe(context,identity,revision,"async-job:"+job.jobId());
        Map<String,Object> values=Map.of("policyId",policyId,"revision",Long.toString(revision),"sampleCount",Long.toString(result.sampleCount()),"failureCount",Long.toString(result.failureCount()),"windowComplete",result.windowComplete(),"outcome",result.outcome().name());
        return result.outcome()==RouteObservationService.Outcome.WAIT?AsyncJobResult.rescheduleAt(clock.instant().plusSeconds(5),values):AsyncJobResult.success(values);
    }
    private static String text(Map<String,Object> payload,String key) { if(!(payload.get(key) instanceof String value)) throw RouteChecks.bad("Route job field must be a string: "+key);return value; }
    private static Long ownerId(Map<?,?> owner,String key) { if(!(owner.get(key) instanceof String value)) throw RouteChecks.bad("Canonical owner ID required");return positive(value); }
    private static long positive(String value) { if(!value.matches("[1-9][0-9]*")) throw RouteChecks.bad("Positive canonical route job ID required");try{return RouteChecks.positive(Long.valueOf(value),"job reference");}catch(NumberFormatException failure){throw RouteChecks.bad("Route job ID overflow");} }
    @FunctionalInterface public interface AccessResolver { SecurityContext resolve(AsyncJob job); }
}
