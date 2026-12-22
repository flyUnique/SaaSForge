package io.saasforge.reporting.autoconfigure;

import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.reporting.adapter.async.AsyncTaskReportExportJobAdapter;
import io.saasforge.reporting.application.execution.ReportSnapshotAccessAuthorizer;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.reporting.application.export.ReportExportApplicationService;
import io.saasforge.reporting.application.port.ReportArtifactRenderPort;
import io.saasforge.reporting.application.port.ReportExportAsyncJobPort;
import io.saasforge.reporting.application.port.ReportExportRepository;
import io.saasforge.reporting.application.port.ReportFilePort;
import io.saasforge.reporting.application.quota.ReportRuntimeQuotaPolicy;
import io.saasforge.reporting.application.renderer.ReportRendererCatalog;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.Optional;
import java.util.function.Supplier;

@AutoConfiguration(after = {ReportingPersistenceAutoConfiguration.class, ReportingRuntimeAutoConfiguration.class})
@ConditionalOnBean({
        ReportExportRepository.class,
        AsyncJobService.class,
        AsyncJobRepository.class,
        ReportSnapshotAccessAuthorizer.class,
        ReportSnapshotApplicationService.class,
        ReportRendererCatalog.class,
        ReportRuntimeQuotaPolicy.class,
        TransactionOperations.class,
        Clock.class
})
public class ReportingExportAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    ReportExportAsyncJobPort reportExportAsyncJobPort(AsyncJobService jobs, AsyncJobRepository repository,
            ObjectProvider<ReportFilePort> files) {
        return new AsyncTaskReportExportJobAdapter(jobs, repository, () -> {
            var filePort = files.getIfAvailable();
            return filePort != null && filePort.usesManagedExportStorage();
        });
    }

    @Bean
    @ConditionalOnMissingBean
    ReportExportApplicationService reportExportApplicationService(
            ReportSnapshotAccessAuthorizer authorizer,
            ReportExportRepository exports,
            ReportExportAsyncJobPort jobs,
            ReportSnapshotApplicationService snapshots,
            ReportRendererCatalog renderers,
            ObjectProvider<ReportArtifactRenderPort> artifactRenderer,
            ObjectProvider<io.saasforge.reporting.application.business.ReportBusinessSnapshotApplicationService> business,
            ReportRuntimeQuotaPolicy quotaPolicy,
            TransactionOperations transactions,
            Clock clock,
            @Qualifier("reportingIdSupplier") Supplier<Long> ids
    ) {
        return new ReportExportApplicationService(
                authorizer, exports, jobs, snapshots, renderers, Optional.ofNullable(artifactRenderer.getIfAvailable()),
                quotaPolicy, transactions, clock, ids, business::getIfAvailable);
    }
}
