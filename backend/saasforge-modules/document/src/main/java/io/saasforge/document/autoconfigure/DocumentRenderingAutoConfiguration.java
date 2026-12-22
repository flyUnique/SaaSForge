package io.saasforge.document.autoconfigure;

import io.saasforge.document.application.DocumentFieldMappingService;
import io.saasforge.document.application.DocumentRenderApplicationService;
import io.saasforge.document.application.DocumentTemplateMappingResolver;
import io.saasforge.document.application.DocumentTemplateVariableExtractionService;
import io.saasforge.document.port.DocumentTemplateRenderer;
import io.saasforge.document.port.DocumentTemplateSourcePort;
import io.saasforge.document.port.DocumentTemplateVariableExtractor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = DocumentRuntimeAutoConfiguration.class)
public class DocumentRenderingAutoConfiguration {

    @Bean
    @ConditionalOnBean({DocumentTemplateMappingResolver.class, DocumentTemplateSourcePort.class})
    @ConditionalOnMissingBean(DocumentRenderApplicationService.class)
    public DocumentRenderApplicationService documentRenderApplicationService(
            DocumentTemplateMappingResolver mappingResolver,
            DocumentFieldMappingService fieldMappingService,
            DocumentTemplateSourcePort templateSource,
            ObjectProvider<DocumentTemplateRenderer> renderers
    ) {
        return new DocumentRenderApplicationService(
                mappingResolver,
                fieldMappingService,
                templateSource,
                renderers.orderedStream().toList()
        );
    }

    @Bean
    @ConditionalOnBean(DocumentTemplateSourcePort.class)
    @ConditionalOnMissingBean(DocumentTemplateVariableExtractionService.class)
    public DocumentTemplateVariableExtractionService documentTemplateVariableExtractionService(
            DocumentTemplateSourcePort templateSource,
            ObjectProvider<DocumentTemplateVariableExtractor> extractors
    ) {
        return new DocumentTemplateVariableExtractionService(
                templateSource,
                extractors.orderedStream().toList()
        );
    }
}
