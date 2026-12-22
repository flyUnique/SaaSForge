package io.saasforge.ocr.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.ocr.application.OcrApplicationService;
import io.saasforge.ocr.port.OcrProvider;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class OcrAsyncJobHandlerTest {
    @Test
    void currentPayloadUsesTheTrustedAppAndCompletesItsExactRecognition() {
        FileApplicationService files = mock(FileApplicationService.class);
        OcrProvider provider = mock(OcrProvider.class);
        OcrApplicationService service = mock(OcrApplicationService.class);
        AppContextResolver apps = mock(AppContextResolver.class);
        var app = new io.saasforge.security.AppContext(1L, "app", "App", 0L);
        var output = new io.saasforge.ocr.domain.OcrProviderResult("provider-request", null,
                java.util.List.of(), java.util.List.of(), java.util.List.of(), java.util.List.of());
        org.mockito.Mockito.when(apps.requireAppContext(1L)).thenReturn(app);
        org.mockito.Mockito.when(files.createInternalProcessingUrl(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(new io.saasforge.file.application.InternalFileProcessingUrl(
                        java.net.URI.create("https://files.example.test/authorized"), "file.png", "image/png", Instant.EPOCH));
        org.mockito.Mockito.when(provider.providerCode()).thenReturn("test-provider");
        org.mockito.Mockito.when(provider.recognize(org.mockito.ArgumentMatchers.any())).thenReturn(output);
        var job = AsyncJob.create(2L, 1L, 7001L, OcrAsyncJobHandler.JOB_TYPE, "ocr_recognition", "8001",
                Map.of("recognitionId", "8001", "fileCode", "FILE-1", "recognitionType", "GENERAL_TEXT",
                        "sourceBindingId", "9001", "sourceBizType", "SOURCE", "sourceBizId", "business-one", "sourceBizRole", "INPUT"),
                3, "ocr-test", AsyncJobTriggerMode.THREAD, 0, null, "trace", Instant.EPOCH);
        var result = handler(files, provider, service, apps).handle(job);
        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.SUCCEEDED);
        assertThat(result.resultPayload()).containsEntry("recognitionId", "8001");
        var order = org.mockito.Mockito.inOrder(service, apps, files, provider);
        order.verify(service).providerCodeForProcessing(2L, 1L, 8001L, 7001L, "FILE-1",
                io.saasforge.ocr.domain.OcrRecognitionType.GENERAL_TEXT, null);
        order.verify(apps).requireAppContext(1L);
        order.verify(files).createInternalProcessingUrl(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.argThat(context -> context.appContext().equals(app)), org.mockito.ArgumentMatchers.eq(9001L));
        order.verify(provider).recognize(org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.verify(service).completeRecognition(2L, 1L, 8001L, "test-provider", output);
    }

    @Test
    void workerUsesFrozenSourceBindingBeforeCallingProvider() {
        FileApplicationService files = mock(FileApplicationService.class);
        OcrProvider provider = mock(OcrProvider.class);
        OcrApplicationService service = mock(OcrApplicationService.class);
        AppContextResolver apps = appId -> new io.saasforge.security.AppContext(appId, "app", "App", 0L);
        org.mockito.Mockito.when(files.createInternalProcessingUrl(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(new io.saasforge.file.application.InternalFileProcessingUrl(
                        java.net.URI.create("https://files.example.test/authorized"), "file.png", "image/png", Instant.EPOCH));
        org.mockito.Mockito.when(provider.providerCode()).thenReturn("test-provider");
        org.mockito.Mockito.when(provider.recognize(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new io.saasforge.ocr.domain.OcrProviderResult("req", null,
                        java.util.List.of(), java.util.List.of(), java.util.List.of(), java.util.List.of()));
        var payload = new LinkedHashMap<String, Object>(Map.of("recognitionId", "8001", "fileCode", "FILE-1",
                "recognitionType", "GENERAL_TEXT", "sourceBindingId", "9001", "sourceBizType", "SOURCE",
                "sourceBizId", "business-one", "sourceBizRole", "INPUT"));
        var job = AsyncJob.create(2L, 1L, 7001L, OcrAsyncJobHandler.JOB_TYPE, "ocr_recognition", "8001",
                payload, 3, "binding-test", AsyncJobTriggerMode.THREAD, 0, null, "trace", Instant.EPOCH);
        assertThat(handler(files, provider, service, apps).handle(job).succeeded()).isTrue();
        var command = org.mockito.ArgumentCaptor.forClass(io.saasforge.file.application.CreateInternalFileProcessingUrlCommand.class);
        org.mockito.Mockito.verify(files).createInternalProcessingUrl(command.capture(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(9001L));
        assertThat(command.getValue().expectedBinding()).isEqualTo(
                new io.saasforge.file.application.ExpectedFileBinding("SOURCE", "business-one", "INPUT"));
    }

    @Test
    void revokedBindingStopsProviderAndReturnsSanitizedPermanentFailure() {
        FileApplicationService files = mock(FileApplicationService.class);
        OcrProvider provider = mock(OcrProvider.class);
        OcrApplicationService service = mock(OcrApplicationService.class);
        AppContextResolver apps = appId -> new io.saasforge.security.AppContext(appId, "app", "App", 0L);
        org.mockito.Mockito.when(files.createInternalProcessingUrl(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(new io.saasforge.file.application.FileAccessDeniedException("private business details"));
        var job = AsyncJob.create(2L, 1L, 7001L, OcrAsyncJobHandler.JOB_TYPE, "ocr_recognition", "8001",
                Map.of("recognitionId", "8001", "fileCode", "FILE-1", "recognitionType", "GENERAL_TEXT",
                        "sourceBindingId", "9001", "sourceBizType", "SOURCE", "sourceBizId", "business-one", "sourceBizRole", "INPUT"),
                3, "revoked-binding", AsyncJobTriggerMode.THREAD, 0, null, "trace", Instant.EPOCH);
        var result = handler(files, provider, service, apps).handle(job);
        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("OCR_FILE_ACCESS_DENIED");
        verifyNoInteractions(provider);
    }

    @ParameterizedTest
    @MethodSource("invalidPayloads")
    void rejectsIncompleteOrCoercedPayloadBeforeAnyRecognitionOrFileAccess(Map<String, Object> payload) {
        FileApplicationService files = mock(FileApplicationService.class);
        OcrProvider provider = mock(OcrProvider.class);
        OcrApplicationService service = mock(OcrApplicationService.class);
        AppContextResolver apps = mock(AppContextResolver.class);
        var job = AsyncJob.create(2L, 1L, 7001L, OcrAsyncJobHandler.JOB_TYPE, "ocr_recognition", "8001",
                payload, 3, "ocr-test", AsyncJobTriggerMode.THREAD, 0, null, "trace", Instant.EPOCH);
        var result = handler(files, provider, service, apps).handle(job);
        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("OCR_JOB_CONTEXT_INVALID");
        verifyNoInteractions(files, provider, service, apps);
    }

    @Test
    void workerRejectsAnUnregisteredFrozenProviderBeforeCreatingAFileUrl() {
        FileApplicationService files = mock(FileApplicationService.class);
        OcrProvider provider = mock(OcrProvider.class);
        OcrApplicationService service = mock(OcrApplicationService.class);
        AppContextResolver apps = mock(AppContextResolver.class);
        var handler = handler(files, provider, service, apps);
        org.mockito.Mockito.when(service.providerCodeForProcessing(2L, 1L, 8001L, 7001L, "FILE-1",
                io.saasforge.ocr.domain.OcrRecognitionType.GENERAL_TEXT, "missing-provider"))
                .thenReturn("missing-provider");
        var job = AsyncJob.create(2L, 1L, 7001L, OcrAsyncJobHandler.JOB_TYPE, "ocr_recognition", "8001",
                payload("providerCode", "missing-provider"), 3, "missing-route", AsyncJobTriggerMode.THREAD, 0, null, "trace", Instant.EPOCH);
        var result = handler.handle(job);
        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("OCR_PROVIDER_NOT_FOUND");
        verifyNoInteractions(files, provider, apps);
    }

    @Test
    void workerCallsOnlyTheFrozenProviderWhenAnotherProviderIsDefault() {
        FileApplicationService files = mock(FileApplicationService.class);
        OcrApplicationService service = mock(OcrApplicationService.class);
        AppContextResolver apps = appId -> new io.saasforge.security.AppContext(appId, "app", "App", 0L);
        var firstCalls = new java.util.concurrent.atomic.AtomicInteger();
        var secondCalls = new java.util.concurrent.atomic.AtomicInteger();
        OcrProvider first = countingProvider("first", firstCalls);
        OcrProvider second = countingProvider("second", secondCalls);
        var registry = new io.saasforge.ocr.application.OcrProviderRegistry(java.util.List.of(first, second), "second");
        org.mockito.Mockito.when(service.providerCodeForProcessing(2L, 1L, 8001L, 7001L, "FILE-1",
                io.saasforge.ocr.domain.OcrRecognitionType.GENERAL_TEXT, "first")).thenReturn("first");
        org.mockito.Mockito.when(files.createInternalProcessingUrl(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(new io.saasforge.file.application.InternalFileProcessingUrl(
                        java.net.URI.create("https://files.example.test/authorized"), "file.png", "image/png", Instant.EPOCH));
        var job = AsyncJob.create(2L, 1L, 7001L, OcrAsyncJobHandler.JOB_TYPE, "ocr_recognition", "8001",
                payload("providerCode", "first"), 3, "fixed-route", AsyncJobTriggerMode.THREAD, 0, null, "trace", Instant.EPOCH);
        var result = new OcrAsyncJobHandler(files, registry, service, apps).handle(job);
        assertThat(result.succeeded()).isTrue();
        assertThat(result.resultPayload()).containsEntry("provider", "first");
        assertThat(firstCalls).hasValue(1);
        assertThat(secondCalls).hasValue(0);
    }

    private static OcrProvider countingProvider(String code, java.util.concurrent.atomic.AtomicInteger calls) {
        return new OcrProvider() {
            @Override public String providerCode() { return code; }
            @Override public io.saasforge.ocr.domain.OcrProviderResult recognize(OcrProviderRequest request) {
                calls.incrementAndGet();
                return new io.saasforge.ocr.domain.OcrProviderResult("request", null,
                        java.util.List.of(), java.util.List.of(), java.util.List.of(), java.util.List.of());
            }
        };
    }

    private static OcrAsyncJobHandler handler(FileApplicationService files, OcrProvider provider,
            OcrApplicationService service, AppContextResolver apps) {
        org.mockito.Mockito.when(provider.providerCode()).thenReturn("test-provider");
        org.mockito.Mockito.when(service.providerCodeForProcessing(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.nullable(String.class))).thenReturn("test-provider");
        var handler = new OcrAsyncJobHandler(files, provider, service, apps);
        org.mockito.Mockito.clearInvocations(provider, service);
        return handler;
    }

    static Stream<Map<String, Object>> invalidPayloads() {
        var idCases = Stream.of(8001L, 8001.9, "08001", "+8001", " 8001", "0", "-1",
                "9223372036854775808", "9999").map(value -> payload("recognitionId", value));
        var invalidSourceIds = Stream.of(9001L, 9001.9, "09001", "+9001", " 9001", "0", "-1", "9223372036854775808")
                .map(value -> payload("sourceBindingId", value));
        return Stream.concat(Stream.concat(idCases, invalidSourceIds), Stream.of(
                payload("fileCode", 123L), payload("fileCode", " "),
                payload("recognitionType", new Object() { @Override public String toString() { return "GENERAL_TEXT"; } }),
                payload("sourceBizType", " "), payload("sourceBizId", 123L), payload("sourceBizRole", ""),
                payload("providerCode", " "), payload("providerCode", "bad/code"), payload("providerCode", 123L),
                Map.of("recognitionId", "8001", "recognitionType", "GENERAL_TEXT"),
                Map.of("fileCode", "FILE-1", "recognitionType", "GENERAL_TEXT"),
                Map.of("recognitionId", "8001", "fileCode", "FILE-1", "recognitionType", "GENERAL_TEXT")));
    }

    private static Map<String, Object> payload(String key, Object value) {
        Map<String, Object> payload = new LinkedHashMap<>(Map.of("recognitionId", "8001", "fileCode", "FILE-1",
                "recognitionType", "GENERAL_TEXT", "sourceBindingId", "9001", "sourceBizType", "SOURCE",
                "sourceBizId", "business-one", "sourceBizRole", "INPUT"));
        payload.put(key, value);
        return payload;
    }
}
