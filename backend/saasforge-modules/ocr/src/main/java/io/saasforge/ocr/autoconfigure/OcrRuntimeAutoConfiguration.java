package io.saasforge.ocr.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration;
import io.saasforge.ocr.adapter.asynctask.OcrAsyncJobHandler;
import io.saasforge.ocr.application.OcrApplicationService;
import io.saasforge.ocr.application.OcrProviderRegistry;
import io.saasforge.ocr.application.OcrUrlSourceCodec;
import io.saasforge.ocr.port.OcrRecognitionRepository;
import io.saasforge.security.AppContextResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;

@AutoConfiguration(after = {OcrProviderAutoConfiguration.class, OcrPersistenceAutoConfiguration.class,
        AsyncTaskRuntimeAutoConfiguration.class, FileRuntimeAutoConfiguration.class})
@EnableConfigurationProperties(OcrProperties.class)
@ConditionalOnProperty(prefix = "saasforge.ocr", name = "enabled", havingValue = "true")
@ConditionalOnBean({OcrRecognitionRepository.class, AsyncJobService.class,
        PlatformTransactionManager.class, OcrProviderRegistry.class})
public class OcrRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(OcrApplicationService.class)
    OcrApplicationService ocrApplicationService(OcrRecognitionRepository repository, AsyncJobService jobs,
            ObjectMapper mapper, Clock clock, ObjectProvider<FileApplicationService> files, PlatformTransactionManager transactionManager,
            OcrProperties properties, OcrProviderRegistry providers,
            ObjectProvider<io.saasforge.ocr.application.OcrExecutionProfileRegistry> profiles) {
        return new OcrApplicationService(repository, jobs, mapper, clock, files.getIfAvailable(), transactionManager,
                properties.getMaxAttempts(), providers, new OcrUrlSourceCodec(properties.getUrlCredentials().credentialCipher()),
                profiles.getIfAvailable(io.saasforge.ocr.application.OcrExecutionProfileRegistry::empty));
    }

    @Bean
    @ConditionalOnBean(AppContextResolver.class)
    @ConditionalOnMissingBean(OcrAsyncJobHandler.class)
    OcrAsyncJobHandler ocrAsyncJobHandler(ObjectProvider<FileApplicationService> files, OcrProviderRegistry providers,
            OcrApplicationService service, AppContextResolver appContextResolver) {
        return new OcrAsyncJobHandler(files.getIfAvailable(), providers, service, appContextResolver);
    }
}
