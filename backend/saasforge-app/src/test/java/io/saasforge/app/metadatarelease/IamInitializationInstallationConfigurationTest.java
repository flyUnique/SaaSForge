package io.saasforge.app.metadatarelease;

import io.saasforge.iam.application.IamInitializationInstallationService;
import io.saasforge.iam.application.IamTenantAppInitializationService;
import io.saasforge.iam.autoconfigure.IamInitializationInstallationAutoConfiguration;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRepository;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class IamInitializationInstallationConfigurationTest {
    @Test void installationAutoConfigurationIsDiscoverableFromTheModule() {
        assertThat(org.springframework.boot.context.annotation.ImportCandidates.load(
                org.springframework.boot.autoconfigure.AutoConfiguration.class, getClass().getClassLoader()))
                .contains(IamInitializationInstallationAutoConfiguration.class.getName());
    }
    private final ApplicationContextRunner runner=new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(IamInitializationInstallationAutoConfiguration.class))
            .withBean(IamTenantAppInitializationRepository.class,()->mock(IamTenantAppInitializationRepository.class))
            .withBean(IamAccessRepository.class,()->mock(IamAccessRepository.class))
            .withBean(IamTenantAppInitializationService.class,()->mock(IamTenantAppInitializationService.class));
    @Test void namespaceFinalizerRequiresBothTheNativeJournalAndClock() {
        runner.withBean(Clock.class,Clock::systemUTC).run(context->assertThat(context).hasNotFailed().doesNotHaveBean(IamInitializationInstallationService.class));
        runner.withBean(NativeInstallationJournal.class,()->mock(NativeInstallationJournal.class)).run(context->assertThat(context).hasNotFailed().doesNotHaveBean(IamInitializationInstallationService.class));
        runner.withBean(NativeInstallationJournal.class,()->mock(NativeInstallationJournal.class)).withBean(Clock.class,Clock::systemUTC)
                .run(context->assertThat(context).hasNotFailed().hasSingleBean(IamInitializationInstallationService.class));
    }
    @Test void explicitNativeImplementationBacksOff() {
        var service=mock(IamInitializationInstallationService.class);
        runner.withBean(NativeInstallationJournal.class,()->mock(NativeInstallationJournal.class)).withBean(Clock.class,Clock::systemUTC)
                .withBean(IamInitializationInstallationService.class,()->service)
                .run(context->assertThat(context.getBean(IamInitializationInstallationService.class)).isSameAs(service));
    }
    @Test void installationIsRegisteredAfterTheRealJournalAutoConfiguration() {
        runner.withConfiguration(AutoConfigurations.of(
                        io.saasforge.metadatarelease.autoconfigure.NativeInstallationJournalAutoConfiguration.class))
                .withBean(org.springframework.jdbc.core.JdbcTemplate.class, () -> mock(org.springframework.jdbc.core.JdbcTemplate.class))
                .withBean(Clock.class, Clock::systemUTC)
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(NativeInstallationJournal.class)
                        .hasSingleBean(IamInitializationInstallationService.class));
    }
}
