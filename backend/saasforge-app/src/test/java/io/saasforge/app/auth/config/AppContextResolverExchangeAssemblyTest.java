package io.saasforge.app.auth.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.security.AppContextResolverConfiguration;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.template.SpreadsheetTemplateDefinitionValidator;
import io.saasforge.dataexchange.autoconfigure.DataExchangeRuntimeAutoConfiguration;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.port.FileRepository;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class AppContextResolverExchangeAssemblyTest {
    @Test
    void trustedAppResolutionIsReadyBeforeTheScopedFileBridgeAndWorkbookValidator() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                AppContextResolverConfiguration.class, DataExchangeRuntimeAutoConfiguration.class, io.saasforge.dataexchange.autoconfigure.DataExchangeApplicationAutoConfiguration.class,
                io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration.class))
                .withBean(IamAppRepository.class, () -> mock(IamAppRepository.class))
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(FileRepository.class, () -> mock(FileRepository.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)

                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(AppContextResolver.class)
                            .hasSingleBean(ExchangeFilePort.class).hasSingleBean(SpreadsheetTemplateDefinitionValidator.class);
                    verifyNoInteractions(context.getBean(IamAppRepository.class), context.getBean(FileRepository.class),
                            context.getBean(FileApplicationService.class));
                });
    }
}
