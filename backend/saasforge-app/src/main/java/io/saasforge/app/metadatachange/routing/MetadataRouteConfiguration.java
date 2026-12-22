package io.saasforge.app.metadatachange.routing;

import io.saasforge.app.metadatarelease.config.MetadataReleaseEnvironmentResolver;
import io.saasforge.metadatarelease.autoconfigure.MetadataRoutingPersistenceAutoConfiguration;
import io.saasforge.metadatarelease.core.routing.RoutePermissions;
import io.saasforge.metadatarelease.core.routing.RouteChecks;
import io.saasforge.metadatarelease.core.routing.RouteRegistry;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.metadatarelease.port.routing.RouteManagementAccess;
import io.saasforge.metadatarelease.port.routing.RouteResource;
import io.saasforge.metadatarelease.port.routing.RouteStore;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;
import java.util.List;

@AutoConfiguration(after = {MetadataRoutingPersistenceAutoConfiguration.class, io.saasforge.app.metadatarelease.adapter.MetadataReleaseAdapterConfiguration.class})
@ConditionalOnBean({RouteStore.class, PlatformTransactionManager.class, AuthorizationPort.class})
public class MetadataRouteConfiguration {
    @Bean @ConditionalOnMissingBean
    RouteRegistry metadataRouteRegistry(List<RouteResource> resources) { return new RouteRegistry(resources); }
    @Bean @ConditionalOnMissingBean
    RouteManagementAccess metadataRouteManagementAccess(AuthorizationPort authorization) {
        return (context, identity, action) -> {
            RouteChecks.manager(context, identity);
            String permission = switch (action) {
                case READ -> RoutePermissions.READ;
                case SAVE -> RoutePermissions.WRITE;
                case ACTIVATE, NATIVE_CURRENT -> RoutePermissions.ACTIVATE;
                case PAUSE, WITHDRAW_CANDIDATES -> RoutePermissions.PAUSE;
                case ROLLBACK -> RoutePermissions.ROLLBACK;
            };
            var decision = authorization.authorize(context, new AuthorizationRequest(permission, "metadata:version-route", DataScopeType.ALL, context.tenantId()));
            if (!decision.isAllowed()) throw RouteChecks.forbidden("MANAGEMENT_DENIED");
        };
    }
    @Bean @ConditionalOnMissingBean
    io.saasforge.metadatarelease.port.routing.RouteLifecycle metadataRouteLifecycle(org.springframework.beans.factory.ObjectProvider<io.saasforge.asynctask.core.AsyncJobService> jobs) {
        return (context,state)-> {
            if(state.active().policy().health()==null) return;
            var service=jobs.getIfAvailable();
            if(service==null) throw RouteChecks.unavailable("OBSERVATION_JOBS_UNAVAILABLE");
            var owner=new java.util.LinkedHashMap<String,Object>(); owner.put("scope",state.identity().scope().name());
            if(state.identity().appId()!=null) owner.put("appId",state.identity().appId().toString());
            if(state.identity().tenantId()!=null) owner.put("tenantId",state.identity().tenantId().toString());
            var payload=java.util.Map.<String,Object>of("policyId",state.id().toString(),"revision",Long.toString(state.activeRevision()),"owner",owner,"resourceType",state.identity().resourceType(),"resourceKey",state.identity().resourceKey());
            service.submitOrGet(new io.saasforge.asynctask.core.SubmitAsyncJobCommand(context.tenantId(),context.appId(),
                    io.saasforge.metadatarelease.adapter.async.RouteObservationJobHandler.JOB_TYPE,io.saasforge.metadatarelease.adapter.async.RouteObservationJobHandler.BIZ_TYPE,state.id().toString(),payload,3,
                    "metadata-route-health:"+state.id()+":"+state.activeRevision(),io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED,0,java.time.Duration.ofSeconds(30)),new io.saasforge.asynctask.core.AsyncJobRequester(context.actor().actorType(),context.actor().actorId()));
        };
    }
    @Bean @ConditionalOnMissingBean
    io.saasforge.metadatarelease.core.routing.RouteObservationService metadataRouteObservationService(RouteService routes,RouteStore store,List<io.saasforge.metadatarelease.core.routing.RouteObservationService.ObservationPort> ports,Clock clock,Environment environment) {
        return new io.saasforge.metadatarelease.core.routing.RouteObservationService(routes,store,ports,clock,MetadataReleaseEnvironmentResolver.resolve(environment));
    }
    @Bean @ConditionalOnMissingBean
    @ConditionalOnBean({io.saasforge.iam.application.IamAuthenticationService.class,io.saasforge.security.AppContextResolver.class})
    io.saasforge.metadatarelease.adapter.async.RouteObservationJobHandler metadataRouteObservationHandler(io.saasforge.metadatarelease.core.routing.RouteObservationService observations,io.saasforge.iam.application.IamAuthenticationService authentication,io.saasforge.security.AppContextResolver apps,Clock clock) {
        return new io.saasforge.metadatarelease.adapter.async.RouteObservationJobHandler(observations,job->{
            if(job.requestedBy().actorType()!=io.saasforge.security.PrincipalType.SYS_USER || job.requestedBy().actorId()==null) throw RouteChecks.forbidden("OBSERVATION_REQUESTER_UNSUPPORTED");
            return authentication.createSecurityContext(job.requestedBy().actorId(),job.tenantId(),apps.requireAppContext(job.sourceAppId()));
        },clock);
    }
    @Bean @ConditionalOnMissingBean
    RouteService metadataRouteService(RouteRegistry registry, RouteStore store, RouteManagementAccess access,
                                      PlatformTransactionManager manager, Clock clock, Environment environment, io.saasforge.metadatarelease.port.routing.RouteLifecycle lifecycle) {
        return new RouteService(registry, store, access, new TransactionTemplate(manager), clock,
                MetadataReleaseEnvironmentResolver.resolve(environment), lifecycle);
    }
}
