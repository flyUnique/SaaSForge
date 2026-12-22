package io.saasforge.contract.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStateConflictException;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.application.command.CreateContractTemplatePreviewJobCommand;
import io.saasforge.contract.domain.ContractTemplate;
import io.saasforge.contract.domain.ContractTemplateSigningPolicy;
import io.saasforge.contract.domain.ContractTemplateStatus;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.domain.ContractTemplateVersion.SigningOptions;
import io.saasforge.contract.domain.ContractSignFieldDefinition;
import io.saasforge.contract.domain.ContractSignFieldDefinition.CoordinateOrigin;
import io.saasforge.contract.port.ContractDocumentRenderPort;
import io.saasforge.contract.port.ContractDocumentRenderPort.RenderedContractDocument;
import io.saasforge.contract.port.ContractFilePort;
import io.saasforge.contract.port.ContractFilePort.StoredContractFile;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.time.Instant;
import java.time.Clock;
import java.time.ZoneOffset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ContractTemplatePreviewApplicationServiceTest {

    @Test
    void previewInputRecordsAcceptZeroVersionAndDefensivelyCopyNullableJsonWithoutLoggingValues() {
        List<Object> nestedList = new ArrayList<>();
        nestedList.add("private-sample-value");
        nestedList.add(null);
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("nested", nestedList);
        Map<String, Object> sampleData = new LinkedHashMap<>();
        sampleData.put("customerName", "private-customer-name");
        sampleData.put("nullable", null);
        sampleData.put("object", nested);

        CreateContractTemplatePreviewJobCommand command = new CreateContractTemplatePreviewJobCommand(
                0, 4101L, 7101L, 4201L, sampleData, List.of()
        );
        ContractTemplatePreviewJobPayload payload = new ContractTemplatePreviewJobPayload(
                "3101", "3201", 0, "4101", "7101", "4201", sampleData, List.of(), "a".repeat(64)
        );

        nestedList.set(0, "changed");
        nested.put("extra", "changed");
        sampleData.put("late", "changed");

        assertThat(command.sampleData()).containsOnlyKeys("customerName", "nullable", "object");
        assertThat(command.sampleData().get("nullable")).isNull();
        assertThat(command.sampleData().get("object")).isEqualTo(Map.of(
                "nested", java.util.Arrays.asList("private-sample-value", null)
        ));
        assertThat(payload.sampleData()).isEqualTo(command.sampleData());
        assertThatThrownBy(() -> command.sampleData().put("mutate", true))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> ((Map<String, Object>) command.sampleData().get("object"))
                .put("mutate", true)).isInstanceOf(UnsupportedOperationException.class);
        assertThat(command.toString())
                .doesNotContain("private-sample-value", "private-customer-name", "customerName");
        assertThat(payload.toString())
                .doesNotContain("private-sample-value", "private-customer-name", "customerName");
    }

    @Test
    void previewInputRecordsRejectNegativeVersionAndInvalidIdentifiers() {
        assertThatThrownBy(() -> new CreateContractTemplatePreviewJobCommand(
                -1, 4101L, 7101L, 4201L, Map.of(), List.of()
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ContractTemplatePreviewJobPayload(
                "0", "3201", 0, "4101", "7101", "4201", Map.of(), List.of(), "a".repeat(64)
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ContractTemplatePreviewJobPayload(
                "9".repeat(100), "3201", 0, "4101", "7101", "4201", Map.of(), List.of(), "a".repeat(64)
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("templateId");
    }

    @Test
    void publicViewCopiesValidatedPdfMetadataAndEnforcesStatusShape() {
        List<ContractTemplatePreviewJobView.PageView> pages = new ArrayList<>(List.of(
                new ContractTemplatePreviewJobView.PageView(1, "595.00", "842", 0)
        ));
        ContractTemplatePreviewJobView succeeded = new ContractTemplatePreviewJobView(
                9001L, "ctpa-" + "b".repeat(64), ContractTemplatePreviewJobView.Status.SUCCEEDED,
                "FILE-1", "c".repeat(64), 1, pages,
                List.of(new ContractTemplatePreviewJobView.KeywordMatchView(
                        "companySeal", 1, 1, "12.50", "20"
                )),
                List.of(new ContractTemplatePreviewJobView.ResolvedFieldView(
                        "companySeal", "KEYWORD", 1, "12.5", "20", "80", "40"
                )),
                "d".repeat(64), null, FIXED_NOW.plusSeconds(3600)
        );

        pages.clear();

        assertThat(succeeded.pages()).containsExactly(
                new ContractTemplatePreviewJobView.PageView(1, "595", "842", 0));
        assertThat(succeeded.keywordMatches().getFirst().x()).isEqualTo("12.5");
        assertThatThrownBy(() -> succeeded.pages().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new ContractTemplatePreviewJobView(
                9001L, "ctpa-" + "b".repeat(64), ContractTemplatePreviewJobView.Status.PENDING,
                "FILE-1", null, null, List.of(), List.of(), List.of(),
                "d".repeat(64), null, null
        )).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void publicViewRejectsIntegerMinDecimalScaleWithoutExpandingIt() {
        assertThatThrownBy(() -> new ContractTemplatePreviewJobView.PageView(
                1, "1e2147483648", "842", 0
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("decimal normalization limit");
    }

    @Test
    void submitsInitialAttemptWithFixedLengthTrustedIdentityAndExactPayload() {
        AsyncJobService jobService = mock(AsyncJobService.class);
        AsyncJobControlService controlService = mock(AsyncJobControlService.class);
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        ContractFilePort files = mock(ContractFilePort.class);
        ContractTemplateVersion version = configuredVersion(3101L);
        when(templates.findById(1L, 3101L)).thenReturn(Optional.of(template(3101L)));
        when(versions.findById(1L, 3201L)).thenReturn(Optional.of(version));
        when(jobs.findLatestByBusinessReference(
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString()
        )).thenReturn(Optional.empty());
        when(jobService.submitOrGet(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> {
                    SubmitAsyncJobCommand submitted = invocation.getArgument(0);
                    return AsyncJob.create(
                            submitted, 9001L, AsyncJobRequester.system(), "trace-preview", FIXED_NOW
                    );
                });
        ContractTemplatePreviewApplicationService asyncService = new ContractTemplatePreviewApplicationService(
                templates,
                versions,
                renderer,
                jobService,
                controlService,
                jobs,
                files,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC),
                new tools.jackson.databind.json.JsonMapper()
        );

        ContractTemplatePreviewApplicationService.PreviewJobReference reference = asyncService.submit(
                context(), 3101L, 3201L, new CreateContractTemplatePreviewJobCommand(
                        version.rowVersionNo(), 4101L, 7101L, 4201L,
                        Map.of("contractNo", "C-UNSAVED"), List.of()
                )
        );

        assertThat(reference.jobId()).isEqualTo(9001L);
        ArgumentCaptor<SubmitAsyncJobCommand> submitted = ArgumentCaptor.forClass(SubmitAsyncJobCommand.class);
        verify(jobService).submitOrGet(submitted.capture(), org.mockito.ArgumentMatchers.any());
        assertThat(submitted.getValue().jobType()).isEqualTo("contract_template_preview");
        assertThat(submitted.getValue().bizType()).isEqualTo("CONTRACT_TEMPLATE_PREVIEW");
        assertThat(submitted.getValue().bizId()).startsWith("ctpr-").hasSize(69);
        assertThat(submitted.getValue().idempotencyKey()).startsWith("ctpa-").hasSize(69);
        assertThat(submitted.getValue().payload()).containsOnlyKeys(
                "templateId", "versionId", "versionNo", "documentTemplateId", "documentRevisionId", "documentMappingId",
                "sampleData", "signFields", "inputHash"
        );
        assertThat(submitted.getValue().payload())
                .containsEntry("templateId", "3101")
                .containsEntry("versionId", "3201")
                .containsEntry("versionNo", version.rowVersionNo());
        verify(renderer).validateReference(1L, 4101L, 7101L, 4201L);
    }

    @Test
    void reusesEquivalentPendingAttemptWithoutSubmittingAnotherJob() {
        AsyncJobService jobService = mock(AsyncJobService.class);
        AsyncJobControlService controlService = mock(AsyncJobControlService.class);
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        ContractFilePort files = mock(ContractFilePort.class);
        ContractTemplateVersion version = configuredVersion(3101L);
        Map<String, Object> payload = previewPayload(version);
        AsyncJob pending = previewJob(8001L, AsyncJobStatus.PENDING, payload);
        when(templates.findById(1L, 3101L)).thenReturn(Optional.of(template(3101L)));
        when(versions.findById(1L, 3201L)).thenReturn(Optional.of(version));
        when(jobs.findLatestByBusinessReference(
                101L, 1L, "contract_template_preview", "CONTRACT_TEMPLATE_PREVIEW", pending.bizId()
        )).thenReturn(Optional.of(pending));
        ContractTemplatePreviewApplicationService asyncService = asyncService(
                jobService, controlService, jobs, files);

        assertThat(asyncService.submit(context(), 3101L, 3201L, previewCommand(version)).jobId())
                .isEqualTo(8001L);

        verify(jobService, never()).submitOrGet(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        verify(controlService, never()).retry(org.mockito.ArgumentMatchers.anyLong(), any(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void retriesEquivalentFailedAttemptInsteadOfCreatingAnotherJob() {
        AsyncJobService jobService = mock(AsyncJobService.class);
        AsyncJobControlService controlService = mock(AsyncJobControlService.class);
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        ContractFilePort files = mock(ContractFilePort.class);
        ContractTemplateVersion version = configuredVersion(3101L);
        AsyncJob failed = previewJob(8002L, AsyncJobStatus.FAILED, previewPayload(version));
        AsyncJob retried = previewJob(8002L, AsyncJobStatus.PENDING, previewPayload(version));
        when(templates.findById(1L, 3101L)).thenReturn(Optional.of(template(3101L)));
        when(versions.findById(1L, 3201L)).thenReturn(Optional.of(version));
        when(jobs.findLatestByBusinessReference(
                101L, 1L, "contract_template_preview", "CONTRACT_TEMPLATE_PREVIEW", failed.bizId()
        )).thenReturn(Optional.of(failed));
        when(controlService.retry(101L, 1L, 8002L)).thenReturn(retried);
        ContractTemplatePreviewApplicationService asyncService = asyncService(
                jobService, controlService, jobs, files);

        assertThat(asyncService.submit(context(), 3101L, 3201L, previewCommand(version)).jobId())
                .isEqualTo(8002L);

        verify(controlService).retry(101L, 1L, 8002L);
        verify(jobService, never()).submitOrGet(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void normalizesJsonNumberTypesBeforeReusingEquivalentPendingPayload() {
        AsyncJobService jobService = mock(AsyncJobService.class);
        AsyncJobControlService controlService = mock(AsyncJobControlService.class);
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        ContractFilePort files = mock(ContractFilePort.class);
        ContractTemplateVersion version = configuredVersion(3101L);
        Map<String, Object> persistedPayload = new LinkedHashMap<>(previewPayload(version));
        persistedPayload.put("versionNo", Math.toIntExact(version.rowVersionNo()));
        AsyncJob pending = previewJob(8010L, AsyncJobStatus.PENDING, Map.copyOf(persistedPayload));
        when(templates.findById(1L, 3101L)).thenReturn(Optional.of(template(3101L)));
        when(versions.findById(1L, 3201L)).thenReturn(Optional.of(version));
        when(jobs.findLatestByBusinessReference(
                101L, 1L, "contract_template_preview", "CONTRACT_TEMPLATE_PREVIEW", pending.bizId()
        )).thenReturn(Optional.of(pending));

        assertThat(asyncService(jobService, controlService, jobs, files)
                .submit(context(), 3101L, 3201L, previewCommand(version)).jobId()).isEqualTo(8010L);

        verify(jobService, never()).submitOrGet(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void reloadsActiveAttemptWhenFailedRetryLosesAStateRace() {
        AsyncJobService jobService = mock(AsyncJobService.class);
        AsyncJobControlService controlService = mock(AsyncJobControlService.class);
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        ContractFilePort files = mock(ContractFilePort.class);
        ContractTemplateVersion version = configuredVersion(3101L);
        Map<String, Object> payload = previewPayload(version);
        AsyncJob failed = previewJob(8011L, AsyncJobStatus.FAILED, payload);
        AsyncJob activeWinner = previewJob(8011L, AsyncJobStatus.PENDING, payload);
        when(templates.findById(1L, 3101L)).thenReturn(Optional.of(template(3101L)));
        when(versions.findById(1L, 3201L)).thenReturn(Optional.of(version));
        when(jobs.findLatestByBusinessReference(
                101L, 1L, "contract_template_preview", "CONTRACT_TEMPLATE_PREVIEW", failed.bizId()
        )).thenReturn(Optional.of(failed));
        when(controlService.retry(101L, 1L, 8011L)).thenThrow(AsyncJobStateConflictException.retry(
                8011L, new IllegalStateException("race")));
        when(jobs.findById(101L, 1L, 8011L)).thenReturn(Optional.of(activeWinner));

        assertThat(asyncService(jobService, controlService, jobs, files)
                .submit(context(), 3101L, 3201L, previewCommand(version)).jobId()).isEqualTo(8011L);
    }

    @Test
    void concurrentSameHashDifferentLayoutNeverReturnsTheWrongPayload() {
        AsyncJobService jobService = mock(AsyncJobService.class);
        AsyncJobControlService controlService = mock(AsyncJobControlService.class);
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        ContractFilePort files = mock(ContractFilePort.class);
        ContractTemplateVersion version = configuredVersion(3101L);
        List<ContractSignFieldDefinition> oldLayout = List.of(coordinateField("10"));
        List<ContractSignFieldDefinition> newLayout = List.of(coordinateField("20"));
        Map<String, Object> oldPayload = previewPayload(version, oldLayout);
        Map<String, Object> newPayload = previewPayload(version, newLayout);
        assertThat(oldPayload.get("inputHash")).isEqualTo(newPayload.get("inputHash"));
        AsyncJob collisionWinner = previewJob(8012L, AsyncJobStatus.PENDING, oldPayload);
        when(templates.findById(1L, 3101L)).thenReturn(Optional.of(template(3101L)));
        when(versions.findById(1L, 3201L)).thenReturn(Optional.of(version));
        when(jobs.findLatestByBusinessReference(
                101L, 1L, "contract_template_preview", "CONTRACT_TEMPLATE_PREVIEW", collisionWinner.bizId()
        )).thenReturn(Optional.empty(), Optional.of(collisionWinner));
        AtomicInteger ids = new AtomicInteger(8012);
        when(jobService.submitOrGet(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> {
                    if (ids.get() == 8012) {
                        ids.incrementAndGet();
                        return collisionWinner;
                    }
                    SubmitAsyncJobCommand submitted = invocation.getArgument(0);
                    return AsyncJob.create(
                            submitted, (long) ids.getAndIncrement(), AsyncJobRequester.system(),
                            "trace-preview", FIXED_NOW
                    );
                });

        long jobId = asyncService(jobService, controlService, jobs, files).submit(
                context(), 3101L, 3201L, previewCommand(version, newLayout)).jobId();

        assertThat(jobId).isEqualTo(8013L);
        ArgumentCaptor<SubmitAsyncJobCommand> submitted = ArgumentCaptor.forClass(SubmitAsyncJobCommand.class);
        verify(jobService, org.mockito.Mockito.times(2)).submitOrGet(
                submitted.capture(), org.mockito.ArgumentMatchers.any());
        assertThat(submitted.getAllValues().get(1).idempotencyKey())
                .isEqualTo("ctpa-" + sha256(collisionWinner.bizId() + "\n8012"));
    }

    @Test
    void projectsPendingJobAfterRecheckingTrustedResourcePath() {
        AsyncJobService jobService = mock(AsyncJobService.class);
        AsyncJobControlService controlService = mock(AsyncJobControlService.class);
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        ContractFilePort files = mock(ContractFilePort.class);
        ContractTemplateVersion version = configuredVersion(3101L);
        AsyncJob pending = previewJob(8003L, AsyncJobStatus.PENDING, previewPayload(version));
        when(templates.findById(1L, 3101L)).thenReturn(Optional.of(template(3101L)));
        when(versions.findById(1L, 3201L)).thenReturn(Optional.of(version));
        when(jobs.findById(101L, 1L, 8003L)).thenReturn(Optional.of(pending));

        ContractTemplatePreviewJobView view = asyncService(jobService, controlService, jobs, files)
                .get(context(), 3101L, 3201L, 8003L);

        assertThat(view.jobId()).isEqualTo(8003L);
        assertThat(view.previewId()).isEqualTo(pending.idempotencyKey());
        assertThat(view.status()).isEqualTo(ContractTemplatePreviewJobView.Status.PENDING);
        assertThat(view.inputHash()).isEqualTo(pending.payload().get("inputHash"));
        assertThat(view.fileCode()).isNull();
    }

    @Test
    void projectsFreshSuccessAndReturnsServerOwnedSaveProofWithoutFileCode() {
        AsyncJobService jobService = mock(AsyncJobService.class);
        AsyncJobControlService controlService = mock(AsyncJobControlService.class);
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        ContractFilePort files = mock(ContractFilePort.class);
        ContractTemplateVersion version = configuredVersion(3101L);
        Map<String, Object> payload = previewPayload(version);
        String checksum = "e".repeat(64);
        Map<String, Object> result = Map.of(
                "previewId", "ctpa-" + "f".repeat(64),
                "fileCode", "FILE-PREVIEW",
                "pdfChecksum", checksum,
                "pageCount", 1,
                "pages", List.of(Map.of("pageNo", 1, "width", "595", "height", "842", "rotation", 0)),
                "keywordMatches", List.of(),
                "resolvedFields", List.of(),
                "inputHash", payload.get("inputHash")
        );
        AsyncJob succeeded = previewJob(
                8004L, AsyncJobStatus.SUCCEEDED, payload, result,
                FIXED_NOW.minusSeconds(60), "ctpa-" + "f".repeat(64)
        );
        Instant boundAt = FIXED_NOW.minusSeconds(30);
        when(templates.findById(1L, 3101L)).thenReturn(Optional.of(template(3101L)));
        when(versions.findById(1L, 3201L)).thenReturn(Optional.of(version));
        when(jobs.findById(101L, 1L, 8004L)).thenReturn(Optional.of(succeeded));
        when(jobs.findByIdempotencyKey(io.saasforge.security.ExecutionScope.APP, 101L, 1L, succeeded.idempotencyKey()))
                .thenReturn(Optional.of(succeeded));
        when(files.findAvailablePreviewFile(
                101L, 1L, succeeded.idempotencyKey(), "FILE-PREVIEW", FIXED_NOW.minusSeconds(86_400)
        )).thenReturn(Optional.of(new StoredContractFile(
                "FILE-PREVIEW", checksum, "application/pdf", boundAt
        )));
        ContractTemplatePreviewApplicationService asyncService = asyncService(
                jobService, controlService, jobs, files);

        ContractTemplatePreviewJobView view = asyncService.get(context(), 3101L, 3201L, 8004L);
        ContractTemplatePreviewApplicationService.SavePreviewProof proof =
                asyncService.requireAvailableForSave(
                        context(), 3101L, 3201L, version.rowVersionNo(), succeeded.idempotencyKey());

        assertThat(view.status()).isEqualTo(ContractTemplatePreviewJobView.Status.SUCCEEDED);
        assertThat(view.fileCode()).isEqualTo("FILE-PREVIEW");
        assertThat(view.expiresAt()).isEqualTo(FIXED_NOW.minusSeconds(60).plusSeconds(86_400));
        assertThat(proof.jobId()).isEqualTo(8004L);
        assertThat(proof.pdfChecksum()).isEqualTo(checksum);
        assertThat(proof.pages()).containsExactly(new ContractPdfDocument.Page(1, "595", "842", 0));
        assertThat(proof.expiresAt()).isEqualTo(view.expiresAt());
        assertThat(proof.toString()).doesNotContain("FILE-PREVIEW");
    }

    @Test
    void expiredSuccessUsesEarlierBindingTimeForExpiresAt() {
        AsyncJobService jobService = mock(AsyncJobService.class);
        AsyncJobControlService controlService = mock(AsyncJobControlService.class);
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        ContractFilePort files = mock(ContractFilePort.class);
        ContractTemplateVersion version = configuredVersion(3101L);
        Map<String, Object> payload = previewPayload(version);
        String previewId = "ctpa-" + "4".repeat(64);
        String checksum = "5".repeat(64);
        Instant finishedAt = FIXED_NOW.minusSeconds(60);
        Instant boundAt = FIXED_NOW.minusSeconds(86_400);
        AsyncJob succeeded = previewJob(
                8005L,
                AsyncJobStatus.SUCCEEDED,
                payload,
                successfulResult(payload, previewId, checksum),
                finishedAt,
                previewId
        );
        stubTrustedResources(version);
        when(jobs.findById(101L, 1L, 8005L)).thenReturn(Optional.of(succeeded));
        when(files.findAvailablePreviewFile(
                101L, 1L, previewId, "FILE-PREVIEW", Instant.MIN
        )).thenReturn(Optional.of(new StoredContractFile(
                "FILE-PREVIEW", checksum, "application/pdf", boundAt
        )));

        ContractTemplatePreviewJobView view = asyncService(jobService, controlService, jobs, files)
                .get(context(), 3101L, 3201L, 8005L);

        assertThat(view.status()).isEqualTo(ContractTemplatePreviewJobView.Status.EXPIRED);
        assertThat(view.expiresAt()).isEqualTo(boundAt.plusSeconds(86_400));
    }

    @Test
    void successAtExactTwentyFourHourBoundaryIsExpiredAndSubmitCreatesNextAttempt() {
        assertExpiredSuccessCreatesNextAttempt(FIXED_NOW.minusSeconds(86_400), 8014L, 8015L);
    }

    @Test
    void freshSuccessWithMissingFileIsExpiredAndSubmitCreatesNextAttempt() {
        assertExpiredSuccessCreatesNextAttempt(FIXED_NOW.minusSeconds(60), 8016L, 8017L);
    }

    @ParameterizedTest
    @EnumSource(value = AsyncJobStatus.class, names = {"RUNNING", "WAITING_RETRY"})
    void reusesActiveAttemptAndProjectsItAsRunning(AsyncJobStatus status) {
        AsyncJobService jobService = mock(AsyncJobService.class);
        AsyncJobControlService controlService = mock(AsyncJobControlService.class);
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        ContractFilePort files = mock(ContractFilePort.class);
        ContractTemplateVersion version = configuredVersion(3101L);
        AsyncJob active = previewJob(8100L + status.ordinal(), status, previewPayload(version));
        stubTrustedResources(version);
        when(jobs.findLatestByBusinessReference(
                101L, 1L, "contract_template_preview", "CONTRACT_TEMPLATE_PREVIEW", active.bizId()
        )).thenReturn(Optional.of(active));
        when(jobs.findById(101L, 1L, active.jobId())).thenReturn(Optional.of(active));
        ContractTemplatePreviewApplicationService asyncService = asyncService(
                jobService, controlService, jobs, files);

        assertThat(asyncService.submit(context(), 3101L, 3201L, previewCommand(version)).jobId())
                .isEqualTo(active.jobId());
        assertThat(asyncService.get(context(), 3101L, 3201L, active.jobId()).status())
                .isEqualTo(ContractTemplatePreviewJobView.Status.RUNNING);

        verify(jobService, never()).submitOrGet(any(), any());
        verify(controlService, never()).retry(any(), any(), any());
    }

    @Test
    void timeoutProjectsSafeCodeAndRetriesTheSameJob() {
        AsyncJobService jobService = mock(AsyncJobService.class);
        AsyncJobControlService controlService = mock(AsyncJobControlService.class);
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        ContractFilePort files = mock(ContractFilePort.class);
        ContractTemplateVersion version = configuredVersion(3101L);
        Map<String, Object> payload = previewPayload(version);
        AsyncJob timeout = previewJob(8201L, AsyncJobStatus.TIMEOUT, payload);
        AsyncJob retried = previewJob(8201L, AsyncJobStatus.PENDING, payload);
        stubTrustedResources(version);
        when(jobs.findById(101L, 1L, 8201L)).thenReturn(Optional.of(timeout));
        when(jobs.findLatestByBusinessReference(
                101L, 1L, "contract_template_preview", "CONTRACT_TEMPLATE_PREVIEW", timeout.bizId()
        )).thenReturn(Optional.of(timeout));
        when(controlService.retry(101L, 1L, 8201L)).thenReturn(retried);
        ContractTemplatePreviewApplicationService asyncService = asyncService(
                jobService, controlService, jobs, files);

        ContractTemplatePreviewJobView view = asyncService.get(context(), 3101L, 3201L, 8201L);
        assertThat(view.status()).isEqualTo(ContractTemplatePreviewJobView.Status.FAILED);
        assertThat(view.errorCode()).isEqualTo("CONTRACT_PDF_CONVERSION_TIMEOUT");
        assertThat(asyncService.submit(context(), 3101L, 3201L, previewCommand(version)).jobId())
                .isEqualTo(8201L);

        verify(controlService).retry(101L, 1L, 8201L);
        verify(jobService, never()).submitOrGet(any(), any());
    }

    @Test
    void cancelledProjectsFailedAndCreatesANewAttempt() {
        AsyncJobService jobService = mock(AsyncJobService.class);
        AsyncJobControlService controlService = mock(AsyncJobControlService.class);
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        ContractFilePort files = mock(ContractFilePort.class);
        ContractTemplateVersion version = configuredVersion(3101L);
        AsyncJob cancelled = previewJob(8301L, AsyncJobStatus.CANCELLED, previewPayload(version));
        stubTrustedResources(version);
        when(jobs.findById(101L, 1L, 8301L)).thenReturn(Optional.of(cancelled));
        when(jobs.findLatestByBusinessReference(
                101L, 1L, "contract_template_preview", "CONTRACT_TEMPLATE_PREVIEW", cancelled.bizId()
        )).thenReturn(Optional.of(cancelled));
        when(jobService.submitOrGet(any(), any())).thenAnswer(invocation -> AsyncJob.create(
                invocation.getArgument(0), 8302L, AsyncJobRequester.system(), "trace-preview", FIXED_NOW));
        ContractTemplatePreviewApplicationService asyncService = asyncService(
                jobService, controlService, jobs, files);

        ContractTemplatePreviewJobView view = asyncService.get(context(), 3101L, 3201L, 8301L);
        assertThat(view.status()).isEqualTo(ContractTemplatePreviewJobView.Status.FAILED);
        assertThat(view.errorCode()).isEqualTo("CONTRACT_PDF_CONVERSION_FAILED");
        assertThat(asyncService.submit(context(), 3101L, 3201L, previewCommand(version)).jobId())
                .isEqualTo(8302L);

        verify(controlService, never()).retry(any(), any(), any());
    }

    @ParameterizedTest
    @EnumSource(value = AsyncJobStatus.class, names = {"WAITING_INPUT", "WAITING_CALLBACK"})
    void invalidWaitingStateProjectsStaleAndSelfHealsWithNextAttempt(AsyncJobStatus status) {
        AsyncJobService jobService = mock(AsyncJobService.class);
        AsyncJobControlService controlService = mock(AsyncJobControlService.class);
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        ContractFilePort files = mock(ContractFilePort.class);
        ContractTemplateVersion version = configuredVersion(3101L);
        long oldJobId = 8400L + status.ordinal();
        AsyncJob waiting = previewJob(oldJobId, status, previewPayload(version));
        stubTrustedResources(version);
        when(jobs.findById(101L, 1L, oldJobId)).thenReturn(Optional.of(waiting));
        when(jobs.findLatestByBusinessReference(
                101L, 1L, "contract_template_preview", "CONTRACT_TEMPLATE_PREVIEW", waiting.bizId()
        )).thenReturn(Optional.of(waiting));
        when(jobService.submitOrGet(any(), any())).thenAnswer(invocation -> AsyncJob.create(
                invocation.getArgument(0), oldJobId + 100, AsyncJobRequester.system(),
                "trace-preview", FIXED_NOW));
        ContractTemplatePreviewApplicationService asyncService = asyncService(
                jobService, controlService, jobs, files);

        ContractTemplatePreviewJobView view = asyncService.get(context(), 3101L, 3201L, oldJobId);
        assertThat(view.status()).isEqualTo(ContractTemplatePreviewJobView.Status.FAILED);
        assertThat(view.errorCode()).isEqualTo("CONTRACT_TEMPLATE_PREVIEW_STALE");
        assertThat(asyncService.submit(context(), 3101L, 3201L, previewCommand(version)).jobId())
                .isEqualTo(oldJobId + 100);
    }

    @Test
    void failedJobNeverProjectsUnknownLastError() {
        AsyncJobService jobService = mock(AsyncJobService.class);
        AsyncJobControlService controlService = mock(AsyncJobControlService.class);
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        ContractFilePort files = mock(ContractFilePort.class);
        ContractTemplateVersion version = configuredVersion(3101L);
        AsyncJob failed = previewJob(
                8501L, AsyncJobStatus.FAILED, previewPayload(version),
                "contract_template_preview", "CONTRACT_TEMPLATE_PREVIEW", "provider-secret-detail");
        stubTrustedResources(version);
        when(jobs.findById(101L, 1L, 8501L)).thenReturn(Optional.of(failed));

        ContractTemplatePreviewJobView view = asyncService(jobService, controlService, jobs, files)
                .get(context(), 3101L, 3201L, 8501L);

        assertThat(view.errorCode()).isEqualTo("CONTRACT_PDF_CONVERSION_FAILED");
        assertThat(view.toString()).doesNotContain("provider-secret-detail");
    }

    @Test
    void getRejectsCrossScopeWrongPathIdentityAndExtraPayloadKeys() {
        AsyncJobService jobService = mock(AsyncJobService.class);
        AsyncJobControlService controlService = mock(AsyncJobControlService.class);
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        ContractFilePort files = mock(ContractFilePort.class);
        ContractTemplateVersion version = configuredVersion(3101L);
        Map<String, Object> payload = previewPayload(version);
        AsyncJob valid = previewJob(8601L, AsyncJobStatus.PENDING, payload);
        stubTrustedResources(version);
        ContractTemplatePreviewApplicationService asyncService = asyncService(
                jobService, controlService, jobs, files);

        assertStale(() -> asyncService.get(context(102L, 1L), 3101L, 3201L, 8601L));
        assertStale(() -> asyncService.get(context(101L, 2L), 3101L, 3201L, 8601L));

        when(jobs.findById(101L, 1L, 8601L)).thenReturn(Optional.of(valid));
        assertStale(() -> asyncService.get(context(), 3102L, 3201L, 8601L));
        assertStale(() -> asyncService.get(context(), 3101L, 3202L, 8601L));

        AsyncJob wrongJobType = previewJob(
                8601L, AsyncJobStatus.PENDING, payload,
                "other_job", "CONTRACT_TEMPLATE_PREVIEW", null);
        when(jobs.findById(101L, 1L, 8601L)).thenReturn(Optional.of(wrongJobType));
        assertStale(() -> asyncService.get(context(), 3101L, 3201L, 8601L));

        AsyncJob wrongBizType = previewJob(
                8601L, AsyncJobStatus.PENDING, payload,
                "contract_template_preview", "OTHER_BIZ", null);
        when(jobs.findById(101L, 1L, 8601L)).thenReturn(Optional.of(wrongBizType));
        assertStale(() -> asyncService.get(context(), 3101L, 3201L, 8601L));

        Map<String, Object> extraPayload = new LinkedHashMap<>(payload);
        extraPayload.put("providerFileId", "must-not-be-accepted");
        AsyncJob extraKey = previewJob(8601L, AsyncJobStatus.PENDING, Map.copyOf(extraPayload));
        when(jobs.findById(101L, 1L, 8601L)).thenReturn(Optional.of(extraKey));
        assertStale(() -> asyncService.get(context(), 3101L, 3201L, 8601L));
    }

    @Test
    void malformedSuccessfulResultDecimalMapsToStale() {
        AsyncJobService jobService = mock(AsyncJobService.class);
        AsyncJobControlService controlService = mock(AsyncJobControlService.class);
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        ContractFilePort files = mock(ContractFilePort.class);
        ContractTemplateVersion version = configuredVersion(3101L);
        Map<String, Object> payload = previewPayload(version);
        String previewId = "ctpa-" + "6".repeat(64);
        Map<String, Object> result = new LinkedHashMap<>(successfulResult(
                payload, previewId, "7".repeat(64)));
        result.put("pages", List.of(Map.of(
                "pageNo", 1,
                "width", "1e2147483648",
                "height", "842",
                "rotation", 0
        )));
        AsyncJob succeeded = previewJob(
                8651L, AsyncJobStatus.SUCCEEDED, payload, Map.copyOf(result),
                FIXED_NOW.minusSeconds(60), previewId);
        stubTrustedResources(version);
        when(jobs.findById(101L, 1L, 8651L)).thenReturn(Optional.of(succeeded));

        assertStale(() -> asyncService(jobService, controlService, jobs, files)
                .get(context(), 3101L, 3201L, 8651L));
    }

    @Test
    void submitSelfHealsStrictlyMalformedSuccessfulResultWithNextAttempt() {
        AsyncJobService jobService = mock(AsyncJobService.class);
        AsyncJobControlService controlService = mock(AsyncJobControlService.class);
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        ContractFilePort files = mock(ContractFilePort.class);
        ContractTemplateVersion version = configuredVersion(3101L);
        Map<String, Object> payload = previewPayload(version);
        String previewId = "ctpa-" + "6".repeat(64);
        Map<String, Object> corruptResult = new LinkedHashMap<>(successfulResult(
                payload, previewId, "7".repeat(64)));
        corruptResult.put("providerReference", "must-not-be-accepted");
        AsyncJob succeeded = previewJob(
                8652L,
                AsyncJobStatus.SUCCEEDED,
                payload,
                Map.copyOf(corruptResult),
                FIXED_NOW.minusSeconds(60),
                previewId
        );
        stubTrustedResources(version);
        when(jobs.findLatestByBusinessReference(
                101L, 1L, "contract_template_preview", "CONTRACT_TEMPLATE_PREVIEW", succeeded.bizId()
        )).thenReturn(Optional.of(succeeded));
        when(jobService.submitOrGet(any(), any())).thenAnswer(invocation -> AsyncJob.create(
                invocation.getArgument(0), 8653L, AsyncJobRequester.system(),
                "trace-preview", FIXED_NOW));

        ContractTemplatePreviewApplicationService.PreviewJobReference reference = asyncService(
                jobService, controlService, jobs, files
        ).submit(context(), 3101L, 3201L, previewCommand(version));

        assertThat(reference.jobId()).isEqualTo(8653L);
        ArgumentCaptor<SubmitAsyncJobCommand> submitted = ArgumentCaptor.forClass(SubmitAsyncJobCommand.class);
        verify(jobService).submitOrGet(submitted.capture(), any());
        assertThat(submitted.getValue().idempotencyKey())
                .isEqualTo("ctpa-" + sha256(succeeded.bizId() + "\n8652"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void layoutCollisionRejectsIntegerMinDecimalScaleAsStale() {
        AsyncJobService jobService = mock(AsyncJobService.class);
        AsyncJobControlService controlService = mock(AsyncJobControlService.class);
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        ContractFilePort files = mock(ContractFilePort.class);
        ContractTemplateVersion version = configuredVersion(3101L);
        List<ContractSignFieldDefinition> expectedLayout = List.of(coordinateField("10"));
        Map<String, Object> persisted = new LinkedHashMap<>(previewPayload(version, expectedLayout));
        List<Map<String, Object>> rawFields = (List<Map<String, Object>>) persisted.get("signFields");
        Map<String, Object> maliciousField = new LinkedHashMap<>(rawFields.getFirst());
        maliciousField.put("x", "1e2147483648");
        persisted.put("signFields", List.of(java.util.Collections.unmodifiableMap(maliciousField)));
        AsyncJob malicious = previewJob(8661L, AsyncJobStatus.PENDING, Map.copyOf(persisted));
        stubTrustedResources(version);
        when(jobs.findLatestByBusinessReference(
                101L, 1L, "contract_template_preview", "CONTRACT_TEMPLATE_PREVIEW", malicious.bizId()
        )).thenReturn(Optional.of(malicious));

        assertStale(() -> asyncService(jobService, controlService, jobs, files).submit(
                context(), 3101L, 3201L, previewCommand(version, expectedLayout)));
    }

    @Test
    void concurrentIdenticalSubmissionsConvergeOnOneJob() throws Exception {
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        AsyncJobControlService controlService = mock(AsyncJobControlService.class);
        ContractFilePort files = mock(ContractFilePort.class);
        ContractTemplateVersion version = configuredVersion(3101L);
        stubTrustedResources(version);
        when(jobs.findLatestByBusinessReference(
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString()
        )).thenReturn(Optional.empty());
        CyclicBarrier firstLookupBarrier = new CyclicBarrier(2);
        AtomicInteger idempotencyLookups = new AtomicInteger();
        AtomicReference<AsyncJob> winner = new AtomicReference<>();
        AtomicInteger insertAttempts = new AtomicInteger();
        when(jobs.findByIdempotencyKey(org.mockito.ArgumentMatchers.eq(io.saasforge.security.ExecutionScope.APP), org.mockito.ArgumentMatchers.eq(101L), org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.anyString())).thenAnswer(invocation -> {
            if (idempotencyLookups.incrementAndGet() <= 2) {
                firstLookupBarrier.await(5, TimeUnit.SECONDS);
                return Optional.empty();
            }
            return Optional.ofNullable(winner.get());
        });
        doAnswer(invocation -> {
            AsyncJob candidate = invocation.getArgument(0);
            insertAttempts.incrementAndGet();
            if (!winner.compareAndSet(null, candidate)) {
                throw new DuplicateKeyException("controlled concurrent insert");
            }
            return null;
        }).when(jobs).insert(any(AsyncJob.class));
        AtomicLong nextJobId = new AtomicLong(8701L);
        AsyncJobService realJobService = new AsyncJobService(
                jobs, nextJobId::getAndIncrement, Clock.fixed(FIXED_NOW, ZoneOffset.UTC), io.saasforge.asynctask.port.AsyncJobTrigger.scheduled());
        ContractTemplatePreviewApplicationService asyncService = asyncService(
                realJobService, controlService, jobs, files);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<Long> first = executor.submit(() -> asyncService.submit(
                    context(), 3101L, 3201L, previewCommand(version)).jobId());
            Future<Long> second = executor.submit(() -> asyncService.submit(
                    context(), 3101L, 3201L, previewCommand(version)).jobId());

            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsOnly(winner.get().jobId());
        }
        assertThat(insertAttempts).hasValue(2);
        assertThat(winner.get()).isNotNull();
    }

    private static final Instant FIXED_NOW = Instant.parse("2026-08-11T08:00:00Z");

    private final ContractTemplateRepository templates = mock(ContractTemplateRepository.class);
    private final ContractTemplateVersionRepository versions = mock(ContractTemplateVersionRepository.class);
    private final ContractDocumentRenderPort renderer = mock(ContractDocumentRenderPort.class);
    private final ContractTemplatePreviewApplicationService service =
            new ContractTemplatePreviewApplicationService(templates, versions, renderer);

    private ContractTemplatePreviewApplicationService asyncService(
            AsyncJobService jobService,
            AsyncJobControlService controlService,
            AsyncJobRepository jobs,
            ContractFilePort files
    ) {
        return new ContractTemplatePreviewApplicationService(
                templates, versions, renderer, jobService, controlService, jobs, files,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC), new tools.jackson.databind.json.JsonMapper()
        );
    }

    private static CreateContractTemplatePreviewJobCommand previewCommand(ContractTemplateVersion version) {
        return previewCommand(version, List.of());
    }

    private static CreateContractTemplatePreviewJobCommand previewCommand(
            ContractTemplateVersion version,
            List<ContractSignFieldDefinition> fields
    ) {
        return new CreateContractTemplatePreviewJobCommand(
                version.rowVersionNo(), 4101L, 7101L, 4201L,
                Map.of("contractNo", "C-UNSAVED"), fields
        );
    }

    private static Map<String, Object> previewPayload(ContractTemplateVersion version) {
        return previewPayload(version, List.of());
    }

    private static Map<String, Object> previewPayload(
            ContractTemplateVersion version,
            List<ContractSignFieldDefinition> fields
    ) {
        String inputHash = ContractTemplatePreviewDigest.calculate(
                1L, 3101L, 3201L, 4101L, 7101L, 4201L,
                Map.of("contractNo", "C-UNSAVED"), fields
        );
        return new ContractTemplatePreviewJobPayload(
                "3101", "3201", version.rowVersionNo(), "4101", "7101", "4201",
                Map.of("contractNo", "C-UNSAVED"), fields, inputHash
        ).toAsyncPayload(new tools.jackson.databind.json.JsonMapper());
    }

    private static ContractSignFieldDefinition coordinateField(String x) {
        return new ContractSignFieldDefinition(
                "companySeal", "our-company", Map.of(EsignSignerType.ORGANIZATION, EsignSignAction.ORG_SEAL),
                EsignSignFieldPositionType.COORDINATE, 1, x, "30", "80", "40",
                null, null, null, "COMPANY_SEAL", null, CoordinateOrigin.PDF_BOTTOM_LEFT
        );
    }

    private static AsyncJob previewJob(
            Long jobId,
            AsyncJobStatus status,
            Map<String, Object> payload
    ) {
        return previewJob(
                jobId,
                status,
                payload,
                "contract_template_preview",
                "CONTRACT_TEMPLATE_PREVIEW",
                status == AsyncJobStatus.FAILED ? "CONTRACT_PDF_CONVERSION_FAILED" : null
        );
    }

    private static AsyncJob previewJob(
            Long jobId,
            AsyncJobStatus status,
            Map<String, Object> payload,
            String jobType,
            String bizType,
            String lastError
    ) {
        String reuseKey = "ctpr-" + sha256("101\n1\n3201\n" + payload.get("inputHash"));
        String attemptKey = "ctpa-" + sha256(reuseKey + "\ninitial");
        boolean unfinished = status == AsyncJobStatus.PENDING
                || status == AsyncJobStatus.RUNNING
                || status == AsyncJobStatus.WAITING_RETRY
                || status == AsyncJobStatus.WAITING_INPUT
                || status == AsyncJobStatus.WAITING_CALLBACK;
        return AsyncJob.rehydrate(
                101L, 1L, jobId, new AsyncJobRequester(PrincipalType.SYS_USER, 1001L),
                jobType, bizType, reuseKey,
                payload, 3, attemptKey, AsyncJobTriggerMode.SCHEDULED, 0, null,
                "trace-preview", FIXED_NOW.minusSeconds(60), List.of(), status, 0, 0, "",
                Map.of(), lastError,
                FIXED_NOW.minusSeconds(60), null,
                unfinished ? null : FIXED_NOW.minusSeconds(1),
                FIXED_NOW.minusSeconds(1), 0
        );
    }

    private void stubTrustedResources(ContractTemplateVersion version) {
        when(templates.findById(1L, 3101L)).thenReturn(Optional.of(template(3101L)));
        when(versions.findById(1L, 3201L)).thenReturn(Optional.of(version));
    }

    private static void assertStale(org.assertj.core.api.ThrowableAssert.ThrowingCallable invocation) {
        assertThatThrownBy(invocation)
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_PREVIEW_STALE");
    }

    private void assertExpiredSuccessCreatesNextAttempt(
            Instant finishedAt,
            Long oldJobId,
            Long newJobId
    ) {
        AsyncJobService jobService = mock(AsyncJobService.class);
        AsyncJobControlService controlService = mock(AsyncJobControlService.class);
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        ContractFilePort files = mock(ContractFilePort.class);
        ContractTemplateVersion version = configuredVersion(3101L);
        Map<String, Object> payload = previewPayload(version);
        String previewId = "ctpa-" + (oldJobId.equals(8014L) ? "8" : "9").repeat(64);
        Map<String, Object> result = successfulResult(payload, previewId, "7".repeat(64));
        AsyncJob succeeded = previewJob(
                oldJobId, AsyncJobStatus.SUCCEEDED, payload, result, finishedAt, previewId);
        when(templates.findById(1L, 3101L)).thenReturn(Optional.of(template(3101L)));
        when(versions.findById(1L, 3201L)).thenReturn(Optional.of(version));
        when(jobs.findById(101L, 1L, oldJobId)).thenReturn(Optional.of(succeeded));
        when(jobs.findLatestByBusinessReference(
                101L, 1L, "contract_template_preview", "CONTRACT_TEMPLATE_PREVIEW", succeeded.bizId()
        )).thenReturn(Optional.of(succeeded));
        when(jobService.submitOrGet(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> AsyncJob.create(
                        invocation.getArgument(0), newJobId, AsyncJobRequester.system(),
                        "trace-preview", FIXED_NOW));
        ContractTemplatePreviewApplicationService asyncService = asyncService(
                jobService, controlService, jobs, files);

        assertThat(asyncService.get(context(), 3101L, 3201L, oldJobId).status())
                .isEqualTo(ContractTemplatePreviewJobView.Status.EXPIRED);
        assertThat(asyncService.submit(context(), 3101L, 3201L, previewCommand(version)).jobId())
                .isEqualTo(newJobId);
    }

    private static Map<String, Object> successfulResult(
            Map<String, Object> payload,
            String previewId,
            String checksum
    ) {
        return Map.of(
                "previewId", previewId,
                "fileCode", "FILE-PREVIEW",
                "pdfChecksum", checksum,
                "pageCount", 1,
                "pages", List.of(Map.of("pageNo", 1, "width", "595", "height", "842", "rotation", 0)),
                "keywordMatches", List.of(),
                "resolvedFields", List.of(),
                "inputHash", payload.get("inputHash")
        );
    }

    private static AsyncJob previewJob(
            Long jobId,
            AsyncJobStatus status,
            Map<String, Object> payload,
            Map<String, Object> result,
            Instant finishedAt,
            String attemptKey
    ) {
        String reuseKey = "ctpr-" + sha256("101\n1\n3201\n" + payload.get("inputHash"));
        return AsyncJob.rehydrate(
                101L, 1L, jobId, new AsyncJobRequester(PrincipalType.SYS_USER, 1001L),
                "contract_template_preview", "CONTRACT_TEMPLATE_PREVIEW", reuseKey,
                payload, 3, attemptKey, AsyncJobTriggerMode.SCHEDULED, 0, null,
                "trace-preview", FIXED_NOW.minusSeconds(120), List.of(), status, 1, 100, "",
                result, null, FIXED_NOW.minusSeconds(120), FIXED_NOW.minusSeconds(100),
                finishedAt, finishedAt, 1
        );
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static ContractTemplate template(Long id) {
        Instant now = Instant.parse("2026-08-09T09:00:00Z");
        return new ContractTemplate(
                id, 1L, "SERVICE_AGREEMENT", "服务协议", "SERVICE_REQUEST",
                ContractTemplateStatus.ACTIVE, 3201L, null, 1001L, 1001L, now, now, 1
        );
    }

    private static ContractTemplateVersion configuredVersion(Long templateId) {
        Instant now = Instant.parse("2026-08-09T09:00:00Z");
        return ContractTemplateVersion.draft(
                3201L, 1L, templateId, 1, "v1", 4101L, 7101L, 4201L, 1001L, now
        ).saveConfiguration(
                4101L, 7101L, 4201L, Map.of("type", "object"), List.of(), List.of(),
                Map.of("contractNo", "C-001"),
                new ContractTemplateSigningPolicy(
                        3301L, 1L, 3201L, EsignSignMode.SEQUENTIAL, 7, false, now, now, 0
                ),
                SigningOptions.empty(), null, 1001L, now
        );
    }

    private static SecurityContext context() {
        return context(101L, 1L);
    }

    private static SecurityContext context(Long tenantId, Long appId) {
        return new SecurityContext(
                new TenantContext(tenantId, "tenant-" + tenantId, "ADMIN", "Tenant " + tenantId, 0),
                new AppContext(appId, "app-" + appId, "App " + appId, 0),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "admin", "INTERNAL"),
                Set.of("CONTRACT_ADMIN"),
                Set.of("contract:template:manage"),
                List.of(),
                "trace-contract-template-preview"
        );
    }
}
