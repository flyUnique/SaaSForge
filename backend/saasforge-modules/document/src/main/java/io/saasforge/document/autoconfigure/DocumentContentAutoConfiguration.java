package io.saasforge.document.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.document.application.DocumentTemplateContentCodec;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** Atomic content encoding is independent from authoring and publication availability. */
@AutoConfiguration(afterName = "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration",
        before = {DocumentPublicationAutoConfiguration.class, DocumentRuntimeAutoConfiguration.class, DocumentInstallationServicesAutoConfiguration.class})
@ConditionalOnBean(ObjectMapper.class)
public class DocumentContentAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    DocumentTemplateContentCodec documentTemplateContentCodec(ObjectMapper json) { return new DocumentTemplateContentCodec(json); }
}
