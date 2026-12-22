package io.saasforge.contract.adapter.messaging;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.contract.application.ContractException;
import io.saasforge.contract.application.ContractGenerationApplicationService;
import io.saasforge.contract.application.ContractGenerationApplicationService.PreparedGeneratedContract;
import io.saasforge.contract.application.ContractInstanceView;
import io.saasforge.contract.application.ContractSigningApplicationService;
import io.saasforge.contract.domain.ContractInstanceStatus;
import io.saasforge.contract.port.ContractFilePort.StoredContractFile;
import io.saasforge.contract.port.FormalContractSourceProof;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InOrder;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ContractGenerateJobHandlerTest {

    private static final Instant NOW = Instant.parse("2026-08-09T08:00:00Z");

    private static final FormalContractSourceProof.Attempt ATTEMPT = new FormalContractSourceProof.Attempt(9001L, 1, NOW.minusSeconds(5));

    private final ContractGenerationApplicationService generation =
            mock(ContractGenerationApplicationService.class);
    private final ContractSigningApplicationService signing =
            mock(ContractSigningApplicationService.class);
    private final ContractGenerateJobHandler handler = new ContractGenerateJobHandler(
            generation, signing, appId -> new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L));

    @Test
    void preparesThenMarksUsingTrustedJobIdentityWithoutStartingSigning() {
        AsyncJob job = runningJob(false);
        PreparedGeneratedContract prepared = prepared();
        ContractInstanceView generated = generated();
        when(generation.preparePdf(any(), org.mockito.ArgumentMatchers.eq(5001L),
                org.mockito.ArgumentMatchers.eq(ATTEMPT))).thenReturn(prepared);
        when(generation.markGenerated(any(), org.mockito.ArgumentMatchers.eq(prepared))).thenReturn(generated);

        AsyncJobResult result = handler.handle(job);

        assertThat(result.succeeded()).isTrue();
        assertThat(result.resultPayload())
                .containsEntry("contractInstanceId", "5001")
                .containsEntry("generatedFileCode", "FILE-PDF-1001")
                .containsEntry("startSigning", false);
        InOrder order = inOrder(generation, signing);
        order.verify(generation).preparePdf(
                org.mockito.ArgumentMatchers.argThat(context -> context.tenantId().equals(101L)
                        && context.appId().equals(1L)),
                org.mockito.ArgumentMatchers.eq(5001L),
                org.mockito.ArgumentMatchers.eq(ATTEMPT));
        order.verify(generation).markGenerated(
                org.mockito.ArgumentMatchers.argThat(context -> context.tenantId().equals(101L)
                        && context.appId().equals(1L)),
                org.mockito.ArgumentMatchers.eq(prepared));
        verifyNoInteractions(signing);
    }

    @Test
    void startsSigningOnlyAfterTheGeneratedTransitionSucceeds() {
        AsyncJob job = runningJob(true);
        PreparedGeneratedContract prepared = prepared();
        ContractInstanceView generated = generated();
        ContractInstanceView signingView = mock(ContractInstanceView.class);
        when(signingView.id()).thenReturn(5001L);
        when(signingView.generatedFileCode()).thenReturn("FILE-PDF-1001");
        when(generation.preparePdf(any(), anyLong(), any())).thenReturn(prepared);
        when(generation.markGenerated(any(), org.mockito.ArgumentMatchers.eq(prepared))).thenReturn(generated);
        when(signing.startSigningFromGeneration(any(), org.mockito.ArgumentMatchers.eq(5001L),
                org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.eq(ATTEMPT))).thenReturn(signingView);

        AsyncJobResult result = handler.handle(job);

        assertThat(result.succeeded()).isTrue();
        InOrder order = inOrder(generation, signing);
        order.verify(generation).preparePdf(any(), org.mockito.ArgumentMatchers.eq(5001L),
                org.mockito.ArgumentMatchers.eq(ATTEMPT));
        order.verify(generation).markGenerated(any(), org.mockito.ArgumentMatchers.eq(prepared));
        order.verify(signing).startSigningFromGeneration(any(), org.mockito.ArgumentMatchers.eq(5001L),
                org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.eq(ATTEMPT));
    }

    @Test
    void signedCrashRetryCompletesWithoutStartingAnotherSigningAttempt() {
        AsyncJob job = runningJob(true);
        PreparedGeneratedContract prepared = prepared();
        ContractInstanceView signed = mock(ContractInstanceView.class);
        when(signed.id()).thenReturn(5001L);
        when(signed.generatedFileCode()).thenReturn("FILE-PDF-1001");
        when(signed.status()).thenReturn(ContractInstanceStatus.SIGNED);
        when(signed.versionNo()).thenReturn(3L);
        when(generation.preparePdf(any(), anyLong(), any())).thenReturn(prepared);
        when(generation.markGenerated(any(), org.mockito.ArgumentMatchers.eq(prepared))).thenReturn(signed);

        AsyncJobResult result = handler.handle(job);

        assertThat(result.succeeded()).isTrue();
        assertThat(result.resultPayload()).containsEntry("startSigning", true);
        InOrder order = inOrder(generation, signing);
        order.verify(generation).preparePdf(any(), org.mockito.ArgumentMatchers.eq(5001L),
                org.mockito.ArgumentMatchers.eq(ATTEMPT));
        order.verify(generation).markGenerated(any(), org.mockito.ArgumentMatchers.eq(prepared));
        verifyNoInteractions(signing);
    }

    @Test
    void malformedOrUntrustedJobIdentityIsPermanentAndDoesNoWork() {
        AsyncJob wrongBizIdentity = job(
                AsyncJobStatus.RUNNING,
                ContractGenerateJobHandler.JOB_TYPE,
                "CONTRACT_INSTANCE",
                "5002",
                Map.of("contractInstanceId", "5001", "startSigning", false)
        );

        AsyncJobResult result = handler.handle(wrongBizIdentity);

        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("CONTRACT_INSTANCE_INVALID");
        verifyNoInteractions(generation, signing);
    }

    @Test
    void nullJobIsPermanentInvalidAndDoesNoWork() {
        AsyncJobResult result = handler.handle(null);

        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("CONTRACT_INSTANCE_INVALID");
        verifyNoInteractions(generation, signing);
    }

    @Test
    void nonRunningJobIsPermanentAndDoesNoWork() {
        AsyncJob pending = job(
                AsyncJobStatus.PENDING,
                ContractGenerateJobHandler.JOB_TYPE,
                "CONTRACT_INSTANCE",
                "5001",
                Map.of("contractInstanceId", "5001", "startSigning", false)
        );

        AsyncJobResult result = handler.handle(pending);

        assertThat(result.errorMessage()).isEqualTo("CONTRACT_INSTANCE_INVALID");
        assertThat(result.retryable()).isFalse();
        verifyNoInteractions(generation, signing);
    }

    @ParameterizedTest
    @MethodSource("retryableConversionFailures")
    void stableConversionFailuresRemainRetryableAndNeverMarkOrSign(
            ContractException failure,
            String expectedErrorCode
    ) {
        when(generation.preparePdf(any(), anyLong(), any()))
                .thenThrow(failure);

        AsyncJobResult result = handler.handle(runningJob(true));

        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isTrue();
        assertThat(result.errorMessage()).isEqualTo(expectedErrorCode);
        verify(generation, never()).markGenerated(any(), any());
        verifyNoInteractions(signing);
    }

    @Test
    void unknownRemoteConversionStopsAutomaticRetriesWithOriginalCode() {
        when(generation.preparePdf(any(), anyLong(), any())).thenThrow(ContractException.pdfConversionResultUnknown());
        AsyncJobResult result = handler.handle(runningJob(false));
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("CONTRACT_PDF_CONVERSION_RESULT_UNKNOWN");
        verify(generation, never()).markGenerated(any(), any());
        verifyNoInteractions(signing);
    }

    @Test
    void unknownRuntimeFailureReturnsOnlyStableGenericCode() {
        when(generation.preparePdf(any(), anyLong(), any()))
                .thenThrow(new IllegalArgumentException("SECRET_PROVIDER_MESSAGE"));

        AsyncJobResult result = handler.handle(runningJob(false));

        assertThat(result.retryable()).isTrue();
        assertThat(result.errorMessage()).isEqualTo("CONTRACT_PDF_CONVERSION_FAILED");
        assertThat(result.toString()).doesNotContain("SECRET_PROVIDER_MESSAGE");
        verify(generation, never()).markGenerated(any(), any());
        verifyNoInteractions(signing);
    }

    @Test
    void failedGeneratedTransitionNeverStartsSigning() {
        PreparedGeneratedContract prepared = prepared();
        when(generation.preparePdf(any(), anyLong(), any())).thenReturn(prepared);
        when(generation.markGenerated(any(), org.mockito.ArgumentMatchers.eq(prepared)))
                .thenThrow(ContractException.instanceConflict("version conflict"));

        AsyncJobResult result = handler.handle(runningJob(true));

        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("CONTRACT_INSTANCE_CONFLICT");
        verifyNoInteractions(signing);
    }

    private static PreparedGeneratedContract prepared() {
        return new PreparedGeneratedContract(
                101L,
                1L,
                5001L,
                0,
                new StoredContractFile(
                        "FILE-PDF-1001", "a".repeat(64), "application/pdf", NOW
                ),
                ATTEMPT
        );
    }

    private static ContractInstanceView generated() {
        ContractInstanceView view = mock(ContractInstanceView.class);
        when(view.id()).thenReturn(5001L);
        when(view.generatedFileCode()).thenReturn("FILE-PDF-1001");
        when(view.status()).thenReturn(ContractInstanceStatus.GENERATED);
        when(view.versionNo()).thenReturn(1L);
        return view;
    }

    private static AsyncJob runningJob(boolean startSigning) {
        return job(
                AsyncJobStatus.RUNNING,
                ContractGenerateJobHandler.JOB_TYPE,
                "CONTRACT_INSTANCE",
                "5001",
                Map.of("contractInstanceId", "5001", "startSigning", startSigning)
        );
    }

    private static Stream<Arguments> retryableConversionFailures() {
        return Stream.of(
                Arguments.of(
                        ContractException.pdfConversionTimeout(),
                        "CONTRACT_PDF_CONVERSION_TIMEOUT"
                ),
                Arguments.of(
                        ContractException.pdfConversionUnavailable(),
                        "CONTRACT_PDF_CONVERSION_UNAVAILABLE"
                ),
                Arguments.of(
                        ContractException.pdfConversionFailed(),
                        "CONTRACT_PDF_CONVERSION_FAILED"
                )
        );
    }

    private static AsyncJob job(
            AsyncJobStatus status,
            String jobType,
            String bizType,
            String bizId,
            Map<String, Object> payload
    ) {
        Instant finishedAt = status == AsyncJobStatus.FAILED || status == AsyncJobStatus.TIMEOUT
                ? NOW : null;
        return AsyncJob.rehydrate(
                101L, 1L, 9001L, AsyncJobRequester.system(),
                jobType, bizType, bizId, payload, 3,
                "contract-generate:5001", AsyncJobTriggerMode.SCHEDULED, 0, null,
                "trace-contract", NOW.minusSeconds(10), List.of(), status, 1, 10,
                "generating", Map.of(), null, NOW.minusSeconds(10), NOW.minusSeconds(5),
                finishedAt, NOW, 0
        );
    }
}
