package io.saasforge.app.dataexchange.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.dataexchange.security.IamExportExecutionContextResolver;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.ResumableStepExecutor;
import io.saasforge.dataexchange.adapter.asynctask.DataExchangeExportAsyncJobHandler;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.ExportExecutionContextResolver;
import io.saasforge.dataexchange.application.port.SpreadsheetPort;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.dataexchange.autoconfigure.DataExchangeExportAutoConfiguration;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class DataExchangeExecutionContextConfigurationTest {
    @Test
    void declaredNativeDependenciesRegisterRealIamResolverAndExportHandler() {
        nativeRunner().withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class))
                .withBean(AppContextResolver.class, () -> mock(AppContextResolver.class))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(ExportExecutionContextResolver.class)
                            .hasSingleBean(DataExchangeExportAsyncJobHandler.class);
                    assertThat(context.getBean(ExportExecutionContextResolver.class)).isInstanceOf(IamExportExecutionContextResolver.class);
                });
    }

    @Test
    void missingAuthenticationDoesNotRegisterAReplacementExecutionIdentity() {
        nativeRunner().withBean(AppContextResolver.class, () -> mock(AppContextResolver.class))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ExportExecutionContextResolver.class)
                        .doesNotHaveBean(DataExchangeExportAsyncJobHandler.class));
    }

    @Test
    void defaultModuleRegistersResolverAndHandlerWhenActualPortsExist() {
        nativeRunner()
                .withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class))
                .withBean(AppContextResolver.class, () -> mock(AppContextResolver.class))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(ExportExecutionContextResolver.class)
                        .hasSingleBean(DataExchangeExportAsyncJobHandler.class));
    }

    private ApplicationContextRunner nativeRunner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataExchangeExecutionContextConfiguration.class, DataExchangeExportAutoConfiguration.class))

                .withBean(ExchangeTemplateRepository.class, () -> mock(ExchangeTemplateRepository.class))
                .withBean(ExchangeQueryRepository.class, () -> mock(ExchangeQueryRepository.class))
                .withBean(ExchangeDataSourceRepository.class, () -> mock(ExchangeDataSourceRepository.class))
                .withBean(PublishedExchangeQueryReadService.class, () -> mock(PublishedExchangeQueryReadService.class))
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .withBean(SpreadsheetPort.class, () -> mock(SpreadsheetPort.class))
                .withBean(ExchangeFilePort.class, () -> mock(ExchangeFilePort.class))
                .withBean(ResumableStepExecutor.class, () -> mock(ResumableStepExecutor.class))
                .withBean(DataExchangeProperties.class, DataExchangeProperties::new)
                .withBean(ObjectMapper.class, ObjectMapper::new);
    }
}
