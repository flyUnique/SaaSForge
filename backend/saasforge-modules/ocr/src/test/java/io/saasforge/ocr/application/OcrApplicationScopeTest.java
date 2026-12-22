package io.saasforge.ocr.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognition;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrRecognitionRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OcrApplicationScopeTest {
    @Test
    void asyncCompletionPersistsTheFullLayoutInTheCorrectApp() {
        Fixture fixture = new Fixture();
        var submitted = fixture.service.submit(command(2L));
        var builder = new io.saasforge.ocr.adapter.provider.OcrLayoutBuilder("test", 100, 200, null);
        builder.field("value", "Example", 95, null, "/result/value");
        var result = new OcrProviderResult("r", "GENERAL_TEXT", List.of(), List.of(), List.of(), List.of(),
                builder.build(OcrRecognitionType.GENERAL_TEXT));
        fixture.service.completeRecognition(10L, 2L, submitted.recognitionId(), "test", result);
        String stored = fixture.records.get(submitted.recognitionId()).resultPayload();
        var mapper = new tools.jackson.databind.json.JsonMapper();
        assertThat(mapper.readValue(stored, OcrProviderResult.class)).isEqualTo(result);
        assertThat(fixture.records.get(submitted.recognitionId()).sourceAppId()).isEqualTo(2L);
        assertThatThrownBy(() -> fixture.service.completeRecognition(10L, 1L, submitted.recognitionId(), "test", result))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test
    void identicalTenantAndIdempotencyKeyRemainIndependentAcrossApps() {
        Fixture f = new Fixture();
        var first = f.service.submit(command(1L));
        var second = f.service.submit(command(2L));
        assertThat(first.recognitionId()).isNotEqualTo(second.recognitionId());
        assertThat(f.service.submit(command(1L)).recognitionId()).isEqualTo(first.recognitionId());
        assertThat(f.records).hasSize(2);
        f.service.completeRecognition(10L, 2L, second.recognitionId(), "test",
                new OcrProviderResult("req", null, List.of(), List.of(), List.of(), List.of()));
        assertThat(f.records.get(first.recognitionId()).completedAt()).isNull();
        assertThat(f.records.get(second.recognitionId()).completedAt()).isEqualTo(Fixture.NOW);
        assertThatThrownBy(() -> f.service.completeRecognition(10L, 1L, second.recognitionId(), "test",
                new OcrProviderResult("req", null, List.of(), List.of(), List.of(), List.of())))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("OCR recognition not found");
    }

    @Test
    void processingRequiresThePersistedAppJobFileAndRecognitionType() {
        Fixture f = new Fixture();
        var submission = f.service.submit(command(1L));
        f.service.requireRecognitionForProcessing(10L, 1L, submission.recognitionId(), submission.jobId(),
                "FILE", OcrRecognitionType.GENERAL_TEXT);
        assertThatThrownBy(() -> f.service.requireRecognitionForProcessing(10L, 2L, submission.recognitionId(),
                submission.jobId(), "FILE", OcrRecognitionType.GENERAL_TEXT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> f.service.requireRecognitionForProcessing(10L, 1L, submission.recognitionId(),
                submission.jobId(), "OTHER", OcrRecognitionType.GENERAL_TEXT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> f.service.requireRecognitionForProcessing(10L, 1L, submission.recognitionId(),
                submission.jobId() + 1, "FILE", OcrRecognitionType.GENERAL_TEXT)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void providerRoutesRemainIndependentForTheSameTenantAndIdempotencyKeyAcrossApps() {
        Fixture f = new Fixture();
        var firstRequest = command(1L);
        var secondRequest = command(2L);
        var first = f.service.submit(firstRequest);
        var second = f.service.submit(new SubmitOcrRecognitionCommand(secondRequest.context(), secondRequest.fileCode(),
                secondRequest.recognitionType(), secondRequest.idempotencyKey(), "other"));
        assertThat(f.service.providerCodeForProcessing(10L, 1L, first.recognitionId(), first.jobId(),
                "FILE", OcrRecognitionType.GENERAL_TEXT, "test")).isEqualTo("test");
        assertThat(f.service.providerCodeForProcessing(10L, 2L, second.recognitionId(), second.jobId(),
                "FILE", OcrRecognitionType.GENERAL_TEXT, "other")).isEqualTo("other");
        assertThatThrownBy(() -> f.service.providerCodeForProcessing(10L, 2L, first.recognitionId(), first.jobId(),
                "FILE", OcrRecognitionType.GENERAL_TEXT, "test")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> f.service.providerCodeForProcessing(11L, 1L, first.recognitionId(), first.jobId(),
                "FILE", OcrRecognitionType.GENERAL_TEXT, "test")).isInstanceOf(IllegalArgumentException.class);
    }

    private static SubmitOcrRecognitionCommand command(Long appId) {
        return new SubmitOcrRecognitionCommand(new SecurityContext(
                new TenantContext(10L, "tenant", "INTERNAL", "Tenant", 0L),
                new AppContext(appId, "app-" + appId, "App", 0L),
                new SecurityActor(PrincipalType.SYS_USER, 7001L, "User", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "trace"), "FILE", OcrRecognitionType.GENERAL_TEXT, "same-key");
    }

    private static final class Fixture {
        static final Instant NOW = Instant.parse("2026-10-01T00:00:00Z");
        final Map<Long, OcrRecognition> records = new HashMap<>();
        final OcrRecognitionRepository repository = mock(OcrRecognitionRepository.class);
        final AsyncJobService jobs = mock(AsyncJobService.class);
        final Map<Long, AsyncJob> jobRecords = new HashMap<>();
        final io.saasforge.file.application.FileApplicationService files = mock(io.saasforge.file.application.FileApplicationService.class);
        final OcrApplicationService service = new OcrApplicationService(repository, jobs, new tools.jackson.databind.json.JsonMapper(),
                Clock.fixed(NOW, ZoneOffset.UTC), files, new OcrSubmissionRegressionTest.SnapshotTransactions(records, jobRecords), 3,
                new OcrProviderRegistry(List.of(OcrSubmissionRegressionTest.provider("test"), OcrSubmissionRegressionTest.provider("other")), "test"));
        private io.saasforge.file.application.FileProcessingSource source(SecurityContext context, String code) {
            return new io.saasforge.file.application.FileProcessingSource(
                    new io.saasforge.file.application.InternalFileDescriptor(code, "file.png", "image/png", 4L, "a".repeat(64)),
                    9000L + context.appId(), new io.saasforge.file.application.ExpectedFileBinding("SOURCE", "owner", "INPUT"));
        }
        Fixture() {
            when(repository.findByIdempotencyKey(any(), any(), any())).thenAnswer(call -> records.values().stream()
                    .filter(row -> row.tenantId().equals(call.getArgument(0)) && row.sourceAppId().equals(call.getArgument(1))
                            && row.idempotencyKey().equals(call.getArgument(2))).findFirst());
            when(repository.findById(any(), any(), any())).thenAnswer(call -> Optional.ofNullable(records.get(call.getArgument(2)))
                    .filter(row -> row.tenantId().equals(call.getArgument(0)) && row.sourceAppId().equals(call.getArgument(1))));
            doAnswer(call -> { OcrRecognition row = call.getArgument(0); records.put(row.id(), row); return null; })
                    .when(repository).save(any());
            when(files.describeProcessingSource(any(), any(), any())).thenAnswer(call -> source(call.getArgument(0), call.getArgument(1)));
            when(files.describeProcessingSource(any(), any(), any(), any())).thenAnswer(call -> source(call.getArgument(0), call.getArgument(1)));
            when(jobs.findByIdempotencyKey(any(), any(), any(), any())).thenAnswer(call -> jobRecords.values().stream()
                    .filter(job -> job.tenantId().equals(call.getArgument(1)) && job.sourceAppId().equals(call.getArgument(2))
                            && job.idempotencyKey().equals(call.getArgument(3))).findFirst());
            AtomicLong id = new AtomicLong(8000);
            when(jobs.submit(any(), any())).thenAnswer(call -> {
                AsyncJob job = AsyncJob.create(call.getArgument(0), id.incrementAndGet(), call.getArgument(1), "trace", NOW);
                jobRecords.put(job.jobId(), job);
                return job;
            });
        }
    }
}
