package io.saasforge.ocr.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.ocr.adapter.asynctask.OcrAsyncJobHandler;
import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrProvider;
import io.saasforge.security.AppContext;
import io.saasforge.security.crypto.AesGcmCredentialCipher;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OcrUrlSubmissionTest {
    private static final OcrUrlInput PUBLIC = input("http://images.example.test/image.png");
    private static final OcrUrlInput SIGNED = input("https://images.example.test/image.png?token=synthetic%2Btoken&tag=2&tag=1");

    @Test
    void urlOnlyRuntimeNeedsNoFileServiceAndFileRequestsFailClosed() {
        Fixture f = new Fixture(false);
        assertThatCode(() -> {
            var service = new OcrApplicationService(f.rows.repository, f.rows.jobService, new JsonMapper(),
                    Clock.fixed(OcrSubmissionRegressionTest.Fixture.NOW, ZoneOffset.UTC), null, f.rows.transactions, 3,
                    f.providers, new OcrUrlSourceCodec(null));
            var worker = new OcrAsyncJobHandler(null, f.providers, service, app -> new AppContext(app, "app", "App", 0L));
            var submitted = service.submit(command(PUBLIC, "no-files", null));
            assertThat(worker.handle(f.rows.jobs.get(submitted.jobId())).succeeded()).isTrue();
            assertThatThrownBy(() -> service.submit(new SubmitOcrRecognitionCommand(context(1L, 7001L), "FILE-A",
                    OcrRecognitionType.GENERAL_TEXT, "no-files-file")))
                    .isInstanceOfSatisfying(OcrCapabilityException.class, error -> {
                        assertThat(error.errorCode()).isEqualTo("OCR_FILE_SERVICE_UNAVAILABLE");
                        assertThat(error.retryable()).isFalse();
                    });
            assertThat(f.rows.rows).hasSize(1);
            var fileJob = f.service.submit(new SubmitOcrRecognitionCommand(context(1L, 7001L), "FILE-A",
                    OcrRecognitionType.GENERAL_TEXT, "previous-file-task"));
            var denied = worker.handle(f.rows.jobs.get(fileJob.jobId()));
            assertThat(denied.succeeded()).isFalse();
            assertThat(denied.retryable()).isFalse();
            assertThat(denied.errorMessage()).isEqualTo("OCR_FILE_SERVICE_UNAVAILABLE");
            assertThat(f.provider.requests).hasSize(1);
        }).doesNotThrowAnyException();
    }

    @Test
    void publicUrlWorksWithoutCredentialKeysAndNeverUsesTheFileModule() {
        Fixture f = new Fixture(false);
        var command = command(PUBLIC, "public", null);
        var submitted = f.service.submit(command);
        assertThat(f.rows.rows.get(submitted.recognitionId()).fileCode()).isNull();
        assertThat(f.worker.handle(f.rows.jobs.get(submitted.jobId())).succeeded()).isTrue();
        assertThat(f.provider.requests).extracting(OcrProvider.OcrProviderRequest::fileUrl).containsExactly(PUBLIC.url());
        assertThat(f.rows.rows.get(submitted.recognitionId()).completedAt()).isNotNull();
        verifyNoInteractions(f.rows.files);
    }

    @Test
    void signedUrlIsEncryptedAndRetryKeepsExactAcceptedUrlAndProvider() {
        Fixture f = new Fixture(true);
        f.provider.failOnce = true;
        var submitted = f.service.submit(command(SIGNED, null, "first"));
        var job = f.rows.jobs.get(submitted.jobId());
        var record = f.rows.rows.get(submitted.recognitionId());
        assertThat(record.urlSource().url()).isNull();
        assertThat(record.urlSource().credential()).isNotNull();
        assertThat(new JsonMapper().writeValueAsString(record)).doesNotContain("synthetic%2Btoken", "images.example.test");
        assertThat(job.payload().toString()).doesNotContain("token", "http", "fileCode", "sourceBinding");
        assertThat(job.idempotencyKey()).doesNotContain("token", "http");
        var first = f.worker.handle(job);
        assertThat(first.succeeded()).isFalse();
        assertThat(first.retryable()).isTrue();
        assertThat(f.worker.handle(job).succeeded()).isTrue();
        assertThat(f.provider.requests).hasSize(2).allSatisfy(request -> {
            assertThat(request.fileUrl().toString()).isEqualTo(SIGNED.url().toString());
            assertThat(request.imageWidth()).isEqualTo(100);
        });
        assertThat(f.service.submit(command(SIGNED, null, "first")).reusedExisting()).isTrue();
        verifyNoInteractions(f.rows.files);
    }

    @Test
    void signedUrlWithoutAKeyCannotCreateARecordOrTask() {
        Fixture f = new Fixture(false);
        assertThatThrownBy(() -> f.service.submit(command(SIGNED, "no-key", null)))
                .isInstanceOfSatisfying(OcrCapabilityException.class, error -> {
                    assertThat(error.errorCode()).isEqualTo("OCR_URL_CREDENTIALS_UNAVAILABLE");
                    assertThat(error.retryable()).isFalse();
                });
        assertThat(f.rows.rows).isEmpty();
        assertThat(f.rows.jobs).isEmpty();
    }

    @Test
    void explicitKeyCannotChangeSourceMetadataProviderOrRequester() {
        Fixture f = new Fixture(true);
        f.service.submit(command(SIGNED, "frozen", "first"));
        for (var request : List.of(command(PUBLIC, "frozen", "first"),
                command(new OcrUrlInput(SIGNED.url(), "other.png", "image/png"), "frozen", "first"),
                command(SIGNED, "frozen", "second"),
                new SubmitOcrRecognitionCommand(context(1L, 7001L), "FILE-A", OcrRecognitionType.GENERAL_TEXT, "frozen"))) {
            assertThatThrownBy(() -> f.service.submit(request)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> f.service.submit(SubmitOcrRecognitionCommand.fromUrl(context(1L, 7002L),
                SIGNED, OcrRecognitionType.GENERAL_TEXT, "frozen", "first")))
                .isInstanceOfSatisfying(OcrCapabilityException.class, error -> assertThat(error.errorCode()).isEqualTo("OCR_URL_ACCESS_DENIED"));
        assertThat(f.rows.rows).hasSize(1);
        assertThat(f.rows.jobs).hasSize(1);
    }

    @Test
    void automaticKeysAreIndependentAcrossRequestersAndApps() {
        Fixture f = new Fixture(false);
        for (long app : List.of(1L, 2L)) {
            for (long user : List.of(7001L, 7002L)) {
                var command = SubmitOcrRecognitionCommand.fromUrl(context(app, user), PUBLIC,
                        OcrRecognitionType.GENERAL_TEXT, null, null);
                var first = f.service.submit(command);
                assertThat(f.service.submit(command).recognitionId()).isEqualTo(first.recognitionId());
            }
        }
        assertThat(f.rows.rows).hasSize(4);
        assertThat(f.rows.jobs).hasSize(4);
    }

    @Test
    void sourceDigestJobAppTenantTypeAndProviderTamperingStopBeforeProvider() {
        Fixture f = new Fixture(true);
        var submitted = f.service.submit(command(SIGNED, "tamper", "first"));
        var job = f.rows.jobs.get(submitted.jobId());
        for (String field : List.of("sourceDigest", "providerCode", "recognitionType", "sourceType")) {
            var payload = new LinkedHashMap<>(job.payload());
            payload.put(field, switch (field) {
                case "sourceDigest" -> "b".repeat(64);
                case "providerCode" -> "second";
                case "recognitionType" -> "PASSPORT";
                default -> "FILE";
            });
            var changed = task(job, job.tenantId(), job.sourceAppId(), job.jobId(), payload);
            assertThat(f.worker.handle(changed).retryable()).isFalse();
        }
        for (var changed : List.of(task(job, 11L, 1L, job.jobId(), job.payload()),
                task(job, 10L, 2L, job.jobId(), job.payload()), task(job, 10L, 1L, job.jobId() + 1, job.payload()))) {
            assertThat(f.worker.handle(changed).retryable()).isFalse();
        }
        assertThat(f.provider.requests).isEmpty();
        verifyNoInteractions(f.rows.files);
    }

    @Test
    void providerExpiryRejectionIsPermanentAndDoesNotChangeSource() {
        Fixture f = new Fixture(true);
        f.provider.expired = true;
        var submitted = f.service.submit(command(SIGNED, "expired", "first"));
        var result = f.worker.handle(f.rows.jobs.get(submitted.jobId()));
        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(f.provider.requests).extracting(OcrProvider.OcrProviderRequest::fileUrl).containsExactly(SIGNED.url());
        assertThat(f.rows.rows.get(submitted.recognitionId()).completedAt()).isNull();
    }

    private static AsyncJob task(AsyncJob original, Long tenant, Long app, Long id, Map<String, Object> payload) {
        return AsyncJob.create(tenant, app, id, original.requestedBy(), original.jobType(), original.bizType(), original.bizId(),
                payload, 3, original.idempotencyKey(), AsyncJobTriggerMode.THREAD, 0, null, "trace", OcrSubmissionRegressionTest.Fixture.NOW);
    }

    private static OcrUrlInput input(String url) { return new OcrUrlInput(URI.create(url), "image.png", "image/png", 100, 200); }
    private static io.saasforge.security.SecurityContext context(Long app, Long user) {
        return OcrSubmissionRegressionTest.command(app, user, "FILE-A", OcrRecognitionType.GENERAL_TEXT).context();
    }
    private static SubmitOcrRecognitionCommand command(OcrUrlInput input, String key, String provider) {
        return SubmitOcrRecognitionCommand.fromUrl(context(1L, 7001L), input, OcrRecognitionType.GENERAL_TEXT, key, provider);
    }

    private static final class Fixture {
        final RecordingProvider provider = new RecordingProvider();
        final OcrProviderRegistry providers = new OcrProviderRegistry(List.of(provider, OcrSubmissionRegressionTest.provider("second")), "first");
        final OcrSubmissionRegressionTest.Fixture rows = new OcrSubmissionRegressionTest.Fixture(providers);
        final OcrApplicationService service;
        final OcrAsyncJobHandler worker;
        Fixture(boolean encrypted) {
            when(rows.repository.findById(any(), any(), any())).thenAnswer(call -> Optional.ofNullable(rows.rows.get(call.getArgument(2)))
                    .filter(row -> row.tenantId().equals(call.getArgument(0)) && row.sourceAppId().equals(call.getArgument(1))));
            var cipher = encrypted ? new AesGcmCredentialCipher(Map.of("test-v1", new byte[32]), "test-v1", new SecureRandom()) : null;
            service = new OcrApplicationService(rows.repository, rows.jobService, new JsonMapper(),
                    Clock.fixed(OcrSubmissionRegressionTest.Fixture.NOW, ZoneOffset.UTC), rows.files, rows.transactions, 3,
                    providers, new OcrUrlSourceCodec(cipher));
            worker = new OcrAsyncJobHandler(rows.files, providers, service, app -> new AppContext(app, "app", "App", 0L));
        }
    }

    private static final class RecordingProvider implements OcrProvider {
        final List<OcrProviderRequest> requests = new ArrayList<>();
        boolean failOnce;
        boolean expired;
        @Override public String providerCode() { return "first"; }
        @Override public OcrProviderResult recognize(OcrProviderRequest request) {
            requests.add(request);
            if (failOnce) { failOnce = false; throw new ProviderException("RETRY", "temporary", true); }
            if (expired) throw new ProviderException("EXPIRED", "source expired", false);
            return new OcrProviderResult("url-result", null, List.of(), List.of(), List.of(), List.of());
        }
    }
}
