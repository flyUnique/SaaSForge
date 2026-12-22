package io.saasforge.reporting.autoconfigure;

import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.reporting.adapter.async.AsyncTaskReportJobAdapter;
import io.saasforge.reporting.adapter.async.AsyncTaskReportExecutionDispatchAdapter;
import io.saasforge.reporting.adapter.async.ReportExecutionAsyncJobHandler;
import io.saasforge.reporting.adapter.async.ReportExecutionAsyncJobHook;
import io.saasforge.reporting.adapter.iam.IamReportExecutionContextAdapter;
import io.saasforge.reporting.adapter.scheduledtask.ReportScheduledTaskHandler;
import io.saasforge.reporting.adapter.sharelink.ShareLinkReportShareLinkAdapter;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportSecurityDigests;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.compilation.ReportDigestService;
import io.saasforge.reporting.application.execution.ReportExecutionApplicationService;
import io.saasforge.reporting.application.execution.ReportExecutionWorkerService;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.reporting.application.execution.ReportPlanExecutor;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.reporting.application.execution.ReportSnapshotAccessAuthorizer;
import io.saasforge.reporting.application.share.ReportSnapshotShareApplicationService;
import io.saasforge.reporting.application.port.ReportAsyncJobPort;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportExecutionContextPort;
import io.saasforge.reporting.application.port.ReportExecutionDispatchPort;
import io.saasforge.reporting.application.port.ReportExecutionRepository;

import io.saasforge.reporting.application.port.ReportParameterProtector;
import io.saasforge.reporting.application.port.ReportPlanCache;
import io.saasforge.reporting.application.port.ReportPrincipalContextPort;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportScheduleRepository;
import io.saasforge.reporting.application.port.ReportSnapshotStore;
import io.saasforge.reporting.application.port.ReportShareLinkPort;
import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.port.ReportingMetrics;
import io.saasforge.reporting.application.port.ReportNotificationPort;
import io.saasforge.reporting.application.quota.ReportRuntimeQuotaPolicy;
import io.saasforge.reporting.application.schedule.ReportScheduledExecutionService;
import io.saasforge.reporting.config.ReportingProperties;
import io.saasforge.reporting.domain.formula.ReportFunctionRegistry;
import io.saasforge.reporting.application.renderer.ReportRendererCatalog;
import io.saasforge.sharelink.autoconfigure.ResourceShareLinkRuntimeAutoConfiguration;
import io.saasforge.sharelink.application.ResourceShareLinkApplicationService;
import io.saasforge.scheduledtask.autoconfigure.ScheduledTaskRuntimeAutoConfiguration;
import io.saasforge.security.AppContextResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionOperations;

import io.saasforge.reporting.application.port.ReportReferenceAdmissionPort;
import java.time.Clock;
import java.util.function.Supplier;

@AutoConfiguration(
        after = {
                ReportingApplicationAutoConfiguration.class,
                ResourceShareLinkRuntimeAutoConfiguration.class
        },
        before = ScheduledTaskRuntimeAutoConfiguration.class
)
@ConditionalOnBean({
        AsyncJobService.class,
        AsyncJobControlService.class,
        IamAuthenticationService.class,
        AppContextResolver.class,
        ReportExecutionRepository.class,
        ReportResultSnapshotRepository.class,
        ReportDefinitionRepository.class,
        ReportVersionRepository.class,
        ReportVersionDependencyRepository.class,
        ReportBiReadPort.class,
        ReportAccessPolicy.class,
        ReportCanonicalJson.class,
        ReportDigestService.class,
        ReportPlanCache.class,
        ReportPlanExecutor.class,
        ReportFunctionRegistry.class,
        ReportRendererCatalog.class,
        ReportRuntimeQuotaPolicy.class,
        TransactionOperations.class
})
@EnableConfigurationProperties(ReportingProperties.class)
public class ReportingRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    ReportSecurityDigests reportSecurityDigests(ReportCanonicalJson canonicalJson) {
        return new ReportSecurityDigests(canonicalJson);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportParameterProtector reportParameterProtector() {
        return ReportParameterProtector.identity();
    }

    @Bean
    @ConditionalOnMissingBean
    IamReportExecutionContextAdapter reportExecutionContextPort(
            IamAuthenticationService authenticationService,
            AppContextResolver appContextResolver
    ) {
        return new IamReportExecutionContextAdapter(authenticationService, appContextResolver);
    }

    @Bean
    @ConditionalOnBean(ReportScheduleRepository.class)
    @ConditionalOnMissingBean
    ReportScheduledExecutionService reportScheduledExecutionService(
            ReportScheduleRepository schedules,
            ReportPrincipalContextPort principalContexts,
            ReportExecutionApplicationService executions,
            ReportAccessPolicy accessPolicy,
            ReportCanonicalJson canonicalJson
    ) {
        return new ReportScheduledExecutionService(
                schedules, principalContexts, executions, accessPolicy, canonicalJson);
    }

