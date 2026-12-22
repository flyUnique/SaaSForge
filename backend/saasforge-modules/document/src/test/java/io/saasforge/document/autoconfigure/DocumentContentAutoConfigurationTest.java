package io.saasforge.document.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.document.application.DocumentTemplateContentCodec;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class DocumentContentAutoConfigurationTest {
    @Test void contentCodecDoesNotDependOnAuthoringRepositoriesOrPublicationServices() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(DocumentContentAutoConfiguration.class))
                .withBean(ObjectMapper.class, ObjectMapper::new).run(context -> assertThat(context).hasNotFailed().hasSingleBean(DocumentTemplateContentCodec.class));
    }
    @Test void missingJsonMechanismDoesNotProduceABrokenCodecBean() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(DocumentContentAutoConfiguration.class))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(DocumentTemplateContentCodec.class));
    }
}
