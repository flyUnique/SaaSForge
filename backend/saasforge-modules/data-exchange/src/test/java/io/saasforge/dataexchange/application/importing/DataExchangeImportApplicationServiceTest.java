package io.saasforge.dataexchange.application.importing;

import io.saasforge.dataexchange.support.AsyncJobSnapshots;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobPage;
import io.saasforge.asynctask.core.AsyncJobPageQuery;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobStepStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.file.ArchivedExchangeFile;
import io.saasforge.dataexchange.application.file.ExchangeFileRole;
import io.saasforge.dataexchange.application.job.DataExchangeJobException;
import io.saasforge.dataexchange.application.job.DataExchangeJobView;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.ImportHandler;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DataExchangeImportApplicationServiceTest {

    private static final Long TENANT_ID = 101L;
    private static final Long APP_ID = 2L;
    private static final Long TEMPLATE_ID = 401L;
    private static final Long TEMPLATE_VERSION_ID = 501L;
    private static final Instant NOW = Instant.parse("2026-07-15T08:00:00Z");

    @Test
    void createStoresWaitingInputWithoutTriggeringWorker() {
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeFilePort files = mock(ExchangeFilePort.class);
        AsyncJobTrigger trigger = mock(AsyncJobTrigger.class);
        InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
        ExchangeTemplateVersion templateVersion = strictTemplateVersion();
        when(templates.findVersion(APP_ID, TENANT_ID, TEMPLATE_VERSION_ID)).thenReturn(Optional.of(templateVersion));
        when(templates.findForManagement(APP_ID, TENANT_ID, TEMPLATE_ID))
                .thenReturn(Optional.of(template().publish(TEMPLATE_VERSION_ID, NOW.minusSeconds(1))));
        DataExchangeImportApplicationService service = service(templates, files, jobs, trigger);

        DataExchangeJobView view = service.create(createCommand());

        AsyncJob job = jobs.findById(TENANT_ID, view.jobId()).orElseThrow();
        assertThat(job.sourceAppId()).isEqualTo(APP_ID);
        assertThat(job.jobType()).isEqualTo(DataExchangeImportApplicationService.JOB_TYPE);
        assertThat(job.status()).isEqualTo(AsyncJobStatus.WAITING_INPUT);
        assertThat(job.progressPercent()).isZero();
        assertThat(job.progressDescription()).isEqualTo("waiting for import source");
        assertThat(job.triggerMode()).isEqualTo(AsyncJobTriggerMode.THREAD);
        assertThat(job.payload()).containsEntry("templateVersionId", TEMPLATE_VERSION_ID.toString());
        org.mockito.Mockito.verify(trigger, org.mockito.Mockito.never()).trigger(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void importSourceReplacementRequiresWaitingSourceAndCurrentBusinessPermission() {
        var repository = mock(AsyncJobRepository.class);
        var job = mock(AsyncJob.class);
        var service = new DataExchangeImportApplicationService(
                mock(ExchangeTemplateRepository.class), mock(ExchangeFilePort.class),
                mock(ImportHandlerRegistry.class), mock(AsyncJobService.class), repository,
                mock(AsyncJobControlService.class), mock(AsyncJobProgressService.class), new DataExchangeProperties());
        var context = admin(ExchangePermissionCodes.JOB_IMPORT);
        when(repository.findById(TENANT_ID, APP_ID, 901L)).thenReturn(Optional.of(job));
        when(job.jobType()).thenReturn(DataExchangeImportApplicationService.JOB_TYPE);
        when(job.status()).thenReturn(AsyncJobStatus.WAITING_INPUT);
        when(job.progressDescription()).thenReturn(DataExchangeImportApplicationService.WAITING_SOURCE_DESCRIPTION);

        org.assertj.core.api.Assertions.assertThatCode(() -> service.requireSourceUpload(context, 901L))
                .doesNotThrowAnyException();
        when(job.progressDescription()).thenReturn(DataExchangeImportApplicationService.WAITING_CONFIRMATION_DESCRIPTION);
        assertThatThrownBy(() -> service.requireSourceUpload(context, 901L))
                .isInstanceOfSatisfying(DataExchangeJobException.class,
                        failure -> assertThat(failure.errorCode()).isEqualTo("EXCHANGE_IMPORT_JOB_STATE_INVALID"));
        when(job.progressDescription()).thenReturn(DataExchangeImportApplicationService.WAITING_SOURCE_DESCRIPTION);
        when(job.status()).thenReturn(AsyncJobStatus.RUNNING);
        assertThatThrownBy(() -> service.requireSourceUpload(context, 901L)).isInstanceOf(DataExchangeJobException.class);
        assertThatThrownBy(() -> service.requireSourceUpload(admin(ExchangePermissionCodes.JOB_READ), 901L))
                .isInstanceOf(DataExchangeJobException.class);
        assertThatThrownBy(() -> service.requireSourceUpload(context, 902L)).isInstanceOf(DataExchangeJobException.class);
    }

    @Test
    void createRejectsIdempotencyKeyOwnedByAnotherJobType() {
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeFilePort files = mock(ExchangeFilePort.class);
        AsyncJobTrigger trigger = mock(AsyncJobTrigger.class);
        InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
        ExchangeTemplateVersion templateVersion = strictTemplateVersion();
        when(templates.findVersion(APP_ID, TENANT_ID, TEMPLATE_VERSION_ID)).thenReturn(Optional.of(templateVersion));
        when(templates.findForManagement(APP_ID, TENANT_ID, TEMPLATE_ID))
                .thenReturn(Optional.of(template().publish(TEMPLATE_VERSION_ID, NOW.minusSeconds(1))));
        jobs.insert(existingJob(
                8001L,
                "pdf_generate",
                "pdf_document",
                "contract-1",
                "import:records:20260715"
        ));
        DataExchangeImportApplicationService service = service(templates, files, jobs, trigger);

        assertThatThrownBy(() -> service.create(createCommand()))
                .isInstanceOfSatisfying(
                        DataExchangeJobException.class,
                        exception -> assertThat(exception.errorCode())
                                .isEqualTo("EXCHANGE_JOB_IDEMPOTENCY_CONFLICT")
                );
    }

    @Test
    void startValidationRequiresExactlyOneAvailableImportSourceBinding() {
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeFilePort files = mock(ExchangeFilePort.class);
        AsyncJobTrigger trigger = mock(AsyncJobTrigger.class);
        InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
        ExchangeTemplateVersion templateVersion = strictTemplateVersion();
        when(templates.findVersion(APP_ID, TENANT_ID, TEMPLATE_VERSION_ID)).thenReturn(Optional.of(templateVersion));
        when(templates.findForManagement(APP_ID, TENANT_ID, TEMPLATE_ID))
                .thenReturn(Optional.of(template().publish(TEMPLATE_VERSION_ID, NOW.minusSeconds(1))));
        DataExchangeImportApplicationService service = service(templates, files, jobs, trigger);
        DataExchangeJobView view = service.create(createCommand());
        when(files.findByJobRole(TENANT_ID, APP_ID, view.jobId(), ExchangeFileRole.IMPORT_SOURCE))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.startValidation(
                admin(ExchangePermissionCodes.JOB_IMPORT),
                view.jobId()
        )).isInstanceOfSatisfying(
                DataExchangeJobException.class,
                exception -> assertThat(exception.errorCode()).isEqualTo("EXCHANGE_IMPORT_SOURCE_MISSING")
        );
    }

    @Test
    void startValidationResumesSameWaitingJobWhenImportSourceIsBound() {
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeFilePort files = mock(ExchangeFilePort.class);
        AsyncJobTrigger trigger = mock(AsyncJobTrigger.class);
        InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
        ExchangeTemplateVersion templateVersion = strictTemplateVersion();
        when(templates.findVersion(APP_ID, TENANT_ID, TEMPLATE_VERSION_ID)).thenReturn(Optional.of(templateVersion));
        when(templates.findForManagement(APP_ID, TENANT_ID, TEMPLATE_ID))
                .thenReturn(Optional.of(template().publish(TEMPLATE_VERSION_ID, NOW.minusSeconds(1))));
        DataExchangeImportApplicationService service = service(templates, files, jobs, trigger);
        DataExchangeJobView view = service.create(createCommand());
        when(files.findByJobRole(TENANT_ID, APP_ID, view.jobId(), ExchangeFileRole.IMPORT_SOURCE))
                .thenReturn(Optional.of(new ArchivedExchangeFile(
                        "file-001",
                        "records.xlsx",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                        1024L,
                        "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                        ExchangeFileRole.IMPORT_SOURCE
                )));

        DataExchangeJobView resumed = service.startValidation(
                admin(ExchangePermissionCodes.JOB_IMPORT),
                view.jobId()
        );

        assertThat(resumed.jobId()).isEqualTo(view.jobId());
        assertThat(jobs.findById(TENANT_ID, view.jobId())).get()
                .extracting(AsyncJob::status)
                .isEqualTo(AsyncJobStatus.PENDING);
    }

    @Test
    void confirmPersistsAwaitConfirmationStepBeforeResumingSameJob() {
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeFilePort files = mock(ExchangeFilePort.class);
        AsyncJobTrigger trigger = mock(AsyncJobTrigger.class);
        InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
        Long jobId = 9002L;
        jobs.insert(AsyncJob.rehydrate(
                TENANT_ID,
                APP_ID,
                jobId,
                new AsyncJobRequester(PrincipalType.SYS_USER, 7001L),
                DataExchangeImportApplicationService.JOB_TYPE,
                "data_exchange_template_version",
                TEMPLATE_VERSION_ID.toString(),
                Map.of("templateVersionId", TEMPLATE_VERSION_ID.toString()),
                3,
                null,
                AsyncJobTriggerMode.THREAD,
                0,
                null,
                "trace-test",
                NOW,
                List.of(
                        AsyncJobStep.succeeded("validate:template", Map.of()),
                        AsyncJobStep.succeeded("validate:rows", Map.of("validRows", 2))
                ),
                AsyncJobStatus.WAITING_INPUT,
                1,
                80,
                DataExchangeImportApplicationService.WAITING_CONFIRMATION_DESCRIPTION,
                Map.of(),
                null,
                NOW,
                NOW,
                null,
                NOW,
                0L
        ));
        DataExchangeImportApplicationService service = service(templates, files, jobs, trigger);

        DataExchangeJobView confirmed = service.confirm(
                admin(ExchangePermissionCodes.JOB_CONFIRM),
                jobId
        );

        assertThat(confirmed.status()).isEqualTo(AsyncJobStatus.PENDING);
        assertThat(jobs.findById(TENANT_ID, jobId)).get().satisfies(job -> assertThat(job.steps())
                .anySatisfy(step -> {
                    assertThat(step.stepName()).isEqualTo("await:confirmation");
                    assertThat(step.status()).isEqualTo(AsyncJobStepStatus.SUCCEEDED);
                    assertThat(step.resultPayload()).containsEntry("mode", "USER_CONFIRMED");
                }));
    }

    private static DataExchangeImportApplicationService service(
            ExchangeTemplateRepository templates,
            ExchangeFilePort files,
            InMemoryAsyncJobRepository jobs,
            AsyncJobTrigger trigger
    ) {
        when(trigger.supports(AsyncJobTriggerMode.THREAD)).thenReturn(true);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        AsyncJobService jobService = new AsyncJobService(jobs, () -> 9001L, clock, trigger);
        return new DataExchangeImportApplicationService(
                templates,
                files,
                new ImportHandlerRegistry(List.of(handlerSupporting(ImportCommitMode.PARTIAL))),
                jobService,
                jobs,
                new AsyncJobControlService(jobs, clock, trigger),
                new AsyncJobProgressService(jobs, clock),
                new DataExchangeProperties()
        );
    }

    private static CreateImportJobCommand createCommand() {
        return new CreateImportJobCommand(
                admin(ExchangePermissionCodes.JOB_IMPORT),
                TEMPLATE_VERSION_ID,
                "import:records:20260715"
        );
    }

    private static ExchangeTemplate template() {
        return ExchangeTemplate.create(TEMPLATE_ID, APP_ID, "record-import", ExchangeDirection.IMPORT, MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(60));
    }

    private static ExchangeTemplateVersion strictTemplateVersion() {
        return ExchangeTemplateVersion.draft(
                        TEMPLATE_VERSION_ID,
                        TEMPLATE_ID,
                        1,
                        ExchangeConfigSource.ONLINE,
                        ExchangeProcessingMode.STRICT_TEMPLATE,
                        "sealed-template-file",
                        null,
                        "record-import",
                        ImportCommitMode.PARTIAL,
                        ImportExecutionMode.REQUIRE_CONFIRMATION,
                        "{\"sheetName\":\"Records\",\"headers\":[\"record_no\",\"status\"]}",
                        1000,
                        30,
                        7001L,
                        NOW.minusSeconds(30)
                )
                .submit(7002L, NOW.minusSeconds(20))
                .approve(8001L, NOW.minusSeconds(10));
    }

    private static ImportHandler handlerSupporting(ImportCommitMode mode) {
        return new ImportHandler() {
                @Override public String contractVersion() { return "fixture-v1"; }

        @Override
            public String handlerCode() {
                return "record-import";
            }

            @Override
            public Set<ImportCommitMode> supportedCommitModes() {
                return Set.of(mode);
            }

            @Override
            public ImportBatchValidationResult validateBatch(ImportContext context, ImportBatch batch) {
                return ImportBatchValidationResult.valid();
            }

            @Override
            public ImportBatchApplyResult applyBatch(ImportContext context, ImportBatch batch) {
                return ImportBatchApplyResult.applied(batch.size());
            }
        };
    }

    private static SecurityContext admin(String... permissions) {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant-101", "INTERNAL", "Tenant 101", 1L),
                new io.saasforge.security.AppContext(APP_ID, "app-2", "App 2", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7001L, "Admin", "INTERNAL"),
                Set.of(),
                Set.of(permissions),
                List.<SecurityDataScope>of(),
                "11111111111111111111111111111111"
        );
    }

    private static AsyncJob existingJob(
            Long jobId,
            String jobType,
            String bizType,
            String bizId,
            String idempotencyKey
    ) {
        return AsyncJob.rehydrate(
                TENANT_ID,
                APP_ID,
                jobId,
                new AsyncJobRequester(PrincipalType.SYS_USER, 7001L),
                jobType,
                bizType,
                bizId,
                Map.of(),
                3,
                idempotencyKey,
                AsyncJobTriggerMode.THREAD,
                0,
                null,
                "trace-existing",
                NOW.minusSeconds(300),
                List.of(),
                AsyncJobStatus.PENDING,
                0,
                0,
                "",
                Map.of(),
                null,
                NOW.minusSeconds(300),
                null,
                null,
                NOW.minusSeconds(300),
                0L
        );
    }

    private static final class InMemoryAsyncJobRepository implements AsyncJobRepository {

        private final Map<Long, AsyncJob> jobs = new LinkedHashMap<>();

        @Override
        public void insert(AsyncJob job) {
            jobs.put(job.jobId(), AsyncJobSnapshots.snapshot(job));
        }

        @Override
        public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            AsyncJob current = jobs.get(job.jobId());
            if (current == null || !java.util.Objects.equals(current.tenantId(), job.tenantId())
                    || !java.util.Objects.equals(current.sourceAppId(), job.sourceAppId())
                    || current.versionNo() != expectedVersionNo) return false;
            jobs.put(job.jobId(), AsyncJobSnapshots.snapshot(job));
            return true;
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            return Optional.ofNullable(jobs.get(jobId)).map(AsyncJobSnapshots::snapshot);
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return findById(jobId).filter(job -> job.tenantId().equals(tenantId));
        }

        @Override
        public Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope scope, Long tenantId, Long sourceAppId, String idempotencyKey) {
            return jobs.values().stream()
                    .filter(job -> job.executionScope() == scope)
                    .filter(job -> java.util.Objects.equals(job.tenantId(), tenantId))
                    .filter(job -> java.util.Objects.equals(job.sourceAppId(), sourceAppId))
                    .filter(job -> idempotencyKey != null && idempotencyKey.equals(job.idempotencyKey()))
                    .findFirst();
        }

        @Override
        public Optional<AsyncJob> findNextRunnable(Instant now) {
            return Optional.empty();
        }

        @Override
        public List<AsyncJob> findRunnable(Instant now, int limit) {
            return List.of();
        }

        @Override
        public List<AsyncJob> findRunnable(Long tenantId, Instant now, int limit) {
            return List.of();
        }

        @Override
        public AsyncJobPage page(AsyncJobPageQuery query) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            return findById(tenantId, jobId);
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findLatestByBusinessReference(
            Long tenantId,
            Long sourceAppId,
            String jobType,
            String bizType,
            String bizId
    ) {
            return java.util.Optional.empty();
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findFailedByBizIds(
            Long tenantId,
            String jobType,
            String bizType,
            java.util.Collection<String> bizIds
    ) {
            return java.util.List.of();
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunnableAfter(java.time.Instant now, io.saasforge.asynctask.core.AsyncJobRunnableCursor cursor, int limit) {
            throw new AssertionError("Unused async capability: findRunnableAfter");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunnable(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimRunnable");
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> claimById(Long jobId, java.time.Instant now) {
            throw new AssertionError("Unused async capability: claimById");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimWaitingTimedOut(io.saasforge.asynctask.core.AsyncJobStatus waitingStatus, String errorCode, java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimWaitingTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunningTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimRunningTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimQueuedTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimQueuedTimedOut");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageVisible(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            return page(query);
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageByJobTypes(io.saasforge.asynctask.core.AsyncJobPageQuery query, java.util.Set<String> jobTypes) {
            throw new AssertionError("Unused async capability: pageByJobTypes");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRetentionCandidates(
            Long tenantId,
            Long sourceAppId,
            java.util.Set<String> jobTypes,
            java.util.Set<io.saasforge.asynctask.core.AsyncJobStatus> statuses,
            java.time.Instant cutoff,
            java.time.Instant cursorAt,
            Long cursorId,
            int limit,
            Long excludedJobId
    ) {
            throw new AssertionError("Unused async capability: findRetentionCandidates");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunningTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: findRunningTimedOut");
        }

        @Override
        public boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) {
            throw new AssertionError("Unused async capability: deleteIfVersionMatches");
        }

        @Override
        public boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo) {
            throw new AssertionError("Unused async capability: deletePlatformIfVersionMatches");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingInputTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: findWaitingInputTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingCallbackTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: findWaitingCallbackTimedOut");
        }
}

}
