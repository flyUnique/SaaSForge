package io.saasforge.ocr.application;

import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrProvider;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OcrExecutionProfileFlowTest {
    @Test
    void synchronousProfileOverridesOnlyWhitelistedOptionsAndRejectsProviderConflict() {
        var observed = new AtomicReference<OcrProvider.OcrProviderRequest>();
        OcrProvider provider = new OcrProvider() {
            @Override public String providerCode() { return "huawei"; }
            @Override public OcrProviderResult recognize(OcrProviderRequest request) {
                observed.set(request);
                return new OcrProviderResult("r", "GENERAL_TEXT", List.of(), List.of(), List.of(), List.of());
            }
        };
        var profiles = profiles("GENERAL_TEXT");
        var frozen = profiles.freeze(1L, new OcrProfileSelection("text", "v1"));
        var service = new SynchronousOcrRecognitionService(new OcrProviderRegistry(List.of(provider), null), profiles);
        service.recognize(new SynchronousOcrCommand(OcrRecognitionType.GENERAL_TEXT, URI.create("https://files.test/input.png"),
                "input.png", "image/png", 100, 50, null, frozen));
        assertThat(observed.get().executionProfile()).isEqualTo(frozen);
        assertThatThrownBy(() -> service.recognize(new SynchronousOcrCommand(OcrRecognitionType.GENERAL_TEXT,
                URI.create("https://files.test/input.png"), "input.png", "image/png", null, null, "local", frozen)))
                .isInstanceOf(OcrCapabilityException.class);
    }

    @Test
    void asyncSubmissionPersistsExactProfileAndBindsTaskDigestAndRetryToItsSnapshot() {
        var fixture = new OcrSubmissionRegressionTest.Fixture();
        var providers = new OcrProviderRegistry(List.of(OcrSubmissionRegressionTest.provider("huawei")), null);
        var service = service(fixture, providers, profiles("GENERAL_TEXT"));
        var old = OcrSubmissionRegressionTest.command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT);
        var command = new SubmitOcrRecognitionCommand(old.context(), old.fileCode(), old.recognitionType(),
                old.idempotencyKey(), null, null, new OcrProfileSelection("text", "v1"));
        var accepted = service.submit(command);
        var row = fixture.rows.get(accepted.recognitionId());
        assertThat(row.executionProfilePayload()).contains("GENERAL_TEXT", "digest");
        var payload = OcrRecognitionJobPayload.from(fixture.jobs.get(accepted.jobId()).payload());
        var frozen = service.executionProfileForProcessing(10L, 1L, row.id(), accepted.jobId(), payload.executionProfileDigest());
        assertThat(frozen.options()).containsEntry("operation", "GENERAL_TEXT");
        assertThat(payload.executionProfileDigest()).isEqualTo(frozen.digest());
        assertThat(row.withAsyncJobId(accepted.jobId(), OcrSubmissionRegressionTest.Fixture.NOW).executionProfilePayload())
                .isEqualTo(row.executionProfilePayload());
        assertThat(service.submit(command).reusedExisting()).isTrue();
        assertThatThrownBy(() -> service.executionProfileForProcessing(10L, 1L, row.id(), accepted.jobId(), "a".repeat(64)))
                .isInstanceOf(IllegalArgumentException.class);
        var changed = service(fixture, providers, profiles("BANK_RECEIPT"));
        assertThatThrownBy(() -> changed.executionProfileForProcessing(10L, 1L, row.id(), accepted.jobId(), frozen.digest()))
                .isInstanceOf(OcrCapabilityException.class);
        assertThat(fixture.rows.get(row.id()).executionProfilePayload()).isEqualTo(row.executionProfilePayload());
    }

    private static OcrApplicationService service(OcrSubmissionRegressionTest.Fixture f, OcrProviderRegistry providers,
            OcrExecutionProfileRegistry profiles) {
        return new OcrApplicationService(f.repository, f.jobService, new JsonMapper(),
                Clock.fixed(OcrSubmissionRegressionTest.Fixture.NOW, ZoneOffset.UTC), f.files, f.transactions, 7,
                providers, new OcrUrlSourceCodec(null), profiles);
    }

    private static OcrExecutionProfileRegistry profiles(String operation) {
        return new OcrExecutionProfileRegistry(List.of(new OcrExecutionProfileRegistry.RegisteredProfile(1L,
                "text", "v1", "huawei", Map.of("operation", operation), true)));
    }
}
