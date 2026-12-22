package io.saasforge.dataexchange.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.port.ExchangeTemplateDefinitionValidator;
import io.saasforge.dataexchange.application.template.DirectWriteTemplateDefinitionValidator;
import io.saasforge.dataexchange.application.template.SpreadsheetTemplateDefinitionValidator;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class DataExchangeDefaultCapabilitiesAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    DataExchangeRuntimeAutoConfiguration.class,
                    DataExchangeApplicationAutoConfiguration.class))
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(AppContextResolver.class,
                    () -> id -> new AppContext(id, "app-" + id, "App", 0L));

    @Test
    void spreadsheetValidationUsesActualFilePortWithoutModuleConfiguration() {
        runner.withBean(ExchangeFilePort.class, () -> mock(ExchangeFilePort.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(SpreadsheetTemplateDefinitionValidator.class);
                    assertThat(context.getBean(ExchangeTemplateDefinitionValidator.class))
                            .isInstanceOf(SpreadsheetTemplateDefinitionValidator.class);
                    assertThat(context).doesNotHaveBean(DirectWriteTemplateDefinitionValidator.class);
                });
    }

    @Test
    void directWriteValidationRemainsAvailableWithoutFilePort() {
        runner.run(context -> assertThat(context).hasNotFailed()
                .hasSingleBean(DirectWriteTemplateDefinitionValidator.class)
                .doesNotHaveBean(SpreadsheetTemplateDefinitionValidator.class));
    }

    @Test
    void customValidationOverridesBothDefaultImplementations() {
        var custom = mock(ExchangeTemplateDefinitionValidator.class);
        runner.withBean(ExchangeFilePort.class, () -> mock(ExchangeFilePort.class))
                .withBean(ExchangeTemplateDefinitionValidator.class, () -> custom)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(ExchangeTemplateDefinitionValidator.class)).isSameAs(custom);
                    assertThat(context).doesNotHaveBean(SpreadsheetTemplateDefinitionValidator.class);
                    assertThat(context).doesNotHaveBean(DirectWriteTemplateDefinitionValidator.class);
                });
    }

    @Test
    void approvalUsesTheDefaultValidatorWithAllRepositoriesAvailable() {
        approvalRunner().run(context -> assertThat(context).hasNotFailed()
                .hasSingleBean(io.saasforge.dataexchange.application.common.ExchangeApprovalService.class)
                .hasSingleBean(DirectWriteTemplateDefinitionValidator.class));
    }

    @Test
    void approvalAcceptsAReplacementValidator() {
        var custom = mock(ExchangeTemplateDefinitionValidator.class);
        approvalRunner().withBean(ExchangeTemplateDefinitionValidator.class, () -> custom)
                .run(context -> {
                    assertThat(context).hasNotFailed()
                            .hasSingleBean(io.saasforge.dataexchange.application.common.ExchangeApprovalService.class);
                    assertThat(context.getBean(ExchangeTemplateDefinitionValidator.class)).isSameAs(custom);
                    assertThat(context).doesNotHaveBean(DirectWriteTemplateDefinitionValidator.class);
                });
    }

    @Test
    void approvalBacksOffWithoutRepositoriesEvenThoughValidationIsAvailable() {
        runner.run(context -> assertThat(context).hasNotFailed()
                .hasSingleBean(ExchangeTemplateDefinitionValidator.class)
                .doesNotHaveBean(io.saasforge.dataexchange.application.common.ExchangeApprovalService.class));
    }

    private ApplicationContextRunner approvalRunner() {
        return runner
                .withBean(io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository.class,
                        () -> mock(io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository.class))
                .withBean(io.saasforge.dataexchange.application.port.ExchangeQueryRepository.class,
                        () -> mock(io.saasforge.dataexchange.application.port.ExchangeQueryRepository.class))
                .withBean(io.saasforge.dataexchange.application.port.ExchangeTemplateRepository.class,
                        () -> mock(io.saasforge.dataexchange.application.port.ExchangeTemplateRepository.class));
    }
}
