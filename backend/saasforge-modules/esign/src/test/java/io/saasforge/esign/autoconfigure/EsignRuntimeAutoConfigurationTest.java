package io.saasforge.esign.autoconfigure;

import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.esign.adapter.file.FileModuleEsignFilePort;
import io.saasforge.esign.adapter.messaging.EsignArchiveSignedFileJobHandler;
import io.saasforge.esign.adapter.messaging.EsignPrepareFlowFailureHook;
import io.saasforge.esign.adapter.messaging.EsignPrepareFlowJobHandler;
import io.saasforge.esign.application.EsignCallbackApplicationService;
import io.saasforge.esign.application.EsignApplicationService;
import io.saasforge.esign.application.EsignDocumentConversionApplicationService;
import io.saasforge.esign.application.EsignProviderBindingApplicationService;
import io.saasforge.esign.application.EsignProviderBindingResolver;
import io.saasforge.esign.application.EsignProviderPreparationApplicationService;
import io.saasforge.esign.domain.EsignCallbackRecord;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.port.EsignCallbackRecordRepository;
import io.saasforge.esign.port.EsignBindingSubjectResolverPort;
import io.saasforge.esign.port.EsignDocumentProviderPort;
import io.saasforge.esign.port.EsignFilePort;
import io.saasforge.esign.port.EsignFlowRepository;
import io.saasforge.esign.port.EsignProviderCallback;
import io.saasforge.esign.port.EsignProviderCallbackRequest;
import io.saasforge.esign.port.EsignProviderCreatedFlow;
import io.saasforge.esign.port.EsignProviderPort;
import io.saasforge.esign.port.EsignProviderSealBindingRepository;
import io.saasforge.esign.port.EsignProviderSubjectBindingRepository;
import io.saasforge.esign.port.EsignProviderPrepareFlowCommand;
import io.saasforge.esign.port.EsignProviderPreparedSigner;
import io.saasforge.esign.port.EsignSignedFileDownload;
import io.saasforge.esign.port.EsignSignFieldRepository;
import io.saasforge.esign.port.EsignSignerRepository;
import io.saasforge.esign.support.FakeEsignFilePort;
import io.saasforge.esign.support.InMemoryEsignFlowRepository;
import io.saasforge.esign.support.InMemoryEsignSignFieldRepository;
import io.saasforge.esign.support.InMemoryEsignSignerRepository;
import io.saasforge.esign.support.RecordingAsyncJobRepository;
import io.saasforge.event.model.DomainEvent;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.port.FileRepository;
import io.saasforge.pdf.autoconfigure.PdfRuntimeAutoConfiguration;
import io.saasforge.pdf.port.PdfDocumentInspectionPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class EsignRuntimeAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    EsignProviderBindingResolverAutoConfiguration.class,
                    EsignRuntimeAutoConfiguration.class
            ));

    private static io.saasforge.asynctask.port.AsyncJobTrigger controlledThreadTrigger() {
        var trigger = org.mockito.Mockito.mock(io.saasforge.asynctask.port.AsyncJobTrigger.class);
        org.mockito.Mockito.when(trigger.supports(io.saasforge.asynctask.core.AsyncJobTriggerMode.THREAD))
                .thenReturn(true);
        return trigger;
    }

    @Test
    void assemblesProviderBindingsWithoutCentralAudit() {
        runner.withBean(Clock.class, Clock::systemUTC)
                .withBean(EsignProviderSubjectBindingRepository.class,
                        () -> mock(EsignProviderSubjectBindingRepository.class))
                .withBean(EsignProviderSealBindingRepository.class,
                        () -> mock(EsignProviderSealBindingRepository.class))
                .withBean(EsignBindingSubjectResolverPort.class, () -> (appId, type, subjectId) -> true)
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(EsignProviderBindingApplicationService.class));
    }

    @Test
    void registersApplicationServiceAndJobHandlersWhenRuntimeDependenciesAreAvailable() {
        runner
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(EsignFlowRepository.class, InMemoryEsignFlowRepository::new)
                .withBean(EsignSignerRepository.class, InMemoryEsignSignerRepository::new)
                .withBean(EsignSignFieldRepository.class, InMemoryEsignSignFieldRepository::new)
                .withBean(EsignCallbackRecordRepository.class, RecordingCallbackRecordRepository::new)
                .withBean(EsignProviderSubjectBindingRepository.class,
                        () -> mock(EsignProviderSubjectBindingRepository.class))
                .withBean(EsignProviderSealBindingRepository.class,
                        () -> mock(EsignProviderSealBindingRepository.class))
                .withBean(EsignBindingSubjectResolverPort.class, () -> (appId, type, subjectId) -> true)
                .withBean(EsignFilePort.class, FakeEsignFilePort::new)
                .withBean(AsyncJobRepository.class, RecordingAsyncJobRepository::new)
                .withBean(AsyncJobService.class, () -> new AsyncJobService(
                        new RecordingAsyncJobRepository(), () -> 1L, Clock.systemUTC(), controlledThreadTrigger()))
                .withBean(AsyncJobControlService.class, () -> mock(AsyncJobControlService.class))
                .withBean(EsignProviderPort.class, StubProviderPort::new)
                .withBean(EventPublisher.class, RecordingEventPublisher::new)
                .withBean(AppContextResolver.class, EsignRuntimeAutoConfigurationTest::appContextResolver)
                .run(context -> {
                    assertThat(context).hasSingleBean(EsignApplicationService.class);
                    assertThat(context).hasSingleBean(EsignProviderBindingResolver.class);
                    assertThat(context).hasSingleBean(EsignProviderBindingApplicationService.class);
                    assertThat(context).hasSingleBean(EsignProviderPreparationApplicationService.class);
                    assertThat(context).hasSingleBean(EsignCallbackApplicationService.class);
                    assertThat(context).hasSingleBean(EsignPrepareFlowJobHandler.class);
                    assertThat(context).hasSingleBean(EsignArchiveSignedFileJobHandler.class);
                    assertThat(context).hasSingleBean(EsignPrepareFlowFailureHook.class);
                });
    }

    @Test
    void registersDocumentConversionOnlyWhenAllExternalDependenciesExist() {
        runner
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(AsyncJobProgressService.class, () -> mock(AsyncJobProgressService.class))
                .withBean(EsignDocumentProviderPort.class, () -> mock(EsignDocumentProviderPort.class))
                .withBean(PdfDocumentInspectionPort.class, () -> mock(PdfDocumentInspectionPort.class))
                .run(context -> assertThat(context).hasSingleBean(EsignDocumentConversionApplicationService.class));

        runner
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(AsyncJobProgressService.class, () -> mock(AsyncJobProgressService.class))
                .withBean(EsignDocumentProviderPort.class, () -> mock(EsignDocumentProviderPort.class))
                .run(context -> assertThat(context)
                        .doesNotHaveBean(EsignDocumentConversionApplicationService.class));
    }

    @Test
    void registersDocumentConversionAfterPdfRuntimeProvidesInspectionPort() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        PdfRuntimeAutoConfiguration.class,
                        EsignRuntimeAutoConfiguration.class
                ))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(AsyncJobProgressService.class, () -> mock(AsyncJobProgressService.class))
                .withBean(EsignDocumentProviderPort.class, () -> mock(EsignDocumentProviderPort.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(PdfDocumentInspectionPort.class);
                    assertThat(context).hasSingleBean(EsignDocumentConversionApplicationService.class);
                });
    }

    @Test
    void registersRuntimeBeansWhenProviderAndFileAdapterComeFromAutoConfigurations() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        EsignProviderAutoConfiguration.class,
                        EsignFileAdapterAutoConfiguration.class,
                        EsignProviderBindingResolverAutoConfiguration.class,
                        EsignRuntimeAutoConfiguration.class
                ))
                .withPropertyValues(
                        "saasforge.esign.provider=esignbao",
                        "saasforge.esign.esignbao.base-url=https://esignbao.test",
                        "saasforge.esign.esignbao.app-id=test-app",
                        "saasforge.esign.esignbao.app-secret=test-secret"
                )
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(EsignFlowRepository.class, InMemoryEsignFlowRepository::new)
                .withBean(EsignSignerRepository.class, InMemoryEsignSignerRepository::new)
                .withBean(EsignSignFieldRepository.class, InMemoryEsignSignFieldRepository::new)
                .withBean(EsignCallbackRecordRepository.class, RecordingCallbackRecordRepository::new)
                .withBean(EsignProviderSubjectBindingRepository.class,
                        () -> mock(EsignProviderSubjectBindingRepository.class))
                .withBean(EsignProviderSealBindingRepository.class,
                        () -> mock(EsignProviderSealBindingRepository.class))
                .withBean(EsignBindingSubjectResolverPort.class, () -> (appId, type, subjectId) -> true)
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(FileRepository.class, () -> mock(FileRepository.class))
                .withBean(AsyncJobRepository.class, RecordingAsyncJobRepository::new)
                .withBean(AsyncJobService.class, () -> new AsyncJobService(
                        new RecordingAsyncJobRepository(), () -> 1L, Clock.systemUTC(), controlledThreadTrigger()))
                .withBean(AsyncJobControlService.class, () -> mock(AsyncJobControlService.class))
                .withBean(EventPublisher.class, RecordingEventPublisher::new)
                .withBean(AppContextResolver.class, EsignRuntimeAutoConfigurationTest::appContextResolver)
                .run(context -> {
                    assertThat(context).hasSingleBean(FileModuleEsignFilePort.class);
                    assertThat(context).hasSingleBean(EsignFilePort.class);
                    assertThat(context).hasSingleBean(EsignProviderPort.class);
                    assertThat(context).hasSingleBean(EsignApplicationService.class);
                    assertThat(context).hasSingleBean(EsignProviderBindingApplicationService.class);
                    assertThat(context).hasSingleBean(EsignProviderPreparationApplicationService.class);
                    assertThat(context).hasSingleBean(EsignCallbackApplicationService.class);
                    assertThat(context).hasSingleBean(EsignPrepareFlowJobHandler.class);
                    assertThat(context).hasSingleBean(EsignArchiveSignedFileJobHandler.class);
                    assertThat(context).hasSingleBean(EsignPrepareFlowFailureHook.class);
                });
    }

    @Test
    void registersFileModuleEsignFilePortWhenFileApplicationServiceIsAvailable() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(EsignFileAdapterAutoConfiguration.class))
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(FileRepository.class, () -> mock(FileRepository.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(FileModuleEsignFilePort.class);
                    assertThat(context).hasSingleBean(EsignFilePort.class);
                });
    }

    @Test
    void doesNotRegisterJobHandlersWithoutProvider() {
        runner
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(EsignFlowRepository.class, InMemoryEsignFlowRepository::new)
                .withBean(EsignFilePort.class, FakeEsignFilePort::new)
                .withBean(EventPublisher.class, RecordingEventPublisher::new)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(EsignCallbackApplicationService.class);
                    assertThat(context).doesNotHaveBean(EsignPrepareFlowJobHandler.class);
                    assertThat(context).doesNotHaveBean(EsignArchiveSignedFileJobHandler.class);
                });
    }

    @Test
    void doesNotRegisterCallbackOrFailureHookWithoutAppContextResolver() {
        runner
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(EsignFlowRepository.class, InMemoryEsignFlowRepository::new)
                .withBean(EsignSignerRepository.class, InMemoryEsignSignerRepository::new)
                .withBean(EsignCallbackRecordRepository.class, RecordingCallbackRecordRepository::new)
                .withBean(AsyncJobRepository.class, RecordingAsyncJobRepository::new)
                .withBean(AsyncJobService.class, () -> new AsyncJobService(
                        new RecordingAsyncJobRepository(), () -> 1L, Clock.systemUTC(), controlledThreadTrigger()))
                .withBean(EsignProviderPort.class, StubProviderPort::new)
                .withBean(EventPublisher.class, RecordingEventPublisher::new)
                .run(context -> {
                    assertThat(context).doesNotHaveBean(EsignCallbackApplicationService.class);
                    assertThat(context).doesNotHaveBean(EsignPrepareFlowFailureHook.class);
                });
    }

    private static AppContextResolver appContextResolver() {
        return appId -> new AppContext(1L, "app-one", "App One", 0L);
    }

    @Test
    void doesNotRegisterBindingManagementWithoutBusinessSubjectResolver() {
        runner.withBean(AppContextResolver.class, EsignRuntimeAutoConfigurationTest::appContextResolver)
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(EsignFlowRepository.class, InMemoryEsignFlowRepository::new)
                .withBean(EsignSignerRepository.class, InMemoryEsignSignerRepository::new)
                .withBean(EsignSignFieldRepository.class, InMemoryEsignSignFieldRepository::new)
                .withBean(EsignProviderSubjectBindingRepository.class,
                        () -> mock(EsignProviderSubjectBindingRepository.class))
                .withBean(EsignProviderSealBindingRepository.class,
                        () -> mock(EsignProviderSealBindingRepository.class))
                .withBean(EsignFilePort.class, FakeEsignFilePort::new)
                .withBean(AsyncJobRepository.class, RecordingAsyncJobRepository::new)
                .withBean(AsyncJobService.class, () -> new AsyncJobService(
                        new RecordingAsyncJobRepository(), () -> 1L, Clock.systemUTC(), controlledThreadTrigger()))
                .withBean(AsyncJobControlService.class, () -> mock(AsyncJobControlService.class))
                .withBean(EsignProviderPort.class, StubProviderPort::new)
                .withBean(EventPublisher.class, RecordingEventPublisher::new)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(EsignProviderBindingResolver.class);
                    assertThat(context).hasSingleBean(EsignApplicationService.class);
                    assertThat(context).doesNotHaveBean(EsignProviderBindingApplicationService.class);
                });
    }

    private static final class StubProviderPort implements EsignProviderPort {

        @Override
        public EsignProvider provider() {
            return EsignProvider.ESIGNBAO;
        }

        @Override
        public EsignProviderCreatedFlow createFlow(EsignProviderPrepareFlowCommand command) {
            throw new UnsupportedOperationException("not needed by auto-configuration tests");
        }

        @Override
        public EsignProviderPreparedSigner prepareSigner(String providerFlowId, EsignSigner signer) {
            throw new UnsupportedOperationException("not needed by auto-configuration tests");
        }

        @Override
        public EsignProviderCallback verifyAndParseCallback(EsignProviderCallbackRequest request) {
            throw new UnsupportedOperationException("not needed by auto-configuration tests");
        }

        @Override
        public EsignSignedFileDownload downloadSignedFile(long tenantId, String providerFlowId) {
            throw new UnsupportedOperationException("not needed by auto-configuration tests");
        }
    }

    private static final class RecordingCallbackRecordRepository implements EsignCallbackRecordRepository {

        @Override
        public Optional<EsignCallbackRecord> findByProviderEventId(EsignProvider provider, String providerEventId) {
            return Optional.empty();
        }

        @Override
        public EsignCallbackRecord save(EsignCallbackRecord record) {
            return record;
        }

        @Override
        public boolean insertIfAbsent(EsignCallbackRecord record) {
            return true;
        }
    }

    private static final class RecordingEventPublisher implements EventPublisher {

        @Override
        public EventEnvelope publish(DomainEvent event, EventContext context) {
            return new EventEnvelope(
                    "event-1",
                    event.eventType(),
                    event.schemaVersion(),
                    event.aggregateType(),
                    event.aggregateId(),
                    Instant.EPOCH,
                    event.payload(),
                    context.values()
            );
        }
    }
}
