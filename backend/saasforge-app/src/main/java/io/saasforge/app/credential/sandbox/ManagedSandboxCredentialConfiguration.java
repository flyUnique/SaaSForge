package io.saasforge.app.credential.sandbox;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.managedfunction.port.ManagedFunctionControlPlaneCredentialResolver;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.security.AppContextResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class ManagedSandboxCredentialConfiguration {
    @Bean
    @Lazy(false)
    @DependsOnDatabaseInitialization
    SandboxControlRoutes sandboxControlRoutes(JdbcTemplate jdbc, CredentialAdoptionReadiness readiness,
            @Value("${saasforge.sandbox.e2b.allow-insecure-http-for-tests:false}") boolean allowInsecureE2b) {
        readiness.requireReady(SandboxControlRoutes.TYPE, SandboxControlRoutes.STAGE, false);
        var routes = new SandboxControlRoutes(jdbc, allowInsecureE2b);
        routes.requireComplete();
        return routes;
    }

    @Bean
    @ConditionalOnProperty(prefix = "saasforge.sandbox", name = "enabled", havingValue = "true")
    ManagedSandboxControlCredentials managedSandboxControlCredentials(SandboxControlRoutes routes,
            CurrentCredentialUser users, CredentialRepository records,
            CredentialBindingRepository bindings, ObjectProvider<CredentialBindingService> bindingService,
            ObjectProvider<CredentialAccessService> access, ObjectProvider<CredentialUnitOfWork> transactions,
            ObjectProvider<AsyncJobRepository> jobs, ObjectProvider<SandboxOperationRepository> operations,
            ObjectProvider<SandboxInstanceRepository> instances, IamTenantService tenants,
            IamAppClientRepository appClients, AppContextResolver apps, Clock clock,
            ObjectProvider<CloudFunctionCredentialMaintenance> cloudMaintenance) {
        return new ManagedSandboxControlCredentials(routes, users, records, bindings, bindingService,
                access, transactions, jobs, operations, instances, tenants, appClients, apps, clock, cloudMaintenance);
    }

    @Bean
    ManagedFunctionControlPlaneCredentialResolver managedFunctionControlPlaneCredentialResolver() {
        // The App only admits control keys through the owned session authority.
        return reference -> { throw CloudFunctionCredentialSlots.denied(); };
    }

    @Bean
    @DependsOnDatabaseInitialization
    @ConditionalOnProperty(prefix = "saasforge.sandbox.cloud-function", name = "enabled", havingValue = "true")
    ManagedCloudFunctionCredentials managedCloudFunctionCredentials(SandboxControlRoutes routes, JdbcTemplate jdbc,
            CredentialAdoptionReadiness readiness, CurrentCredentialUser users, CredentialRepository records,
            CredentialBindingRepository bindings, ObjectProvider<CredentialAccessService> access,
            ObjectProvider<CredentialUnitOfWork> transactions, ObjectProvider<CloudFunctionCredentialMaintenance> cloudMaintenance,
            ObjectProvider<AsyncJobRepository> jobs, ObjectProvider<SandboxOperationRepository> operations,
            ObjectProvider<SandboxInstanceRepository> instances, IamTenantService tenants,
            IamAppClientRepository appClients, AppContextResolver apps, Clock clock,
            ObjectProvider<io.saasforge.sandbox.application.SandboxProviderRequestCodec> acceptedRequests) {
        readiness.requireReady(CloudFunctionCredentialSlots.TYPE, CloudFunctionCredentialSlots.STAGE, false);
        var slots = new CloudFunctionCredentialSlots(jdbc);
        slots.requireFrozen(new CloudFunctionCredentialInventory(jdbc));
        return new ManagedCloudFunctionCredentials(slots, routes,
                new SandboxCredentialExecution(routes, jobs, operations, instances, tenants, appClients, apps, clock),
                bindings, records, access, transactions, cloudMaintenance, users, clock, acceptedRequests);
    }

    @Bean
    @ConditionalOnProperty(prefix = "saasforge.sandbox.cloud-function", name = "enabled", havingValue = "true")
    CloudFunctionCredentialMaintenance cloudFunctionCredentialMaintenance(JdbcTemplate jdbc, SandboxControlRoutes routes,
            ManagedCloudFunctionCredentials authority, CredentialRepository records, CredentialBindingRepository bindings,
            ObjectProvider<CredentialBindingService> bindingService,
            io.saasforge.managedfunction.autoconfigure.ManagedFunctionProperties properties,
            ObjectProvider<io.saasforge.managedfunction.port.ManagedFunctionRouteRepository> functions, Clock clock,
            ObjectProvider<io.saasforge.managedfunction.application.ManagedFunctionSessionControllerRegistry> controllers) {
        return new CloudFunctionCredentialMaintenance(jdbc, new CloudFunctionCredentialSlots(jdbc), routes, authority,
                records, bindings, bindingService, properties, functions, clock, controllers);
    }
}
