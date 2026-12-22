package io.saasforge.esign.autoconfigure;

import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.esign.application.EsignApplicationService;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.port.EsignFilePort;
import io.saasforge.esign.port.EsignFlowRepository;
import io.saasforge.esign.port.EsignProviderPort;
import io.saasforge.esign.port.EsignProviderSealBindingRepository;
import io.saasforge.esign.port.EsignProviderSubjectBindingRepository;
import io.saasforge.esign.port.EsignSignFieldRepository;
import io.saasforge.esign.port.EsignSignerRepository;
import io.saasforge.esign.support.FakeEsignFilePort;
import io.saasforge.esign.support.InMemoryEsignFlowRepository;
import io.saasforge.esign.support.InMemoryEsignSignFieldRepository;
import io.saasforge.esign.support.InMemoryEsignSignerRepository;
import io.saasforge.esign.support.RecordingAsyncJobRepository;
import io.saasforge.event.publisher.EventPublisher;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EsignAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    EsignPersistenceAutoConfiguration.class,
                    EsignProviderBindingResolverAutoConfiguration.class,
                    EsignProviderAutoConfiguration.class,
                    EsignFileAdapterAutoConfiguration.class,
                    EsignRuntimeAutoConfiguration.class
            ));

    private static io.saasforge.asynctask.port.AsyncJobTrigger controlledThreadTrigger() {
        var trigger = org.mockito.Mockito.mock(io.saasforge.asynctask.port.AsyncJobTrigger.class);
        org.mockito.Mockito.when(trigger.supports(io.saasforge.asynctask.core.AsyncJobTriggerMode.THREAD))
                .thenReturn(true);
        return trigger;
    }

    @Test
    void loadsEmptyEsignAutoConfigurations() {
        runner.run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void registersApplicationServiceWhenItsRuntimeDependenciesAreAvailable() {
        runner
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(io.saasforge.security.AppContextResolver.class, () -> appId ->
                        new io.saasforge.security.AppContext(appId, "app-one", "App One", 0L))
                .withBean(EsignFlowRepository.class, InMemoryEsignFlowRepository::new)
                .withBean(EsignSignerRepository.class, InMemoryEsignSignerRepository::new)
                .withBean(EsignSignFieldRepository.class, InMemoryEsignSignFieldRepository::new)
                .withBean(EsignProviderSubjectBindingRepository.class,
                        () -> org.mockito.Mockito.mock(EsignProviderSubjectBindingRepository.class))
                .withBean(EsignProviderSealBindingRepository.class,
                        () -> org.mockito.Mockito.mock(EsignProviderSealBindingRepository.class))
                .withBean(EsignFilePort.class, FakeEsignFilePort::new)
                .withBean(AsyncJobService.class, () -> new AsyncJobService(
                        new RecordingAsyncJobRepository(), () -> 1L, Clock.systemUTC(), controlledThreadTrigger()))
                .withBean(AsyncJobControlService.class, () -> mock(AsyncJobControlService.class))
                .withBean(EsignProviderPort.class, EsignAutoConfigurationTest::providerPort)
                .withBean(EventPublisher.class, () -> mock(EventPublisher.class))
                .run(context -> assertThat(context).hasSingleBean(EsignApplicationService.class));
    }

    private static EsignProviderPort providerPort() {
        EsignProviderPort providerPort = mock(EsignProviderPort.class);
        when(providerPort.provider()).thenReturn(EsignProvider.ESIGNBAO);
        return providerPort;
    }
}
