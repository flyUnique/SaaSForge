package io.saasforge.document.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.document.DocumentProperties;
import io.saasforge.document.adapter.docx.DocxTextDocumentTemplateRenderer;
import io.saasforge.document.adapter.docx.PoiDocxTextTemplateRenderAdapter;
import io.saasforge.document.adapter.docx.PoiDocxTextTemplateVariableExtractor;
import io.saasforge.document.adapter.file.FileAssetDocumentTemplateSource;
import io.saasforge.document.application.CompositeDocumentTemplateMappingResolver;
import io.saasforge.document.application.DocumentFieldMappingService;
import io.saasforge.document.application.DocumentRenderApplicationService;
import io.saasforge.document.application.DocumentTemplateManagementApplicationService;
import io.saasforge.document.application.DocumentTemplateMappingResolver;
import io.saasforge.document.port.DocumentTemplateMappingRepository;
import io.saasforge.document.port.DocumentTemplateRenderer;
import io.saasforge.document.port.DocumentTemplateRepository;
import io.saasforge.document.port.DocumentTemplateSourcePort;
import io.saasforge.document.port.DocumentTemplateVariableExtractor;
import io.saasforge.document.port.DocxTextTemplateRenderPort;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration;
import io.saasforge.security.AuthorizationPort;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(
        after = {
                FileRuntimeAutoConfiguration.class,
                DocumentPersistenceAutoConfiguration.class,
                DocumentPublicationAutoConfiguration.class,
                DocumentContentAutoConfiguration.class
        },
        afterName = "io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration"
)
@ConditionalOnClass(DocumentRenderApplicationService.class)
@EnableConfigurationProperties(DocumentProperties.class)
public class DocumentRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnBean(io.saasforge.document.port.DocumentTemplateRevisionRepository.class)
    @ConditionalOnMissingBean(io.saasforge.document.application.DocumentTemplateFileMutationGuard.class)
    public io.saasforge.document.application.DocumentTemplateFileMutationGuard documentTemplateFileMutationGuard(
            io.saasforge.document.port.DocumentTemplateRevisionRepository revisions) {
        return new io.saasforge.document.application.DocumentTemplateFileMutationGuard(revisions);
    }

    @Bean
    @ConditionalOnClass(XWPFDocument.class)
    @ConditionalOnMissingBean(DocxTextTemplateRenderPort.class)
    public DocxTextTemplateRenderPort docxTextTemplateRenderPort() {
        return new PoiDocxTextTemplateRenderAdapter();
    }

    @Bean
    @ConditionalOnMissingBean(name = "docxTextDocumentTemplateRenderer")
    public DocumentTemplateRenderer docxTextDocumentTemplateRenderer(
            DocxTextTemplateRenderPort docxTextTemplateRenderPort
    ) {
        return new DocxTextDocumentTemplateRenderer(docxTextTemplateRenderPort);
    }

    @Bean
    @ConditionalOnClass(XWPFDocument.class)
    @ConditionalOnMissingBean(name = "docxTextTemplateVariableExtractor")
    public DocumentTemplateVariableExtractor docxTextTemplateVariableExtractor() {
        return new PoiDocxTextTemplateVariableExtractor();
    }

    @Bean
    @ConditionalOnMissingBean(DocumentFieldMappingService.class)
    public DocumentFieldMappingService documentFieldMappingService() {
        return new DocumentFieldMappingService();
    }

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock documentClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnBean(FileApplicationService.class)
    @ConditionalOnMissingBean(DocumentTemplateSourcePort.class)
    public DocumentTemplateSourcePort documentTemplateSourcePort(
            DocumentProperties properties,
            FileApplicationService fileApplicationService,
            io.saasforge.security.AppContextResolver appContextResolver
    ) {
        return new FileAssetDocumentTemplateSource(properties, fileApplicationService, appContextResolver);
    }



    @Bean
    @ConditionalOnBean({
            DocumentTemplateRepository.class,
            DocumentTemplateMappingRepository.class,
            FileApplicationService.class,
            io.saasforge.document.application.DocumentTemplatePublicationService.class
    })
    @ConditionalOnMissingBean(DocumentTemplateManagementApplicationService.class)
    public DocumentTemplateManagementApplicationService documentTemplateManagementApplicationService(
            DocumentTemplateRepository templateRepository,
            DocumentTemplateMappingRepository mappingRepository,
            FileApplicationService fileApplicationService,
            Clock clock,
            io.saasforge.document.application.DocumentTemplatePublicationService publications
    ) {
        return new DocumentTemplateManagementApplicationService(
                templateRepository,
                mappingRepository,
                fileApplicationService,
                MybatisPlusIdGenerator::nextId,
                clock,
                publications
        );
    }

    @Bean
    @ConditionalOnBean(io.saasforge.document.application.DocumentPublishedContentReader.class)
    @ConditionalOnMissingBean(DocumentTemplateMappingResolver.class)
    public DocumentTemplateMappingResolver documentTemplateMappingResolver(
            io.saasforge.document.application.DocumentPublishedContentReader published
    ) {
        return new CompositeDocumentTemplateMappingResolver(published);
    }

}
