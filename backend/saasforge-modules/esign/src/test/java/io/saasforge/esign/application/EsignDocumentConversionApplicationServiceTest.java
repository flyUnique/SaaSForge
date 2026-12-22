package io.saasforge.esign.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobStepStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.esign.application.command.ConvertEsignDocumentCommand;
import io.saasforge.esign.application.command.EsignKeywordQuery;
import io.saasforge.esign.port.EsignDocumentProviderPort;
import io.saasforge.esign.port.EsignDocumentProviderPort.DownloadedProviderDocument;
import io.saasforge.esign.port.EsignDocumentProviderPort.ProviderDocumentReference;
import io.saasforge.esign.port.EsignDocumentProviderPort.ProviderDocumentState;
import io.saasforge.esign.port.EsignDocumentProviderPort.ProviderDocumentUpload;
import io.saasforge.esign.port.EsignDocumentProviderPort.ProviderKeywordPosition;
import io.saasforge.esign.port.EsignDocumentProviderPort.Status;
import io.saasforge.pdf.adapter.pdf.PdfBoxDocumentInspectionAdapter;
import io.saasforge.pdf.port.PdfDocumentInspectionPort;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EsignDocumentConversionApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-10T00:00:00Z");
    private static final Long TENANT_ID = 11L;
    private static final Long APP_ID = 22L;
    private static final Long JOB_ID = 33L;
    private static final String PROVIDER_FILE_ID = "provider-secret-42";
    private static final URI DOWNLOAD_URI = URI.create("https://provider.example/private/download-token");
    private static final byte[] PDF = "%PDF-converted".getBytes(java.nio.charset.StandardCharsets.UTF_8);

    @Test
    void convertsDocxByCheckpointingUploadPollingDownloadingAndResolvingAllMatches() {
        AtomicReference<AsyncJob> stored = new AtomicReference<>(snapshot(runningJob(List.of())));
        AsyncJobRepository repository = atomicRepository(stored);
        AsyncJobProgressService progressService = new AsyncJobProgressService(
                repository, Clock.fixed(NOW, ZoneOffset.UTC));
        EsignDocumentProviderPort provider = mock(EsignDocumentProviderPort.class);
        when(provider.upload(any())).thenReturn(new ProviderDocumentReference(PROVIDER_FILE_ID));
        when(provider.queryStatus(TENANT_ID, new ProviderDocumentReference(PROVIDER_FILE_ID), true))
                .thenReturn(new ProviderDocumentState(Status.PROCESSING, null, null))
                .thenReturn(new ProviderDocumentState(Status.COMPLETE, DOWNLOAD_URI, 2));
        when(provider.download(TENANT_ID, new ProviderDocumentReference(PROVIDER_FILE_ID), DOWNLOAD_URI))
                .thenReturn(new DownloadedProviderDocument("application/pdf", PDF));
        when(provider.resolveKeywordPositions(any(), any(), any())).thenReturn(List.of(
                new ProviderKeywordPosition("signature", 1, new BigDecimal("10.50"), new BigDecimal("20.25")),
                new ProviderKeywordPosition("signature", 2, new BigDecimal("30.00"), new BigDecimal("40.00"))
        ));
        EsignDocumentConversionApplicationService service = service(
                repository, progressService, provider, 3,
                pdf -> new PdfDocumentInspectionPort.PdfDocumentMetadata(2, List.of()));

        ConvertedEsignDocument result = service.convert(docxCommand());

        ArgumentCaptor<ProviderDocumentUpload> upload = ArgumentCaptor.forClass(ProviderDocumentUpload.class);
        verify(provider).upload(upload.capture());
        assertThat(upload.getValue().convertToPdf()).isTrue();
        assertThat(upload.getValue().content()).containsExactly(1, 2, 3);
        assertThat(stored.get().steps()).singleElement().satisfies(step -> {
            assertThat(step.stepName()).isEqualTo("esign-document-upload");
            assertThat(step.status()).isEqualTo(AsyncJobStepStatus.SUCCEEDED);
            assertThat(step.resultPayload()).containsExactly(Map.entry("providerFileId", PROVIDER_FILE_ID));
        });
        verify(provider, times(2)).queryStatus(TENANT_ID, new ProviderDocumentReference(PROVIDER_FILE_ID), true);
        assertThat(result.filename()).isEqualTo("contract.pdf");
        assertThat(result.contentType()).isEqualTo("application/pdf");
        assertThat(result.pdfContent()).containsExactly(PDF);
        assertThat(result.pdfChecksum())
                .isEqualTo("ee0f7844595699f88e55d9673e53515cb9e19bb847e2de97b5bc08da00540ebb")
                .hasSize(64)
                .matches("[0-9a-f]{64}");
        assertThat(result.keywordMatches()).containsExactly(
                new ConvertedEsignDocument.KeywordMatch("signature", 1, 1, "10.5", "20.25"),
                new ConvertedEsignDocument.KeywordMatch("signature", 2, 2, "30", "40")
        );
        assertThat(result.toString()).doesNotContain(PROVIDER_FILE_ID, DOWNLOAD_URI.toString());
    }

    @Test
    void conversionObserverRecordsDocumentAndKeywordPhasesWithBoundedOutcomes() {
        AtomicReference<AsyncJob> stored = new AtomicReference<>(snapshot(runningJob(List.of())));
        AsyncJobRepository repository = atomicRepository(stored);
        AsyncJobProgressService progressService = new AsyncJobProgressService(
                repository, Clock.fixed(NOW, ZoneOffset.UTC));
        EsignDocumentProviderPort provider = mock(EsignDocumentProviderPort.class);
        when(provider.upload(any())).thenReturn(new ProviderDocumentReference(PROVIDER_FILE_ID));
        when(provider.queryStatus(TENANT_ID, new ProviderDocumentReference(PROVIDER_FILE_ID), true))
                .thenReturn(new ProviderDocumentState(Status.COMPLETE, DOWNLOAD_URI, 1));
        when(provider.download(TENANT_ID, new ProviderDocumentReference(PROVIDER_FILE_ID), DOWNLOAD_URI))
                .thenReturn(new DownloadedProviderDocument("application/pdf", PDF));
        when(provider.resolveKeywordPositions(any(), any(), any())).thenReturn(List.of());
        EsignDocumentConversionApplicationService service = service(repository, progressService, provider, 1);
        List<ObservedPhase> observed = new ArrayList<>();

        service.convert(docxCommand(), (phase, outcome, duration) ->
                observed.add(new ObservedPhase(phase, outcome, duration)));

        assertThat(observed)
                .extracting(ObservedPhase::phase, ObservedPhase::outcome)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(
                                EsignDocumentConversionApplicationService.Phase.DOCUMENT_CONVERSION,
                                EsignDocumentConversionApplicationService.Outcome.SUCCESS),
                        org.assertj.core.groups.Tuple.tuple(
                                EsignDocumentConversionApplicationService.Phase.KEYWORD_QUERY,
                                EsignDocumentConversionApplicationService.Outcome.SUCCESS)
                );
        assertThat(observed).allSatisfy(phase -> assertThat(phase.duration().isNegative()).isFalse());
    }

    @Test
    void pdfUploadDisablesProviderConversionAndPublicDtosAreDefensiveCopies() {
        byte[] source = {1, 2, 3};
        ConvertEsignDocumentCommand command = new ConvertEsignDocumentCommand(
                TENANT_ID, APP_ID, JOB_ID, "contract.pdf", "application/pdf", source,
                List.of(new EsignKeywordQuery("signature", "Sign Here"))
        );
        source[0] = 99;
        assertThat(command.content()).containsExactly(1, 2, 3);
        byte[] returned = command.content();
        returned[0] = 88;
        assertThat(command.content()).containsExactly(1, 2, 3);

        ConvertedEsignDocument result = new ConvertedEsignDocument(
                "contract.pdf", "application/pdf", PDF, 1,
                "ee0f7844595699f88e55d9673e53515cb9e19bb847e2de97b5bc08da00540ebb", List.of()
        );
        byte[] exposed = result.pdfContent();
        exposed[0] = 0;
        assertThat(result.pdfContent()).containsExactly(PDF);
        assertThat(result.getClass().getRecordComponents())
                .extracting(java.lang.reflect.RecordComponent::getName)
                .doesNotContain("providerFileId", "downloadUri", "downloadUrl");
    }

    @Test
    void parameterizedPdfMediaTypeDisablesProviderConversion() {
        AtomicReference<AsyncJob> stored = new AtomicReference<>(snapshot(runningJob(List.of())));
        AsyncJobRepository repository = atomicRepository(stored);
        EsignDocumentProviderPort provider = mock(EsignDocumentProviderPort.class);
        ProviderDocumentReference reference = new ProviderDocumentReference(PROVIDER_FILE_ID);
        when(provider.upload(any())).thenReturn(reference);
        when(provider.queryStatus(TENANT_ID, reference, false))
                .thenReturn(new ProviderDocumentState(Status.COMPLETE, DOWNLOAD_URI, 1));
        when(provider.download(TENANT_ID, reference, DOWNLOAD_URI))
                .thenReturn(new DownloadedProviderDocument("application/pdf", PDF));
        when(provider.resolveKeywordPositions(any(), any(), any())).thenReturn(List.of());
        ConvertEsignDocumentCommand command = new ConvertEsignDocumentCommand(
                TENANT_ID, APP_ID, JOB_ID, "contract.pdf", "Application/PDF; charset=binary",
                new byte[] {1, 2, 3}, List.of());

        service(repository, new AsyncJobProgressService(repository, Clock.fixed(NOW, ZoneOffset.UTC)),
                provider, 1).convert(command);

        ArgumentCaptor<ProviderDocumentUpload> upload = ArgumentCaptor.forClass(ProviderDocumentUpload.class);
        verify(provider).upload(upload.capture());
        assertThat(upload.getValue().convertToPdf()).isFalse();
    }

    @Test
    void convertedDocumentRejectsMalformedOrMismatchedChecksum() {
        assertThatThrownBy(() -> new ConvertedEsignDocument(
                "contract.pdf", "application/pdf", PDF, 1, "sha256:test", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ConvertedEsignDocument(
                "contract.pdf", "application/pdf", PDF, 1,
                "0000000000000000000000000000000000000000000000000000000000000000", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsDuplicateKeywordFieldKeysBeforeProviderAccess() {
        assertThatThrownBy(() -> new ConvertEsignDocumentCommand(
                TENANT_ID, APP_ID, JOB_ID, "contract.pdf", "application/pdf", PDF,
                List.of(
                        new EsignKeywordQuery("signature", "Sign Here"),
                        new EsignKeywordQuery("signature", "Sign Again")
                )
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("keyword fieldKey must be unique: signature");
    }

    @Test
    void reusesOnlySucceededUploadCheckpoint() {
        AsyncJobRepository repository = mock(AsyncJobRepository.class);
        AsyncJobProgressService progressService = mock(AsyncJobProgressService.class);
        EsignDocumentProviderPort provider = mock(EsignDocumentProviderPort.class);
        AsyncJob running = runningJob(List.of(AsyncJobStep.succeeded(
                "esign-document-upload", Map.of("providerFileId", PROVIDER_FILE_ID))));
        when(repository.findById(TENANT_ID, APP_ID, JOB_ID)).thenReturn(Optional.of(running));
        ProviderDocumentReference reference = new ProviderDocumentReference(PROVIDER_FILE_ID);
        when(provider.queryStatus(TENANT_ID, reference, true))
                .thenReturn(new ProviderDocumentState(Status.COMPLETE, DOWNLOAD_URI, 1));
        when(provider.download(TENANT_ID, reference, DOWNLOAD_URI))
                .thenReturn(new DownloadedProviderDocument("application/pdf", PDF));
        when(provider.resolveKeywordPositions(any(), any(), any())).thenReturn(List.of());

        service(repository, progressService, provider, 1).convert(docxCommand());

        verify(provider, never()).upload(any());
        verify(progressService, never()).updateStepResult(
                any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void queryRejectionAtomicallyClearsRestoredCheckpointButUnavailablePreservesIt() {
        AsyncJob checkpointed = runningJob(List.of(AsyncJobStep.succeeded(
                "esign-document-upload", Map.of("providerFileId", PROVIDER_FILE_ID))));
        AtomicReference<AsyncJob> rejectedStored = new AtomicReference<>(snapshot(checkpointed));
        AsyncJobRepository rejectedRepository = atomicRepository(rejectedStored);
        EsignDocumentProviderPort rejectedProvider = mock(EsignDocumentProviderPort.class);
        ProviderDocumentReference reference = new ProviderDocumentReference(PROVIDER_FILE_ID);
        when(rejectedProvider.queryStatus(TENANT_ID, reference, true)).thenThrow(EsignException.providerRejected());

        assertThatThrownBy(() -> service(
                rejectedRepository,
                new AsyncJobProgressService(rejectedRepository, Clock.fixed(NOW, ZoneOffset.UTC)),
                rejectedProvider,
                1
        ).convert(docxCommand())).isInstanceOfSatisfying(EsignException.class,
                error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_REJECTED"));
        assertThat(rejectedStored.get().steps()).singleElement().satisfies(step -> {
            assertThat(step.status()).isEqualTo(AsyncJobStepStatus.FAILED);
            assertThat(step.resultPayload()).isEmpty();
            assertThat(step.errorMessage()).isNull();
        });

        AtomicReference<AsyncJob> unavailableStored = new AtomicReference<>(snapshot(checkpointed));
        AsyncJobRepository unavailableRepository = atomicRepository(unavailableStored);
        EsignDocumentProviderPort unavailableProvider = mock(EsignDocumentProviderPort.class);
        when(unavailableProvider.queryStatus(TENANT_ID, reference, true)).thenThrow(EsignException.providerUnavailable());

        assertThatThrownBy(() -> service(
                unavailableRepository,
                new AsyncJobProgressService(unavailableRepository, Clock.fixed(NOW, ZoneOffset.UTC)),
                unavailableProvider,
                1
        ).convert(docxCommand())).isInstanceOfSatisfying(EsignException.class,
                error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_UNAVAILABLE"));
        assertThat(unavailableStored.get().steps()).singleElement().satisfies(step -> {
            assertThat(step.status()).isEqualTo(AsyncJobStepStatus.SUCCEEDED);
            assertThat(step.resultPayload()).containsExactly(Map.entry("providerFileId", PROVIDER_FILE_ID));
        });
    }

    @Test
    void downloadRejectionAndMissingMetadataClearRestoredCheckpoint() {
        for (boolean missingMetadata : List.of(false, true)) {
            AsyncJob checkpointed = runningJob(List.of(AsyncJobStep.succeeded(
                    "esign-document-upload", Map.of("providerFileId", PROVIDER_FILE_ID))));
            AtomicReference<AsyncJob> stored = new AtomicReference<>(snapshot(checkpointed));
            AsyncJobRepository repository = atomicRepository(stored);
            EsignDocumentProviderPort provider = mock(EsignDocumentProviderPort.class);
            ProviderDocumentReference reference = new ProviderDocumentReference(PROVIDER_FILE_ID);
            when(provider.queryStatus(TENANT_ID, reference, true)).thenReturn(missingMetadata
                    ? new ProviderDocumentState(Status.COMPLETE, null, null)
                    : new ProviderDocumentState(Status.COMPLETE, DOWNLOAD_URI, 1));
            if (!missingMetadata) {
                when(provider.download(TENANT_ID, reference, DOWNLOAD_URI))
                        .thenThrow(EsignException.providerRejected());
            }

            assertThatThrownBy(() -> service(
                    repository,
                    new AsyncJobProgressService(repository, Clock.fixed(NOW, ZoneOffset.UTC)),
                    provider,
                    1,
                    new PdfBoxDocumentInspectionAdapter()
            ).convert(docxCommand())).isInstanceOfSatisfying(EsignException.class,
                    error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_REJECTED"));
            assertThat(stored.get().steps()).singleElement().satisfies(step -> {
                assertThat(step.status()).isEqualTo(AsyncJobStepStatus.FAILED);
                assertThat(step.resultPayload()).isEmpty();
            });
        }
    }

    @Test
    void rejectsNonPdfContentTypeAndInvalidPdfBodyThenClearsCheckpoint() {
        for (DownloadedProviderDocument invalidDownload : List.of(
                new DownloadedProviderDocument("text/html", "<html>login</html>".getBytes()),
                new DownloadedProviderDocument("application/pdf", "not-a-pdf".getBytes())
        )) {
            AsyncJob checkpointed = runningJob(List.of(AsyncJobStep.succeeded(
                    "esign-document-upload", Map.of("providerFileId", PROVIDER_FILE_ID))));
            AtomicReference<AsyncJob> stored = new AtomicReference<>(snapshot(checkpointed));
            AsyncJobRepository repository = atomicRepository(stored);
            EsignDocumentProviderPort provider = mock(EsignDocumentProviderPort.class);
            ProviderDocumentReference reference = new ProviderDocumentReference(PROVIDER_FILE_ID);
            when(provider.queryStatus(TENANT_ID, reference, true))
                    .thenReturn(new ProviderDocumentState(Status.COMPLETE, DOWNLOAD_URI, 1));
            when(provider.download(TENANT_ID, reference, DOWNLOAD_URI)).thenReturn(invalidDownload);

            assertThatThrownBy(() -> service(
                    repository,
                    new AsyncJobProgressService(repository, Clock.fixed(NOW, ZoneOffset.UTC)),
                    provider,
                    1,
                    new PdfBoxDocumentInspectionAdapter()
            ).convert(docxCommand())).isInstanceOfSatisfying(EsignException.class,
                    error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_REJECTED"));
            assertThat(stored.get().steps()).singleElement().satisfies(step -> {
                assertThat(step.status()).isEqualTo(AsyncJobStepStatus.FAILED);
                assertThat(step.resultPayload()).isEmpty();
            });
            verify(provider, never()).resolveKeywordPositions(any(), any(), any());
        }
    }

    @Test
    void rejectsProviderAndInspectedPageCountMismatchThenClearsCheckpoint() {
        AsyncJob checkpointed = runningJob(List.of(AsyncJobStep.succeeded(
                "esign-document-upload", Map.of("providerFileId", PROVIDER_FILE_ID))));
        AtomicReference<AsyncJob> stored = new AtomicReference<>(snapshot(checkpointed));
        AsyncJobRepository repository = atomicRepository(stored);
        EsignDocumentProviderPort provider = mock(EsignDocumentProviderPort.class);
        ProviderDocumentReference reference = new ProviderDocumentReference(PROVIDER_FILE_ID);
        when(provider.queryStatus(TENANT_ID, reference, true))
                .thenReturn(new ProviderDocumentState(Status.COMPLETE, DOWNLOAD_URI, 2));
        when(provider.download(TENANT_ID, reference, DOWNLOAD_URI))
                .thenReturn(new DownloadedProviderDocument("application/pdf", PDF));

        assertThatThrownBy(() -> service(
                repository,
                new AsyncJobProgressService(repository, Clock.fixed(NOW, ZoneOffset.UTC)),
                provider,
                1,
                pdf -> new PdfDocumentInspectionPort.PdfDocumentMetadata(1, List.of())
        ).convert(docxCommand())).isInstanceOfSatisfying(EsignException.class,
                error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_REJECTED"));
        assertThat(stored.get().steps()).singleElement().satisfies(step -> {
            assertThat(step.status()).isEqualTo(AsyncJobStepStatus.FAILED);
            assertThat(step.resultPayload()).isEmpty();
        });
        verify(provider, never()).resolveKeywordPositions(any(), any(), any());
    }

    @Test
    void downloadUnavailablePreservesSucceededCheckpoint() {
        AsyncJob checkpointed = runningJob(List.of(AsyncJobStep.succeeded(
                "esign-document-upload", Map.of("providerFileId", PROVIDER_FILE_ID))));
        AtomicReference<AsyncJob> stored = new AtomicReference<>(snapshot(checkpointed));
        AsyncJobRepository repository = atomicRepository(stored);
        EsignDocumentProviderPort provider = mock(EsignDocumentProviderPort.class);
        ProviderDocumentReference reference = new ProviderDocumentReference(PROVIDER_FILE_ID);
        when(provider.queryStatus(TENANT_ID, reference, true))
                .thenReturn(new ProviderDocumentState(Status.COMPLETE, DOWNLOAD_URI, 1));
        when(provider.download(TENANT_ID, reference, DOWNLOAD_URI))
                .thenThrow(EsignException.providerUnavailable());

        assertThatThrownBy(() -> service(
                repository,
                new AsyncJobProgressService(repository, Clock.fixed(NOW, ZoneOffset.UTC)),
                provider,
                1
        ).convert(docxCommand())).isInstanceOfSatisfying(EsignException.class,
                error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_UNAVAILABLE"));
        assertThat(stored.get().steps()).singleElement().satisfies(step -> {
            assertThat(step.status()).isEqualTo(AsyncJobStepStatus.SUCCEEDED);
            assertThat(step.resultPayload()).containsExactly(Map.entry("providerFileId", PROVIDER_FILE_ID));
        });
    }

    @Test
    void stableProviderDataRejectionAtEveryStageClearsCheckpointAndNextAttemptReuploads() {
        for (String rejectedStage : List.of("status", "download", "keywords")) {
            AsyncJob checkpointed = runningJob(List.of(AsyncJobStep.succeeded(
                    "esign-document-upload", Map.of("providerFileId", PROVIDER_FILE_ID))));
            AtomicReference<AsyncJob> stored = new AtomicReference<>(snapshot(checkpointed));
            AsyncJobRepository repository = atomicRepository(stored);
            EsignDocumentProviderPort provider = mock(EsignDocumentProviderPort.class);
            ProviderDocumentReference reference = new ProviderDocumentReference(PROVIDER_FILE_ID);
            ProviderDocumentReference replacement = new ProviderDocumentReference("replacement-secret-84");
            when(provider.upload(any())).thenReturn(replacement);
            when(provider.queryStatus(TENANT_ID, replacement, true))
                    .thenReturn(new ProviderDocumentState(Status.COMPLETE, DOWNLOAD_URI, 1));
            when(provider.download(TENANT_ID, replacement, DOWNLOAD_URI))
                    .thenReturn(new DownloadedProviderDocument("application/pdf", PDF));
            when(provider.resolveKeywordPositions(TENANT_ID, replacement, docxCommand().keywords()))
                    .thenReturn(List.of());
            if ("status".equals(rejectedStage)) {
                when(provider.queryStatus(TENANT_ID, reference, true))
                        .thenThrow(new IllegalArgumentException("invalid provider download URI"));
            } else {
                when(provider.queryStatus(TENANT_ID, reference, true))
                        .thenReturn(new ProviderDocumentState(Status.COMPLETE, DOWNLOAD_URI, 1));
                if ("download".equals(rejectedStage)) {
                    when(provider.download(TENANT_ID, reference, DOWNLOAD_URI))
                            .thenThrow(new IllegalArgumentException("empty provider download"));
                } else {
                    when(provider.download(TENANT_ID, reference, DOWNLOAD_URI))
                            .thenReturn(new DownloadedProviderDocument("application/pdf", PDF));
                    when(provider.resolveKeywordPositions(TENANT_ID, reference, docxCommand().keywords()))
                            .thenThrow(EsignException.providerRejected());
                }
            }
            EsignDocumentConversionApplicationService service = service(
                    repository,
                    new AsyncJobProgressService(repository, Clock.fixed(NOW, ZoneOffset.UTC)),
                    provider,
                    1
            );

            assertThatThrownBy(() -> service.convert(docxCommand()))
                    .isInstanceOfSatisfying(EsignException.class,
                            error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_REJECTED"));
            assertThat(stored.get().steps()).singleElement().satisfies(step -> {
                assertThat(step.status()).isEqualTo(AsyncJobStepStatus.FAILED);
                assertThat(step.resultPayload()).isEmpty();
            });

            service.convert(docxCommand());

            verify(provider).upload(any());
            assertThat(stored.get().steps()).singleElement().satisfies(step -> {
                assertThat(step.status()).isEqualTo(AsyncJobStepStatus.SUCCEEDED);
                assertThat(step.resultPayload())
                        .containsExactly(Map.entry("providerFileId", replacement.providerFileId()));
            });
        }
    }

    @Test
    void stopsBeforeNextProviderIoWhenJobStopsRunningAfterStatusQuery() {
        AsyncJob running = runningJob(List.of(AsyncJobStep.succeeded(
                "esign-document-upload", Map.of("providerFileId", PROVIDER_FILE_ID))));
        AsyncJob stopped = jobWithStatus(running.steps(), AsyncJobStatus.FAILED);
        AsyncJobRepository repository = mock(AsyncJobRepository.class);
        when(repository.findById(TENANT_ID, APP_ID, JOB_ID))
                .thenReturn(Optional.of(running))
                .thenReturn(Optional.of(running))
                .thenReturn(Optional.of(stopped));
        EsignDocumentProviderPort provider = mock(EsignDocumentProviderPort.class);
        ProviderDocumentReference reference = new ProviderDocumentReference(PROVIDER_FILE_ID);
        when(provider.queryStatus(TENANT_ID, reference, true))
                .thenReturn(new ProviderDocumentState(Status.COMPLETE, DOWNLOAD_URI, 1));

        assertThatThrownBy(() -> service(repository, mock(AsyncJobProgressService.class), provider, 1)
                .convert(docxCommand())).isInstanceOf(EsignException.class);

        verify(provider, never()).download(any(), any(), any());
    }

    @Test
    void rechecksRunningStateAfterUploadDownloadAndKeywordResolution() {
        AtomicReference<AsyncJob> uploadStored = new AtomicReference<>(snapshot(runningJob(List.of())));
        AsyncJobRepository uploadRepository = atomicRepository(uploadStored);
        EsignDocumentProviderPort uploadProvider = mock(EsignDocumentProviderPort.class);
        when(uploadProvider.upload(any())).thenAnswer(invocation -> {
            uploadStored.set(withStatus(uploadStored.get(), AsyncJobStatus.FAILED));
            return new ProviderDocumentReference(PROVIDER_FILE_ID);
        });
        assertThatThrownBy(() -> service(
                uploadRepository,
                new AsyncJobProgressService(uploadRepository, Clock.fixed(NOW, ZoneOffset.UTC)),
                uploadProvider,
                1
        ).convert(docxCommand())).isInstanceOfSatisfying(EsignException.class,
                error -> assertThat(error.errorCode()).isEqualTo("ESIGN_DOCUMENT_JOB_INVALID"));
        verify(uploadProvider, never()).queryStatus(any(), any(), any(Boolean.class));

        AtomicReference<AsyncJob> downloadStored = new AtomicReference<>(snapshot(checkpointedJob()));
        AsyncJobRepository downloadRepository = atomicRepository(downloadStored);
        EsignDocumentProviderPort downloadProvider = mock(EsignDocumentProviderPort.class);
        ProviderDocumentReference reference = new ProviderDocumentReference(PROVIDER_FILE_ID);
        when(downloadProvider.queryStatus(TENANT_ID, reference, true))
                .thenReturn(new ProviderDocumentState(Status.COMPLETE, DOWNLOAD_URI, 1));
        when(downloadProvider.download(TENANT_ID, reference, DOWNLOAD_URI)).thenAnswer(invocation -> {
            downloadStored.set(withStatus(downloadStored.get(), AsyncJobStatus.FAILED));
            return new DownloadedProviderDocument("application/pdf", PDF);
        });
        assertThatThrownBy(() -> service(
                downloadRepository,
                new AsyncJobProgressService(downloadRepository, Clock.fixed(NOW, ZoneOffset.UTC)),
                downloadProvider,
                1
        ).convert(docxCommand())).isInstanceOfSatisfying(EsignException.class,
                error -> assertThat(error.errorCode()).isEqualTo("ESIGN_DOCUMENT_JOB_INVALID"));
        verify(downloadProvider, never()).resolveKeywordPositions(any(), any(), any());

        AtomicReference<AsyncJob> resolveStored = new AtomicReference<>(snapshot(checkpointedJob()));
        AsyncJobRepository resolveRepository = atomicRepository(resolveStored);
        EsignDocumentProviderPort resolveProvider = mock(EsignDocumentProviderPort.class);
        when(resolveProvider.queryStatus(TENANT_ID, reference, true))
                .thenReturn(new ProviderDocumentState(Status.COMPLETE, DOWNLOAD_URI, 1));
        when(resolveProvider.download(TENANT_ID, reference, DOWNLOAD_URI))
                .thenReturn(new DownloadedProviderDocument("application/pdf", PDF));
        when(resolveProvider.resolveKeywordPositions(any(), any(), any())).thenAnswer(invocation -> {
            resolveStored.set(withStatus(resolveStored.get(), AsyncJobStatus.FAILED));
            return List.of();
        });
        assertThatThrownBy(() -> service(
                resolveRepository,
                new AsyncJobProgressService(resolveRepository, Clock.fixed(NOW, ZoneOffset.UTC)),
                resolveProvider,
                1
        ).convert(docxCommand())).isInstanceOfSatisfying(EsignException.class,
                error -> assertThat(error.errorCode()).isEqualTo("ESIGN_DOCUMENT_JOB_INVALID"));
    }

    @Test
    void rejectedCheckpointIsClearedWithoutLeakingProviderDetailsAndNextAttemptUploads() {
        AsyncJob checkpointed = runningJob(List.of(AsyncJobStep.succeeded(
                "esign-document-upload", Map.of("providerFileId", PROVIDER_FILE_ID))));
        AtomicReference<AsyncJob> stored = new AtomicReference<>(snapshot(checkpointed));
        AsyncJobRepository repository = atomicRepository(stored);
        AsyncJobProgressService progressService = new AsyncJobProgressService(
                repository, Clock.fixed(NOW, ZoneOffset.UTC));
        EsignDocumentProviderPort provider = mock(EsignDocumentProviderPort.class);
        ProviderDocumentReference reference = new ProviderDocumentReference(PROVIDER_FILE_ID);
        ProviderDocumentReference replacement = new ProviderDocumentReference("replacement-secret-84");
        when(provider.queryStatus(TENANT_ID, reference, true))
                .thenReturn(new ProviderDocumentState(Status.FAILED, DOWNLOAD_URI, null));
        when(provider.upload(any())).thenReturn(replacement);
        when(provider.queryStatus(TENANT_ID, replacement, true))
                .thenReturn(new ProviderDocumentState(Status.COMPLETE, DOWNLOAD_URI, 1));
        when(provider.download(TENANT_ID, replacement, DOWNLOAD_URI))
                .thenReturn(new DownloadedProviderDocument("application/pdf", PDF));
        when(provider.resolveKeywordPositions(any(), any(), any())).thenReturn(List.of());

        EsignDocumentConversionApplicationService service = service(repository, progressService, provider, 1);
        assertThatThrownBy(() -> service.convert(docxCommand()))
                .isInstanceOf(EsignException.class)
                .hasMessageNotContaining(PROVIDER_FILE_ID)
                .hasMessageNotContaining(DOWNLOAD_URI.toString())
                .extracting(error -> ((EsignException) error).errorCode())
                .isEqualTo("ESIGN_PROVIDER_REJECTED");
        assertThat(stored.get().steps()).singleElement().satisfies(step -> {
            assertThat(step.status()).isEqualTo(AsyncJobStepStatus.FAILED);
            assertThat(step.resultPayload()).isEmpty();
        });

        service.convert(docxCommand());

        verify(provider).upload(any());
        assertThat(stored.get().steps()).singleElement().satisfies(step -> {
            assertThat(step.status()).isEqualTo(AsyncJobStepStatus.SUCCEEDED);
            assertThat(step.resultPayload())
                    .containsExactly(Map.entry("providerFileId", replacement.providerFileId()));
        });
    }

    @Test
    void timeoutUsesStableCodeWithoutProviderDetails() {
        AtomicReference<AsyncJob> stored = new AtomicReference<>(snapshot(runningJob(List.of())));
        AsyncJobRepository repository = atomicRepository(stored);
        AsyncJobProgressService progressService = new AsyncJobProgressService(
                repository, Clock.fixed(NOW, ZoneOffset.UTC));
        EsignDocumentProviderPort provider = mock(EsignDocumentProviderPort.class);
        when(provider.upload(any())).thenReturn(new ProviderDocumentReference(PROVIDER_FILE_ID));
        when(provider.queryStatus(any(), any(), any(Boolean.class)))
                .thenReturn(new ProviderDocumentState(Status.PROCESSING, DOWNLOAD_URI, null));

        List<ObservedPhase> observed = new ArrayList<>();
        assertThatThrownBy(() -> service(repository, progressService, provider, 2).convert(
                docxCommand(),
                (phase, outcome, duration) -> observed.add(new ObservedPhase(phase, outcome, duration))))
                .isInstanceOf(EsignException.class)
                .hasMessageNotContaining(PROVIDER_FILE_ID)
                .hasMessageNotContaining(DOWNLOAD_URI.toString())
                .extracting(error -> ((EsignException) error).errorCode())
                .isEqualTo("ESIGN_DOCUMENT_CONVERSION_TIMEOUT");
        assertThat(observed)
                .extracting(ObservedPhase::phase, ObservedPhase::outcome)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(
                        EsignDocumentConversionApplicationService.Phase.DOCUMENT_CONVERSION,
                        EsignDocumentConversionApplicationService.Outcome.TIMEOUT));
        assertThat(stored.get().steps()).singleElement().satisfies(step -> {
            assertThat(step.status()).isEqualTo(AsyncJobStepStatus.SUCCEEDED);
            assertThat(step.resultPayload()).containsExactly(Map.entry("providerFileId", PROVIDER_FILE_ID));
        });
    }

    @Test
    void rejectsWrongAppOrNonRunningJobBeforeCallingProvider() {
        AsyncJobRepository repository = mock(AsyncJobRepository.class);
        AsyncJobProgressService progressService = mock(AsyncJobProgressService.class);
        EsignDocumentProviderPort provider = mock(EsignDocumentProviderPort.class);
        when(repository.findById(TENANT_ID, 999L, JOB_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service(repository, progressService, provider, 1).convert(
                new ConvertEsignDocumentCommand(TENANT_ID, 999L, JOB_ID, "contract.pdf", "application/pdf",
                        PDF, List.of())))
                .isInstanceOf(EsignException.class);
        verify(provider, never()).upload(any());
    }

    @Test
    void concurrentConversionUsesOneUploadReservationAndFailsClosedForTheContender() throws Exception {
        AsyncJob initial = runningJob(List.of());
        AtomicReference<AsyncJob> stored = new AtomicReference<>(snapshot(initial));
        AsyncJobRepository repository = atomicRepository(stored);
        AsyncJobProgressService progressService = new AsyncJobProgressService(
                repository, Clock.fixed(NOW, ZoneOffset.UTC));
        EsignDocumentProviderPort provider = mock(EsignDocumentProviderPort.class);
        AtomicInteger uploadCalls = new AtomicInteger();
        CountDownLatch firstUploadStarted = new CountDownLatch(1);
        CountDownLatch releaseFirstUpload = new CountDownLatch(1);
        ProviderDocumentReference reference = new ProviderDocumentReference(PROVIDER_FILE_ID);
        when(provider.upload(any())).thenAnswer(invocation -> {
            if (uploadCalls.incrementAndGet() == 1) {
                firstUploadStarted.countDown();
                assertThat(releaseFirstUpload.await(2, TimeUnit.SECONDS)).isTrue();
            }
            return reference;
        });
        when(provider.queryStatus(TENANT_ID, reference, true))
                .thenReturn(new ProviderDocumentState(Status.COMPLETE, DOWNLOAD_URI, 1));
        when(provider.download(TENANT_ID, reference, DOWNLOAD_URI))
                .thenReturn(new DownloadedProviderDocument("application/pdf", PDF));
        when(provider.resolveKeywordPositions(any(), any(), any())).thenReturn(List.of());
        EsignDocumentConversionApplicationService service = service(repository, progressService, provider, 1);

        CompletableFuture<Throwable> owner = CompletableFuture.supplyAsync(() -> captureFailure(service));
        assertThat(firstUploadStarted.await(2, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<Throwable> contender = CompletableFuture.supplyAsync(() -> captureFailure(service));
        Throwable contenderFailure = contender.get(2, TimeUnit.SECONDS);
        releaseFirstUpload.countDown();
        Throwable ownerFailure = owner.get(2, TimeUnit.SECONDS);

        assertThat(ownerFailure).isNull();
        assertThat(contenderFailure).isInstanceOfSatisfying(EsignException.class,
                error -> assertThat(error.errorCode()).isEqualTo("ESIGN_DOCUMENT_CONVERSION_IN_PROGRESS"));
        assertThat(uploadCalls).hasValue(1);
        AsyncJob checkpointed = stored.get();
        assertThat(checkpointed.steps()).singleElement().satisfies(step -> {
            assertThat(step.stepName()).isEqualTo("esign-document-upload");
            assertThat(step.status()).isEqualTo(AsyncJobStepStatus.SUCCEEDED);
            assertThat(step.resultPayload()).containsExactly(Map.entry("providerFileId", PROVIDER_FILE_ID));
        });
    }

    @Test
    void providerUploadFailureClosesTheOwnedReservationStep() {
        AtomicReference<AsyncJob> stored = new AtomicReference<>(snapshot(runningJob(2, List.of())));
        AsyncJobRepository repository = atomicRepository(stored);
        AsyncJobProgressService progressService = new AsyncJobProgressService(
                repository, Clock.fixed(NOW, ZoneOffset.UTC));
        EsignDocumentProviderPort provider = mock(EsignDocumentProviderPort.class);
        when(provider.upload(any())).thenThrow(EsignException.providerRejected());

        assertThatThrownBy(() -> service(repository, progressService, provider, 1).convert(docxCommand()))
                .isInstanceOfSatisfying(EsignException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_REJECTED"));

        assertThat(stored.get().steps()).singleElement().satisfies(step -> {
            assertThat(step.stepName()).isEqualTo("esign-document-upload");
            assertThat(step.status()).isEqualTo(AsyncJobStepStatus.FAILED);
            assertThat(step.resultPayload()).isEmpty();
            assertThat(step.errorMessage()).isEqualTo("ESIGN_PROVIDER_REJECTED");
        });
    }

    @Test
    void checkpointCasConflictFailsClosedBeforeProviderUpload() {
        AsyncJobRepository repository = mock(AsyncJobRepository.class);
        AsyncJob initial = runningJob(List.of());
        when(repository.findById(TENANT_ID, APP_ID, JOB_ID))
                .thenAnswer(invocation -> Optional.of(snapshot(initial)));
        EsignDocumentProviderPort provider = mock(EsignDocumentProviderPort.class);

        assertThatThrownBy(() -> service(
                repository,
                new AsyncJobProgressService(repository, Clock.fixed(NOW, ZoneOffset.UTC)),
                provider,
                1
        ).convert(docxCommand())).isInstanceOfSatisfying(EsignException.class,
                error -> assertThat(error.errorCode()).isEqualTo("ESIGN_DOCUMENT_CHECKPOINT_CONFLICT"));

        verify(repository, times(3)).updateIfVersionMatches(any(AsyncJob.class), anyLong());
        verify(provider, never()).upload(any());
    }

    @Test
    void newAttemptReclaimsStaleReservationAndMalformedSuccessPayload() {
        for (AsyncJobStep staleStep : List.of(
                new AsyncJobStep(
                        "esign-document-upload", AsyncJobStepStatus.RUNNING, Map.of(), "reservation-attempt:1"),
                AsyncJobStep.succeeded(
                        "esign-document-upload",
                        Map.of("providerFileId", PROVIDER_FILE_ID, "unexpected", "must-not-restore"))
        )) {
            AtomicReference<AsyncJob> stored = new AtomicReference<>(snapshot(runningJob(2, List.of(staleStep))));
            AsyncJobRepository repository = atomicRepository(stored);
            EsignDocumentProviderPort provider = mock(EsignDocumentProviderPort.class);
            ProviderDocumentReference replacement = new ProviderDocumentReference("replacement-secret-84");
            when(provider.upload(any())).thenReturn(replacement);
            when(provider.queryStatus(TENANT_ID, replacement, true))
                    .thenReturn(new ProviderDocumentState(Status.COMPLETE, DOWNLOAD_URI, 1));
            when(provider.download(TENANT_ID, replacement, DOWNLOAD_URI))
                    .thenReturn(new DownloadedProviderDocument("application/pdf", PDF));
            when(provider.resolveKeywordPositions(any(), any(), any())).thenReturn(List.of());

            service(
                    repository,
                    new AsyncJobProgressService(repository, Clock.fixed(NOW, ZoneOffset.UTC)),
                    provider,
                    1
            ).convert(docxCommand());

            verify(provider).upload(any());
            assertThat(stored.get().steps()).singleElement().satisfies(step -> {
                assertThat(step.status()).isEqualTo(AsyncJobStepStatus.SUCCEEDED);
                assertThat(step.resultPayload())
                        .containsExactly(Map.entry("providerFileId", replacement.providerFileId()));
            });
        }
    }

    private EsignDocumentConversionApplicationService service(
            AsyncJobRepository repository,
            AsyncJobProgressService progressService,
            EsignDocumentProviderPort provider,
            int maxPollAttempts
    ) {
        return service(repository, progressService, provider, maxPollAttempts,
                pdf -> new PdfDocumentInspectionPort.PdfDocumentMetadata(1, List.of()));
    }

    private EsignDocumentConversionApplicationService service(
            AsyncJobRepository repository,
            AsyncJobProgressService progressService,
            EsignDocumentProviderPort provider,
            int maxPollAttempts,
            PdfDocumentInspectionPort pdfInspection
    ) {
        return new EsignDocumentConversionApplicationService(
                repository, progressService, provider, pdfInspection,
                Clock.fixed(NOW, ZoneOffset.UTC), maxPollAttempts, Duration.ZERO, duration -> { }
        );
    }

    private ConvertEsignDocumentCommand docxCommand() {
        return new ConvertEsignDocumentCommand(
                TENANT_ID, APP_ID, JOB_ID, "contract.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                new byte[] {1, 2, 3}, List.of(new EsignKeywordQuery("signature", "Sign Here"))
        );
    }

    private AsyncJob runningJob(List<AsyncJobStep> steps) {
        return runningJob(1, steps);
    }

    private AsyncJob runningJob(int attempts, List<AsyncJobStep> steps) {
        return AsyncJob.rehydrate(
                TENANT_ID, APP_ID, JOB_ID, AsyncJobRequester.system(), "contract_template_preview", "template", "44",
                Map.of(), 3, null, AsyncJobTriggerMode.THREAD, 0, null, "trace-1", NOW, steps,
                AsyncJobStatus.RUNNING, attempts, 10, "converting", Map.of(), null, NOW, NOW, null, NOW, 0
        );
    }

    private AsyncJob checkpointedJob() {
        return runningJob(List.of(AsyncJobStep.succeeded(
                "esign-document-upload", Map.of("providerFileId", PROVIDER_FILE_ID))));
    }

    private AsyncJob jobWithStatus(List<AsyncJobStep> steps, AsyncJobStatus status) {
        return AsyncJob.rehydrate(
                TENANT_ID, APP_ID, JOB_ID, AsyncJobRequester.system(), "contract_template_preview", "template", "44",
                Map.of(), 3, null, AsyncJobTriggerMode.THREAD, 0, null, "trace-1", NOW, steps,
                status, 1, 10, "converting", Map.of(), null, NOW, NOW,
                status == AsyncJobStatus.RUNNING ? null : NOW, NOW, 0
        );
    }

    private Throwable captureFailure(EsignDocumentConversionApplicationService service) {
        try {
            service.convert(docxCommand());
            return null;
        } catch (Throwable error) {
            return error;
        }
    }

    private AsyncJobRepository atomicRepository(AtomicReference<AsyncJob> stored) {
        AsyncJobRepository repository = mock(AsyncJobRepository.class);
        when(repository.findById(TENANT_ID, JOB_ID)).thenAnswer(invocation -> Optional.of(snapshot(stored.get())));
        when(repository.findById(TENANT_ID, APP_ID, JOB_ID))
                .thenAnswer(invocation -> Optional.of(snapshot(stored.get())));
        when(repository.updateIfVersionMatches(any(AsyncJob.class), any(Long.class)))
                .thenAnswer(invocation -> {
                    AsyncJob update = invocation.getArgument(0);
                    long expectedVersion = invocation.getArgument(1);
                    synchronized (stored) {
                        if (stored.get().versionNo() != expectedVersion) {
                            return false;
                        }
                        stored.set(snapshot(update));
                        return true;
                    }
                });
        return repository;
    }

    private AsyncJob snapshot(AsyncJob job) {
        return AsyncJob.rehydrate(
                job.tenantId(), job.sourceAppId(), job.jobId(), job.requestedBy(), job.jobType(), job.bizType(),
                job.bizId(), job.payload(), job.maxAttempts(), job.idempotencyKey(), job.triggerMode(), job.priority(),
                job.timeoutAt(), job.traceId(), job.createdAt(), job.steps(), job.status(), job.attempts(),
                job.progressPercent(), job.progressDescription(), job.resultPayload(), job.lastError(), job.nextRunAt(),
                job.startedAt(), job.finishedAt(), job.updatedAt(), job.versionNo()
        );
    }

    private AsyncJob withStatus(AsyncJob job, AsyncJobStatus status) {
        return AsyncJob.rehydrate(
                job.tenantId(), job.sourceAppId(), job.jobId(), job.requestedBy(), job.jobType(), job.bizType(),
                job.bizId(), job.payload(), job.maxAttempts(), job.idempotencyKey(), job.triggerMode(), job.priority(),
                job.timeoutAt(), job.traceId(), job.createdAt(), job.steps(), status, job.attempts(),
                job.progressPercent(), job.progressDescription(), job.resultPayload(), job.lastError(), job.nextRunAt(),
                job.startedAt(), status == AsyncJobStatus.RUNNING ? null : NOW, NOW, job.versionNo()
        );
    }

    private record ObservedPhase(
            EsignDocumentConversionApplicationService.Phase phase,
            EsignDocumentConversionApplicationService.Outcome outcome,
            Duration duration
    ) {
    }
}
