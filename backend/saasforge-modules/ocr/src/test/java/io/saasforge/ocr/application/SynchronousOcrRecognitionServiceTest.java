package io.saasforge.ocr.application;

import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.ocr.domain.OcrField;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrProvider;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SynchronousOcrRecognitionServiceTest {

    @Test
    void resourceAdmissionSeesFinalDefaultRouteAndPropagatesWaitWithoutProviderAttempt() {
        var provider = new RecordingProvider("aliyun", result());
        var service = new SynchronousOcrRecognitionService(new OcrProviderRegistry(List.of(provider), "aliyun"));
        var waiting = new IllegalStateException("resource wait");
        assertThatThrownBy(() -> service.recognize(command("image/png", URI.create("https://files.example.test/input.png")),
                (resolved, profile, call) -> {
                    assertThat(resolved).isEqualTo("aliyun");
                    throw waiting;
                })).isSameAs(waiting);
        assertThat(provider.requests).isEmpty();
    }

    @Test
    void routesEachRequestIndependentlyAndPreservesDimensionsAndTheSelectedResult() {
        RecordingProvider first = new RecordingProvider("aliyun", result());
        OcrProviderResult secondResult = new OcrProviderResult("request-2", "PASSPORT", List.of(), List.of(), List.of(), List.of());
        RecordingProvider second = new RecordingProvider("volcengine", secondResult);
        SynchronousOcrRecognitionService service = new SynchronousOcrRecognitionService(
                new OcrProviderRegistry(List.of(first, second), "aliyun"));

        assertThat(service.recognize(new SynchronousOcrCommand(OcrRecognitionType.PASSPORT,
                URI.create("https://files.example.test/input.png"), "input.png", "image/png", 200, 100, "volcengine")))
                .isSameAs(secondResult);
        assertThat(second.requests).containsExactly(new OcrProvider.OcrProviderRequest(OcrRecognitionType.PASSPORT,
                URI.create("https://files.example.test/input.png"), "input.png", "image/png", 200, 100));
        assertThat(first.requests).isEmpty();

        assertThat(service.recognize(command("image/png", URI.create("https://files.example.test/default.png"))))
                .isEqualTo(result());
        assertThat(first.requests).hasSize(1);
        assertThat(second.requests).hasSize(1);
    }

    @Test
    void concurrentBusinessRequestsCannotChangeEachOthersProvider() throws Exception {
        RecordingProvider first = new RecordingProvider("aliyun", result());
        RecordingProvider second = new RecordingProvider("tencent", result());
        SynchronousOcrRecognitionService service = new SynchronousOcrRecognitionService(
                new OcrProviderRegistry(List.of(first, second), "aliyun"));
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<java.util.concurrent.Future<?>> tasks = new java.util.ArrayList<>();
            for (int index = 0; index < 40; index++) {
                String code = index % 2 == 0 ? "aliyun" : "tencent";
                String filename = code + "-" + index + ".png";
                tasks.add(executor.submit(() -> service.recognize(new SynchronousOcrCommand(
                        OcrRecognitionType.PASSPORT, URI.create("https://files.example.test/" + filename),
                        filename, "image/png", code))));
            }
            for (var task : tasks) {
                task.get();
            }
        }
        assertThat(first.requests).hasSize(20).allSatisfy(request -> assertThat(request.filename()).startsWith("aliyun-"));
        assertThat(second.requests).hasSize(20).allSatisfy(request -> assertThat(request.filename()).startsWith("tencent-"));
    }

    @Test
    void missingOrInvalidRouteMakesNoProviderCallWhenMultipleProvidersHaveNoDefault() {
        RecordingProvider first = new RecordingProvider("aliyun", result());
        RecordingProvider second = new RecordingProvider("tencent", result());
        SynchronousOcrRecognitionService service = new SynchronousOcrRecognitionService(
                new OcrProviderRegistry(List.of(first, second), null));
        for (String code : java.util.Arrays.asList(null, "", "unknown", "a/b")) {
            assertThatThrownBy(() -> service.recognize(new SynchronousOcrCommand(OcrRecognitionType.PASSPORT,
                    URI.create("https://files.example.test/input.png"), "input.png", "image/png", code)))
                    .isInstanceOf(OcrCapabilityException.class)
                    .satisfies(error -> assertThat(((OcrCapabilityException) error).retryable()).isFalse());
        }
        assertThat(first.requests).isEmpty();
        assertThat(second.requests).isEmpty();
    }

    @Test
    void explicitUnknownProviderMustNotFallBackToTheExistingProvider() {
        RecordingProvider provider = new RecordingProvider(result());
        SynchronousOcrRecognitionService service = new SynchronousOcrRecognitionService(provider);

        assertThatThrownBy(() -> service.recognize(new SynchronousOcrCommand(
                OcrRecognitionType.PASSPORT, URI.create("https://files.example.test/input.png"),
                "input.png", "image/png", "not-registered")))
                .isInstanceOf(OcrCapabilityException.class)
                .satisfies(error -> assertThat(((OcrCapabilityException) error).retryable()).isFalse());
        assertThat(provider.requests).isEmpty();
    }

    @Test
    void recognizesSupportedImageOnceWithTheOriginalRequestMetadata() {
        RecordingProvider provider = new RecordingProvider(result());
        SynchronousOcrRecognitionService service = new SynchronousOcrRecognitionService(provider);
        SynchronousOcrCommand command = command("image/png", URI.create("https://files.example.test/passport.png"));

        OcrProviderResult recognized = service.recognize(command);

        assertThat(recognized).isEqualTo(result());
        assertThat(provider.requests).containsExactly(new OcrProvider.OcrProviderRequest(
                OcrRecognitionType.PASSPORT,
                URI.create("https://files.example.test/passport.png"),
                "passport.png",
                "image/png"
        ));
    }

    @Test
    void acceptsLoopbackHttpUrlForLocalProviderTests() {
        RecordingProvider provider = new RecordingProvider(result());
        SynchronousOcrRecognitionService service = new SynchronousOcrRecognitionService(provider);

        service.recognize(command("image/jpeg", URI.create("http://127.0.0.1:8080/image.jpg")));

        assertThat(provider.requests).hasSize(1);
    }

    @Test
    void directUrlEntryAcceptsPublicHttpAndPreservesTheSelectedProviderAndSignedQuery() {
        RecordingProvider first = new RecordingProvider("aliyun", result());
        RecordingProvider second = new RecordingProvider("volcengine", result());
        var service = new SynchronousOcrRecognitionService(new OcrProviderRegistry(List.of(first, second), "aliyun"));
        URI source = URI.create("http://images.example.test/a%2Fb.png?token=a%2Bb&part=2&part=1");

        assertThat(service.recognizeUrl(new SynchronousOcrCommand(OcrRecognitionType.PASSPORT,
                source, "page.png", "image/png", 200, 100, "volcengine"))).isEqualTo(result());

        assertThat(first.requests).isEmpty();
        assertThat(second.requests).containsExactly(new OcrProvider.OcrProviderRequest(
                OcrRecognitionType.PASSPORT, source, "page.png", "image/png", 200, 100));
        assertThat(second.requests.getFirst().fileUrl().toString()).isEqualTo(source.toString());
        assertThatThrownBy(() -> service.recognize(new SynchronousOcrCommand(OcrRecognitionType.PASSPORT,
                source, "page.png", "image/png"))).isInstanceOf(OcrCapabilityException.class);
    }

    @Test
    void directUrlEntryRejectsInvalidSourcesAndMapsProviderFailuresWithoutLeakingTheUrl() {
        RecordingProvider provider = new RecordingProvider(result());
        var service = new SynchronousOcrRecognitionService(provider);
        for (String value : List.of("ftp://images.example.test/page.png", "https:page.png",
                "https://user:secret@images.example.test/page.png", "https://images.example.test/page.png#secret")) {
            assertThatThrownBy(() -> service.recognizeUrl(command("image/png", URI.create(value))))
                    .isInstanceOf(OcrCapabilityException.class)
                    .satisfies(error -> {
                        assertThat(((OcrCapabilityException) error).errorCode()).isEqualTo("OCR_SYNC_REQUEST_INVALID");
                        assertThat(((OcrCapabilityException) error).retryable()).isFalse();
                        assertThat(error.getMessage()).doesNotContain(value, "secret");
                    });
        }
        assertThat(provider.requests).isEmpty();
        var failed = new SynchronousOcrRecognitionService(new RecordingProvider(
                new ProviderException("HTTP_503", "secret source url", true)));
        assertThatThrownBy(() -> failed.recognizeUrl(command("image/png", URI.create("http://images.example.test/page.png?token=secret"))))
                .isInstanceOf(OcrCapabilityException.class).satisfies(error -> {
                    assertThat(((OcrCapabilityException) error).errorCode()).isEqualTo("OCR_PROVIDER_UNAVAILABLE");
                    assertThat(((OcrCapabilityException) error).retryable()).isTrue();
                    assertThat(error.getMessage()).doesNotContain("secret");
                });
    }

    @Test
    void synchronousCommandDebugDescriptionDoesNotDiscloseAccessUrls() {
        var command = command("image/png", URI.create("https://images.example.test/private.png?token=secret-value"));

        assertThat(command.toString()).contains("PASSPORT")
                .doesNotContain("images.example.test", "private.png", "token=", "secret-value");
    }

    @Test
    void rejectsNonHttpLoopbackUrlBeforeCallingProvider() {
        RecordingProvider provider = new RecordingProvider(result());
        SynchronousOcrRecognitionService service = new SynchronousOcrRecognitionService(provider);

        assertThatThrownBy(() -> service.recognize(command("image/jpeg", URI.create("ftp://localhost/input.jpg"))))
                .isInstanceOf(OcrCapabilityException.class)
                .extracting(error -> ((OcrCapabilityException) error).errorCode())
                .isEqualTo("OCR_SYNC_REQUEST_INVALID");
        assertThat(provider.requests).isEmpty();
    }

    @Test
    void rejectsStructurallyInvalidHttpsSourcesBeforeCallingProvider() {
        for (String value : List.of("https:input.png", "https:/input.png",
                "https://user:secret@files.example.test/input.png", "https://files.example.test/input.png#secret")) {
            RecordingProvider provider = new RecordingProvider(result());
            SynchronousOcrRecognitionService service = new SynchronousOcrRecognitionService(provider);

            assertThatThrownBy(() -> service.recognize(command("image/png", URI.create(value))))
                    .isInstanceOf(OcrCapabilityException.class)
                    .satisfies(error -> {
                        assertThat(((OcrCapabilityException) error).errorCode()).isEqualTo("OCR_SYNC_REQUEST_INVALID");
                        assertThat(((OcrCapabilityException) error).retryable()).isFalse();
                        assertThat(error.getMessage()).doesNotContain(value, "secret");
                    });
            assertThat(provider.requests).isEmpty();
        }
    }

    @Test
    void rejectsUnsupportedInputBeforeCallingProvider() {
        for (SynchronousOcrCommand command : List.of(
                command("application/pdf", URI.create("https://files.example.test/input.pdf")),
                command("application/octet-stream", URI.create("https://files.example.test/input.bin")),
                command("image/jpeg", URI.create("http://files.example.test/input.jpg")),
                new SynchronousOcrCommand(OcrRecognitionType.PASSPORT, URI.create("https://files.example.test/input.jpg"), " ", "image/jpeg"),
                new SynchronousOcrCommand(null, URI.create("https://files.example.test/input.jpg"), "input.jpg", "image/jpeg")
        )) {
            RecordingProvider provider = new RecordingProvider(result());
            SynchronousOcrRecognitionService service = new SynchronousOcrRecognitionService(provider);

            assertThatThrownBy(() -> service.recognize(command))
                    .isInstanceOf(OcrCapabilityException.class)
                    .extracting(error -> ((OcrCapabilityException) error).retryable())
                    .isEqualTo(false);
            assertThat(provider.requests).isEmpty();
        }
    }

    @Test
    void mapsProvider429And5xxFailuresToRetryableSafeCapabilityErrors() {
        for (String providerErrorCode : List.of("CUSTOM_HTTP_429", "CUSTOM_HTTP_503")) {
            RecordingProvider provider = new RecordingProvider(
                    new ProviderException(providerErrorCode, "provider body: passport number 1234", true)
            );
            SynchronousOcrRecognitionService service = new SynchronousOcrRecognitionService(provider);

            assertThatThrownBy(() -> service.recognize(command("image/webp", URI.create("https://files.example.test/input.webp"))))
                    .isInstanceOf(OcrCapabilityException.class)
                    .satisfies(error -> {
                        OcrCapabilityException capabilityError = (OcrCapabilityException) error;
                        assertThat(capabilityError.errorCode()).isEqualTo("OCR_PROVIDER_UNAVAILABLE");
                        assertThat(capabilityError.retryable()).isTrue();
                        assertThat(capabilityError.getMessage()).doesNotContain("passport number 1234");
                    });
        }
    }

    @Test
    void mapsPermanentProviderFailureAndMalformedOutputToNonRetryableSafeCapabilityErrors() {
        RecordingProvider permanentProvider = new RecordingProvider(
                new ProviderException("CUSTOM_HTTP_400", "provider body: secret document content", false)
        );
        SynchronousOcrRecognitionService permanentService = new SynchronousOcrRecognitionService(permanentProvider);

        assertThatThrownBy(() -> permanentService.recognize(command("image/jpeg", URI.create("https://files.example.test/input.jpg"))))
                .isInstanceOf(OcrCapabilityException.class)
                .satisfies(error -> {
                    OcrCapabilityException capabilityError = (OcrCapabilityException) error;
                    assertThat(capabilityError.errorCode()).isEqualTo("OCR_PROVIDER_REJECTED");
                    assertThat(capabilityError.retryable()).isFalse();
                    assertThat(capabilityError.getMessage()).doesNotContain("secret document content");
                });

        RecordingProvider malformedProvider = new RecordingProvider((OcrProviderResult) null);
        SynchronousOcrRecognitionService malformedService = new SynchronousOcrRecognitionService(malformedProvider);

        assertThatThrownBy(() -> malformedService.recognize(command("image/jpeg", URI.create("https://files.example.test/input.jpg"))))
                .isInstanceOf(OcrCapabilityException.class)
                .satisfies(error -> {
                    OcrCapabilityException capabilityError = (OcrCapabilityException) error;
                    assertThat(capabilityError.errorCode()).isEqualTo("OCR_PROVIDER_RESPONSE_INVALID");
                    assertThat(capabilityError.retryable()).isFalse();
                });
    }

    @Test
    void rejectsOversizedProviderCollectionsAsMalformedOutput() {
        OcrProviderResult oversized = new OcrProviderResult(
                "request-1",
                "PASSPORT",
                java.util.Collections.nCopies(10_001, new OcrField("name", "Ada", 0.99)),
                List.of(),
                List.of(),
                List.of()
        );
        SynchronousOcrRecognitionService service = new SynchronousOcrRecognitionService(new RecordingProvider(oversized));

        assertThatThrownBy(() -> service.recognize(command("image/jpeg", URI.create("https://files.example.test/input.jpg"))))
                .isInstanceOf(OcrCapabilityException.class)
                .satisfies(error -> {
                    OcrCapabilityException capabilityError = (OcrCapabilityException) error;
                    assertThat(capabilityError.errorCode()).isEqualTo("OCR_PROVIDER_RESPONSE_INVALID");
                    assertThat(capabilityError.retryable()).isFalse();
                });
    }

    private static SynchronousOcrCommand command(String contentType, URI fileUrl) {
        return new SynchronousOcrCommand(OcrRecognitionType.PASSPORT, fileUrl, "passport.png", contentType);
    }

    private static OcrProviderResult result() {
        return new OcrProviderResult("request-1", "PASSPORT", List.of(new OcrField("name", "Ada", 0.99)), List.of(), List.of(), List.of());
    }

    private static final class RecordingProvider implements OcrProvider {
        private final OcrProviderResult result;
        private final RuntimeException exception;
        private final String code;
        private final List<OcrProviderRequest> requests = new java.util.concurrent.CopyOnWriteArrayList<>();

        private RecordingProvider(OcrProviderResult result) {
            this("test-provider", result);
        }

        private RecordingProvider(String code, OcrProviderResult result) {
            this.code = code;
            this.result = result;
            this.exception = null;
        }

        private RecordingProvider(RuntimeException exception) {
            this.code = "test-provider";
            this.result = null;
            this.exception = exception;
        }

        @Override
        public String providerCode() {
            return code;
        }

        @Override
        public OcrProviderResult recognize(OcrProviderRequest request) {
            requests.add(request);
            if (exception != null) {
                throw exception;
            }
            return result;
        }
    }
}
