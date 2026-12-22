package io.saasforge.ocr.autoconfigure;

import io.saasforge.asynctask.adapter.trigger.SpringTransactionAwareAsyncJobTrigger;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileProcessingSource;
import io.saasforge.file.application.InternalFileDescriptor;
import io.saasforge.ocr.application.OcrApplicationService;
import io.saasforge.ocr.application.OcrProviderRegistry;
import io.saasforge.ocr.application.SubmitOcrRecognitionCommand;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.port.OcrProvider;
import io.saasforge.ocr.port.OcrRecognitionRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OcrSubmissionAutoConfigurationTest {
    @Test
    void configuredAttemptLimitReachesTransactionalSubmission() {
        var captured = new AtomicReference<AsyncJob>();
        var transactionObserved = new AtomicReference<Boolean>();
        var repository = mock(OcrRecognitionRepository.class);
        var jobs = mock(AsyncJobRepository.class);
        doAnswer(call -> { captured.set(call.getArgument(0)); return null; }).when(jobs).insert(any());
        var files = mock(FileApplicationService.class);
        when(files.describeProcessingSource(any(), any(), any())).thenAnswer(call -> {
            transactionObserved.set(TransactionSynchronizationManager.isActualTransactionActive());
            return new FileProcessingSource(new InternalFileDescriptor("FILE", "input.png", "image/png", 4L, "a".repeat(64)),
                    9001L, new ExpectedFileBinding("SOURCE", "owner", "INPUT"));
        });
        var clock = Clock.systemUTC();
        var service = new AsyncJobService(jobs, () -> 8001L, clock, new SpringTransactionAwareAsyncJobTrigger(new AsyncJobTrigger() {
            @Override public boolean supports(AsyncJobTriggerMode mode) { return mode == AsyncJobTriggerMode.THREAD; }
            @Override public void trigger(AsyncJob job) { }
        }));
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(OcrRuntimeAutoConfiguration.class))
                .withBean(OcrRecognitionRepository.class, () -> repository)
                .withBean(AsyncJobService.class, () -> service)
                .withBean(FileApplicationService.class, () -> files)
                .withBean(PlatformTransactionManager.class, LocalTransactions::new)
                .withBean(ObjectMapper.class, JsonMapper::new)
                .withBean(Clock.class, () -> clock)
                .withBean(OcrProviderRegistry.class, () -> new OcrProviderRegistry(List.of(provider()), null))
                .withPropertyValues("saasforge.ocr.enabled=true", "saasforge.ocr.max-attempts=7")
                .run(context -> {
                    assertThat(context).hasSingleBean(OcrApplicationService.class);
                    context.getBean(OcrApplicationService.class).submit(new SubmitOcrRecognitionCommand(new SecurityContext(
                            new TenantContext(10L, "tenant", "INTERNAL", "Tenant", 0L), new AppContext(1L, "app", "App", 0L),
                            new SecurityActor(PrincipalType.SYS_USER, 7001L, "User", "INTERNAL"), Set.of(), Set.of(), List.of(), "trace"),
                            "FILE", OcrRecognitionType.GENERAL_TEXT, "configuration-key"));
                    assertThat(captured.get().maxAttempts()).isEqualTo(7);
                    assertThat(transactionObserved.get()).isTrue();
                });
    }

    private static OcrProvider provider() {
        return new OcrProvider() {
            @Override public String providerCode() { return "test"; }
            @Override public OcrProviderResult recognize(OcrProviderRequest request) {
                throw new AssertionError("Submission must not invoke the remote OCR provider");
            }
        };
    }

    private static final class LocalTransactions extends AbstractPlatformTransactionManager {
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object transaction, TransactionDefinition definition) { }
        @Override protected void doCommit(DefaultTransactionStatus status) { }
        @Override protected void doRollback(DefaultTransactionStatus status) { }
    }
}
