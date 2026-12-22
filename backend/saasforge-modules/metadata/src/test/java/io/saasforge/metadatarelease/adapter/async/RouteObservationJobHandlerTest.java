package io.saasforge.metadatarelease.adapter.async;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.routing.RouteObservationService;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RouteObservationJobHandlerTest {
    private static final Instant NOW=Instant.parse("2026-10-10T08:00:00Z");
    private final RouteObservationService observations=mock(RouteObservationService.class);
    private final RouteObservationJobHandler.AccessResolver resolver=mock(RouteObservationJobHandler.AccessResolver.class);
    private final RouteObservationJobHandler handler=new RouteObservationJobHandler(observations,resolver,Clock.fixed(NOW,ZoneOffset.UTC));
    private final SecurityContext context=context(11L,7L);

    @Test void explicitOwnersPreserveTheirIdentityWhileExecutionSourceRemainsTrusted() {
        for(var scope:MetadataScope.values()) {
            var owner=new LinkedHashMap<String,Object>();owner.put("scope",scope.name());
            if(scope!=MetadataScope.GLOBAL)owner.put("appId","11");if(scope==MetadataScope.TENANT)owner.put("tenantId","7");
            var identity=new MetadataIdentity(scope,scope==MetadataScope.GLOBAL?null:11L,scope==MetadataScope.TENANT?7L:null,"TEST","same");
            var job=job(payload(owner),"91");when(resolver.resolve(job)).thenReturn(context);
            when(observations.observe(context,identity,2L,"async-job:801")).thenReturn(new RouteObservationService.Observation(9007199254740993L,2L,true,RouteObservationService.Outcome.HEALTHY));
            var result=handler.handle(job);assertThat(result.succeeded()).isTrue();assertThat(result.resultPayload()).containsEntry("sampleCount","9007199254740993").containsEntry("failureCount","2");
            verify(observations).observe(context,identity,2L,"async-job:801");
        }
    }
    @Test void waitsOnlyWhileTheAuthoritativeWindowRequiresItAndEndsWithoutSamples() {
        var job=job(payload(Map.of("scope","APP","appId","11")),"91");when(resolver.resolve(job)).thenReturn(context);
        when(observations.observe(eq(context),any(),eq(2L),eq("async-job:801"))).thenReturn(new RouteObservationService.Observation(0,0,false,RouteObservationService.Outcome.WAIT),new RouteObservationService.Observation(0,0,true,RouteObservationService.Outcome.INSUFFICIENT_SAMPLES));
        var waiting=handler.handle(job);assertThat(waiting.outcome()).isEqualTo(AsyncJobResultOutcome.RESCHEDULE);assertThat(waiting.nextRunAt()).isEqualTo(NOW.plusSeconds(5));
        var finished=handler.handle(job);assertThat(finished.succeeded()).isTrue();assertThat(finished.nextRunAt()).isNull();assertThat(finished.resultPayload()).containsEntry("outcome","INSUFFICIENT_SAMPLES");
    }
    @Test void restoresCurrentAuthorizationAndRejectsChangedSourceScope() {
        var job=job(payload(Map.of("scope","APP","appId","11")),"91");when(resolver.resolve(job)).thenReturn(context(12L,7L));
        var result=handler.handle(job);assertThat(result.retryable()).isFalse();assertThat(result.errorMessage()).isEqualTo("METADATA_ROUTE_JOB_SCOPE_MISMATCH");verifyNoInteractions(observations);
        when(resolver.resolve(job)).thenThrow(new SecurityException("current permission revoked"));assertThatThrownBy(()->handler.handle(job)).isInstanceOf(SecurityException.class);verifyNoInteractions(observations);
    }
    @Test void rejectsClientStyleScopeOverridesAndNoncanonicalReferencesBeforeAuthorization() {
        for(var invalid:List.of(Map.<String,Object>of("scope","GLOBAL","appId","11"),Map.<String,Object>of("scope","APP","appId",11L),Map.<String,Object>of("scope","TENANT","appId","11"),Map.<String,Object>of("scope","APP","appId","01"))) {
            assertThatThrownBy(()->handler.handle(job(payload(invalid),"91"))).isInstanceOf(RuntimeException.class);
        }
        for(Object invalid:List.of(2L,"02","9223372036854775808")) {
            var payload=payload(Map.of("scope","APP","appId","11"));payload.put("revision",invalid);assertThatThrownBy(()->handler.handle(job(payload,"91"))).isInstanceOf(RuntimeException.class);
        }
        var overridden=payload(Map.of("scope","APP","appId","11"));overridden.put("actorId","99");assertThatThrownBy(()->handler.handle(job(overridden,"91"))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(()->handler.handle(job(payload(Map.of("scope","APP","appId","11")),"92"))).isInstanceOf(RuntimeException.class);
        verifyNoInteractions(resolver,observations);
    }
    private static Map<String,Object> payload(Map<String,Object> owner) {return new LinkedHashMap<>(Map.of("policyId","91","revision","2","owner",owner,"resourceType","TEST","resourceKey","same"));}
    private static AsyncJob job(Map<String,Object> payload,String businessId) {return AsyncJob.create(7L,11L,801L,new AsyncJobRequester(PrincipalType.SYS_USER,31L),RouteObservationJobHandler.JOB_TYPE,RouteObservationJobHandler.BIZ_TYPE,businessId,payload,3,"observe-801",AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(5),"test",NOW);}
    private static SecurityContext context(long app,long tenant) {return new SecurityContext(new TenantContext(tenant,"tenant","ADMIN","Tenant",0),new AppContext(app,"app","App",0),new SecurityActor(PrincipalType.SYS_USER,31L,"User","INTERNAL"),Set.of(),Set.of(),List.of(),"observation-test");}
}