    @Bean
    @ConditionalOnBean(ReportScheduleRepository.class)
    @ConditionalOnMissingBean
    ReportScheduledTaskHandler reportScheduledTaskHandler(ReportScheduledExecutionService service) {
        return new ReportScheduledTaskHandler(service);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportAsyncJobPort reportAsyncJobPort(AsyncJobService jobService,
                                          AsyncJobControlService controlService) {
        return new AsyncTaskReportJobAdapter(jobService, controlService);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportExecutionDispatchPort reportExecutionDispatchPort(ReportAsyncJobPort asyncJobs) {
        return new AsyncTaskReportExecutionDispatchAdapter(asyncJobs);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportExecutionApplicationService reportExecutionApplicationService(
            ReportAccessPolicy accessPolicy,
            ReportDefinitionRepository definitions,
            ReportVersionRepository versions,
            ReportExecutionRepository executions,
            ReportExecutionDispatchPort dispatch,
            ObjectProvider<ReportParameterProtector> parameterProtectors,
            ReportSecurityDigests digests,
            ReportingProperties properties,
            ReportRuntimeQuotaPolicy quotaPolicy,
            ObjectProvider<RouteService> routes,
            ObjectProvider<ReportReferenceAdmissionPort> referenceAdmission,
            TransactionOperations transactions,
            Clock clock,
            @Qualifier("reportingIdSupplier") Supplier<Long> idSupplier
    ) {
        return new ReportExecutionApplicationService(accessPolicy, definitions, versions, executions,
                dispatch, parameterProtectors.getIfAvailable(ReportParameterProtector::identity),
                digests, properties, quotaPolicy,
                transactions, clock, () -> idSupplier.get(), routes::getIfAvailable, referenceAdmission::getIfAvailable);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportExecutionWorkerService reportExecutionWorkerService(
            ReportDefinitionRepository definitions,
            ReportVersionRepository versions,
            ReportVersionDependencyRepository dependencies,
            ReportExecutionRepository executions,
            ReportResultSnapshotRepository snapshots,
            ReportExecutionContextPort executionContexts,
            ObjectProvider<ReportParameterProtector> parameterProtectors,
            ReportPlanCache planCache,
            ReportBiReadPort biReadPort,
            ReportFunctionRegistry functions,
            ReportRendererCatalog renderers,
            ReportPlanExecutor executor,
            ReportSnapshotStore snapshotStore,
            ReportCanonicalJson canonicalJson,
            ReportDigestService planDigests,
            ReportSecurityDigests securityDigests,
            ReportingProperties properties,
            ObjectProvider<ReportingMetrics> metrics,
            ObjectProvider<ReportNotificationPort> notifications,
                        ObjectProvider<RouteService> routes,
            TransactionOperations transactions,
            Clock clock,
            @Qualifier("reportingIdSupplier") Supplier<Long> idSupplier
    ) {
        return new ReportExecutionWorkerService(definitions, versions, dependencies, executions,
                snapshots, executionContexts,
                parameterProtectors.getIfAvailable(ReportParameterProtector::identity),
                planCache, biReadPort, functions, executor, snapshotStore, canonicalJson, planDigests,
                securityDigests, properties,
                ReportingApplicationAutoConfiguration.lateBoundMetrics(metrics),
                ReportingApplicationAutoConfiguration.lateBoundNotifications(notifications), transactions, clock,
                () -> idSupplier.get(), routes::getIfAvailable, renderers);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportSnapshotAccessAuthorizer reportSnapshotAccessAuthorizer(
            ReportAccessPolicy accessPolicy,
            ReportExecutionRepository executions,
            ReportResultSnapshotRepository snapshots,
            ReportSecurityDigests digests
    ) {
        return new ReportSnapshotAccessAuthorizer(accessPolicy, executions, snapshots, digests);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportSnapshotApplicationService reportSnapshotApplicationService(
            ReportSnapshotAccessAuthorizer authorizer,
            ReportVersionRepository versions,
            ReportSnapshotStore snapshotStore
    ) {
        return new ReportSnapshotApplicationService(authorizer, versions, snapshotStore);
    }

    @Bean
    @ConditionalOnBean(ResourceShareLinkApplicationService.class)
    @ConditionalOnMissingBean(ReportShareLinkPort.class)
    ReportShareLinkPort reportShareLinkPort(ResourceShareLinkApplicationService service) {
        return new ShareLinkReportShareLinkAdapter(service);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportExecutionAsyncJobHandler reportExecutionAsyncJobHandler(
            ReportExecutionWorkerService workerService
    ) {
        return new ReportExecutionAsyncJobHandler(workerService);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportExecutionAsyncJobHook reportExecutionAsyncJobHook(
            ReportExecutionWorkerService workerService
    ) {
        return new ReportExecutionAsyncJobHook(workerService);
    }
}
