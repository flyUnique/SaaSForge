package io.saasforge.ocr.autoconfigure;

import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.application.OcrProviderRegistry;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {OcrProviderAutoConfiguration.class, OcrRuntimeAutoConfiguration.class})
@ConditionalOnBean(OcrProviderRegistry.class)
@ConditionalOnProperty(prefix = "saasforge.ocr", name = "enabled", havingValue = "true")
public class OcrSynchronousRuntimeAutoConfiguration {

    @Bean
    SynchronousOcrRecognitionService synchronousOcrRecognitionService(OcrProviderRegistry providers,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.ocr.application.OcrExecutionProfileRegistry> profiles) {
        return new SynchronousOcrRecognitionService(providers, profiles.getIfAvailable(
                io.saasforge.ocr.application.OcrExecutionProfileRegistry::empty));
    }
}
