package io.saasforge.app.credential.storage;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.core.AsyncJobResultWritebackProcessor;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobRetryGuard;
import io.saasforge.authsession.application.RefreshPrincipalContextRegistry;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.bi.application.dashboard.PublishedDashboardQueryService;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.dataexchange.application.export.DataExchangeExportApplicationService;
import io.saasforge.dataexchange.application.job.DataExchangeJobException;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.ExportAcceptanceRepository;
import io.saasforge.dataexchange.application.port.ExportExecutionContextResolver;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.error.ErrorType;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.StorageWriteLifecycle;
import io.saasforge.file.port.FileObjectDeletionRepository;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.LegacyStorageReadPins;
import io.saasforge.file.port.StorageWriteRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FormalFileParseAiAuthority;
import io.saasforge.ai.application.GovernedModelTurnService;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.notification.application.NotificationSecretCodec;
import io.saasforge.notification.application.email.EmailTemplateConfigurationParser;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.ocr.port.OcrRecognitionRepository;
import io.saasforge.reporting.application.business.ReportBusinessSnapshotApplicationService;
import io.saasforge.reporting.application.execution.ReportSnapshotAccessAuthorizer;
import io.saasforge.reporting.application.port.ReportExecutionContextPort;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportExportRepository;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxOperationResultRepository;
import io.saasforge.sandbox.port.SandboxWorkspaceArtifactRepository;
import io.saasforge.security.AppContextResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class ManagedStorageCredentialConfiguration {
    @Bean
    StorageExecutionAuthority storageExecutionAuthority(RefreshSessionService sessions,
            AsyncJobRepository jobs, IamTenantService tenants, AppContextResolver apps, JdbcTemplate jdbc,
            StorageWriteLifecycle writes, FileRepository files, FileObjectDeletionRepository deletions, Clock clock,
            RefreshPrincipalContextRegistry principalContexts, FileParseStorageExecutionAuthority fileParse,
            NotificationAttachmentStorageAuthority notificationAttachments, DataExchangeExportStorageAuthority exchangeExports,
            BiCsvStorageAuthority biCsv, ReportExportStorageAuthority reportExports, OcrRecognitionRepository ocrRecognitions,
            ObjectProvider<LegacyStorageReadPins> legacyReads,
            ObjectProvider<io.saasforge.document.application.DocumentTemplateContentCodec> documentCodecs,
            ObjectProvider<SandboxInstanceRepository> sandboxInstances,
            ObjectProvider<SandboxOperationRepository> sandboxOperations,
            ObjectProvider<SandboxOperationResultRepository> sandboxResults,
            SandboxInlineStorageAuthority sandboxInputs,
            ObjectProvider<ObjectMapper> objectMappers, Environment environment) {
        boolean managedEsignbao = "esignbao".equalsIgnoreCase(environment.getProperty("saasforge.esign.provider"))
                && "managed".equalsIgnoreCase(environment.getProperty("saasforge.esign.esignbao.credential-mode"));
        var esignFiles = new EsignFileStorageAuthority(jobs, jdbc, clock, managedEsignbao);
        return new StorageExecutionAuthority(sessions, jobs, tenants, apps, jdbc, writes, files, deletions, clock,
                principalContexts, fileParse, notificationAttachments, exchangeExports, biCsv, reportExports, esignFiles,
                new OcrFileStorageAuthority(jobs, ocrRecognitions, clock),
                new ContractDocumentOptionsStorageAuthority(jdbc, documentCodecs),
                new FormalContractStorageAuthority(jobs, jdbc, documentCodecs, clock), legacyReads.getIfAvailable(),
                new SandboxArchiveStorageAuthority(sandboxInstances, sandboxOperations, sandboxResults, objectMappers, clock),
                sandboxInputs);
    }

    @Bean
    SandboxInlineStorageAuthority sandboxInlineStorageAuthority(ObjectProvider<SandboxInstanceRepository> instances,
            ObjectProvider<SandboxOperationRepository> operations, ObjectProvider<SandboxWorkspaceArtifactRepository> artifacts, Clock clock) {
        return new SandboxInlineStorageAuthority(instances, operations, artifacts, clock);
    }

    @Bean
    SandboxInlineProviderAdmission sandboxInlineProviderAdmission(SandboxInlineStorageAuthority inputs,
            StorageExecutionAuthority sessions, PlatformTransactionManager transactions) {
        return new SandboxInlineProviderAdmission(inputs, sessions, new TransactionTemplate(transactions));
    }

    @Bean
    DataExchangeExportStorageAuthority dataExchangeExportStorageAuthority(AsyncJobRepository jobs,
            ExchangeTemplateRepository templates, ExportExecutionContextResolver requesters,
            PublishedExchangeQueryReadService queries, DataSourceConfigurationRevisionRepository revisions,
            ExportAcceptanceRepository acceptances, Clock clock) {
        return new DataExchangeExportStorageAuthority(jobs, templates, requesters, queries, revisions, acceptances, clock);
    }

    @Bean
    ReportExportStorageAuthority reportExportStorageAuthority(AsyncJobRepository jobs, ReportExportRepository exports,
            ReportExecutionContextPort requesters, ReportSnapshotAccessAuthorizer snapshots, ReportExecutionRepository executions,
            ReportResultSnapshotRepository results, ObjectProvider<ReportBusinessSnapshotApplicationService> business, Clock clock) {
        return new ReportExportStorageAuthority(jobs, exports, requesters, snapshots, executions, results, business::getIfAvailable, clock);
    }

    @Bean
    AsyncJobRetryGuard managedDataExchangeExportRetryGuard(ObjectProvider<FileApplicationService> files,
            ExportAcceptanceRepository acceptances) {
        return job -> {
            if (!DataExchangeExportApplicationService.JOB_TYPE.equals(job.jobType())) return;
            var fileService = files.getIfAvailable();
            if (fileService != null && fileService.usesScopedStorageDispatch() && !acceptances.matches(job)) {
                throw DataExchangeJobException.permanent(ErrorType.CONFLICT, "EXCHANGE_EXPORT_ACCEPTANCE_REQUIRED",
                        "Submit a new export through the dedicated export API");
            }
        };
    }

    @Bean
    BiCsvStorageAuthority biCsvStorageAuthority(ObjectProvider<PublishedDashboardQueryService> dashboards,
            StorageWriteLifecycle writes, JdbcTemplate jdbc, Clock clock) {
        return new BiCsvStorageAuthority(dashboards::getIfAvailable, writes, jdbc, clock);
    }

    @Bean
    NotificationAttachmentStorageAuthority notificationAttachmentStorageAuthority(AsyncJobRepository jobs,
            NotificationRepository notifications, EmailTemplateConfigurationParser templates,
            ObjectProvider<NotificationSecretCodec> secrets, Clock clock) {
        return new NotificationAttachmentStorageAuthority(jobs, notifications, templates,
                secrets.getIfAvailable(NotificationSecretCodec::unavailable), clock);
    }

    @Bean
    FileParseStorageExecutionAuthority fileParseStorageExecutionAuthority(AsyncJobRepository jobs,
            FileParseRequestRepository requests, FileParseStageReceiptRepository receipts, FileParseArtifactRepository artifacts,
            FileParseArtifactRelationRepository relations, FileParseExecutionUnitRepository units,
            FileParsePreprocessUnitRepository preprocessUnits, FileParseInputItemRepository inputItems,
            FileParseGroupRepository groups,
            Clock clock, ObjectProvider<AsyncJobResultWritebackProcessor> writebacks,
            ObjectProvider<GovernedModelTurnService> governed, AppContextResolver apps, IamTenantService tenants) {
        return new FileParseStorageExecutionAuthority(jobs, requests, receipts, artifacts, relations, units,
                preprocessUnits, inputItems, groups, clock, writebacks, governed, apps, tenants);
    }

    @Bean
    FormalFileParseAiAuthority formalFileParseAiAuthority(FileParseStorageExecutionAuthority authority,
            PlatformTransactionManager manager) {
        var transaction = new TransactionTemplate(manager);
        return source -> transaction.execute(status -> authority.requireFormalAiSource(source, true));
    }

    @Bean
    JdbcPlatformStorageTargets jdbcPlatformStorageTargets(JdbcTemplate jdbc, StorageWriteRepository targets) {
        return new JdbcPlatformStorageTargets(jdbc, targets);
    }

    @Bean
    ManagedStorageCredentials managedStorageCredentials(StorageWriteRepository targets, StorageWriteLifecycle writes,
            CredentialBindingRepository bindings, CredentialRepository records, CurrentCredentialUser users,
            StorageExecutionAuthority authority, ObjectProvider<CredentialAccessService> access,
            ObjectProvider<CredentialBindingService> bindingService, JdbcPlatformStorageTargets registrations, Clock clock,
            io.saasforge.retention.port.RetentionPhysicalCleanupGuard physical) {
        return new ManagedStorageCredentials(targets, writes, bindings, records, users, authority, access, bindingService, registrations, clock, physical);
    }

    @Bean
    PlatformStorageBucketBootstrap platformStorageBucketBootstrap(JdbcPlatformStorageTargets registrations,
            StorageWriteRepository targets, CredentialRepository records, CredentialBindingRepository bindings,
            ManagedStorageCredentials objects, CurrentCredentialUser users, ObjectProvider<CredentialAccessService> access,
            ObjectProvider<CredentialBindingService> bindingService, CredentialUnitOfWork transactions, JdbcTemplate jdbc, Clock clock) {
        return new PlatformStorageBucketBootstrap(registrations, targets, records, bindings, objects, users, access, bindingService,
                transactions, jdbc, clock);
    }

}
