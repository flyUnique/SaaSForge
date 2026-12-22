package io.saasforge.app.credential.storage;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.authsession.application.RefreshPrincipalContextRegistry;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.bi.application.dashboard.PublishedDashboardQueryService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.ExportExecutionContextResolver;
import io.saasforge.dataexchange.application.port.ExportAcceptanceRepository;
import io.saasforge.asynctask.port.AsyncJobRetryGuard;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileStorageOwner;
import io.saasforge.file.application.StorageWriteLifecycle;
import io.saasforge.file.port.FileObjectDeletionRepository;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.StorageManagedCredentialPort;
import io.saasforge.file.port.StorageTargetAdmission;
import io.saasforge.file.port.StorageWriteRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.ocr.port.OcrRecognitionRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.notification.application.email.EmailTemplateConfigurationParser;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.reporting.application.execution.ReportSnapshotAccessAuthorizer;
import io.saasforge.reporting.application.port.ReportExecutionContextPort;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportExportRepository;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.retention.port.RetentionPhysicalCleanupGuard;
import io.saasforge.sandbox.port.SandboxInlineInputAdmission;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class ManagedStorageCredentialConfigurationTest {
    @Test
    void assemblesTheOwningManagementAndScopedConsumerWithTransportPending() {
        new ApplicationContextRunner()
                .withUserConfiguration(ManagedStorageCredentialConfiguration.class,
                        PlatformStorageTargetManagement.class, PlatformStorageTargetController.class)
                .withBean(StorageWriteRepository.class, () -> mock(StorageWriteRepository.class))
                .withBean(StorageWriteLifecycle.class, () -> mock(StorageWriteLifecycle.class))
                .withBean(FileRepository.class, () -> mock(FileRepository.class))
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(FileObjectDeletionRepository.class, () -> mock(FileObjectDeletionRepository.class))
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(DataSourceConfigurationRevisionRepository.class, () -> mock(DataSourceConfigurationRevisionRepository.class))
                .withBean(ExchangeTemplateRepository.class, () -> mock(ExchangeTemplateRepository.class))
                .withBean(ExportExecutionContextResolver.class, () -> mock(ExportExecutionContextResolver.class))
                .withBean(ExportAcceptanceRepository.class, () -> mock(ExportAcceptanceRepository.class))
                .withBean(PublishedExchangeQueryReadService.class, () -> mock(PublishedExchangeQueryReadService.class))
                .withBean(OcrRecognitionRepository.class, () -> mock(OcrRecognitionRepository.class))
                .withBean(FileParseArtifactRelationRepository.class, () -> mock(FileParseArtifactRelationRepository.class))
                .withBean(FileParseInputItemRepository.class, () -> mock(FileParseInputItemRepository.class))
                .withBean(FileParsePreprocessUnitRepository.class, () -> mock(FileParsePreprocessUnitRepository.class))
                .withBean(FileParseExecutionUnitRepository.class, () -> mock(FileParseExecutionUnitRepository.class))
                .withBean(FileParseGroupRepository.class, () -> mock(FileParseGroupRepository.class))
                .withBean(FileParseArtifactRepository.class, () -> mock(FileParseArtifactRepository.class))
                .withBean(FileParseRequestRepository.class, () -> mock(FileParseRequestRepository.class))
                .withBean(FileParseStageReceiptRepository.class, () -> mock(FileParseStageReceiptRepository.class))
                .withBean(ReportExecutionRepository.class, () -> mock(ReportExecutionRepository.class))
                .withBean(ReportResultSnapshotRepository.class, () -> mock(ReportResultSnapshotRepository.class))
                .withBean(ReportExportRepository.class, () -> mock(ReportExportRepository.class))
                .withBean(ReportExecutionContextPort.class, () -> mock(ReportExecutionContextPort.class))
                .withBean(ReportSnapshotAccessAuthorizer.class, () -> mock(ReportSnapshotAccessAuthorizer.class))
                .withBean(NotificationRepository.class, () -> mock(NotificationRepository.class))
                .withBean(PublishedDashboardQueryService.class, () -> mock(PublishedDashboardQueryService.class))
                .withBean(EmailTemplateConfigurationParser.class, () -> mock(EmailTemplateConfigurationParser.class))
                .withBean(CurrentCredentialUser.class, () -> mock(CurrentCredentialUser.class))
                .withBean(RefreshSessionService.class, () -> mock(RefreshSessionService.class))
                .withBean(RefreshPrincipalContextRegistry.class, () -> mock(RefreshPrincipalContextRegistry.class))
                .withBean(IamTenantService.class, () -> mock(IamTenantService.class))
                .withBean(AppContextResolver.class, () -> mock(AppContextResolver.class))
                .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .withBean(CredentialBindingRepository.class, () -> mock(CredentialBindingRepository.class))
                .withBean(CredentialRepository.class, () -> mock(CredentialRepository.class))
                .withBean(CredentialBindingService.class, () -> mock(CredentialBindingService.class))
                .withBean(CredentialUnitOfWork.class, () -> mock(CredentialUnitOfWork.class))
                .withBean(RetentionPhysicalCleanupGuard.class, () -> mock(RetentionPhysicalCleanupGuard.class))
                .withBean(Clock.class, Clock::systemUTC)
                .run(context -> {
                    assertThat(context).hasNotFailed()
                        .hasSingleBean(PlatformStorageTargetController.class)
                        .hasSingleBean(PlatformStorageTargetManagement.class)
                        .hasSingleBean(StorageManagedCredentialPort.class)
                        .hasSingleBean(FileParseStorageExecutionAuthority.class)
                        .hasSingleBean(DataExchangeExportStorageAuthority.class)
                        .hasSingleBean(ReportExportStorageAuthority.class)
                        .hasSingleBean(AsyncJobRetryGuard.class)
                        .hasSingleBean(NotificationAttachmentStorageAuthority.class)
                        .hasSingleBean(BiCsvStorageAuthority.class)
                        .hasSingleBean(PlatformStorageBucketBootstrap.class)
                        .hasSingleBean(SandboxInlineInputAdmission.class)
                        .doesNotHaveBean(FileStorageOwner.class)
                        .doesNotHaveBean(StorageTargetAdmission.class)
                        .doesNotHaveBean(ObjectStoragePort.class);
                    var historicalExport = io.saasforge.asynctask.core.AsyncJob.create(
                            new io.saasforge.asynctask.core.SubmitAsyncJobCommand(1L, 2L, "data_exchange_export",
                                    "data_exchange_template_version", "7", java.util.Map.of(), 3),
                            42L, io.saasforge.asynctask.core.AsyncJobRequester.system(), "fixture", java.time.Instant.now());
                    context.getBean(AsyncJobRetryGuard.class).requireRetryable(historicalExport);
                    verifyNoInteractions(context.getBean(ExportAcceptanceRepository.class));
                    assertThat(context.getBeansOfType(ScopedCredentialConsumerPort.class).values())
                            .extracting(ScopedCredentialConsumerPort::consumerType)
                            .containsExactlyInAnyOrder("FILE_STORAGE_TARGET", "FILE_STORAGE_BUCKET_BOOTSTRAP");
                });
    }
}
