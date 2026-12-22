package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.file.application.FileApplicationService;
import io.saasforge.fileparsing.adapter.capability.DocumentLayoutExtractProcessor;
import io.saasforge.fileparsing.adapter.capability.DocumentOcrExtractProcessor;
import io.saasforge.fileparsing.adapter.capability.DocumentPdfLayoutExtractProcessor;
import io.saasforge.fileparsing.adapter.region.OcrLayoutFileParseRegionDetector;
import io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.fileparsing.port.FileParseWorkloadGuard;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.security.AppContextResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

/** Layout mechanisms compose only already-registered file/OCR capabilities. */
@AutoConfiguration(after = FileParsingRuntimeAutoConfiguration.class)
public class FileParsingLayoutAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    LayoutFieldExtractionEngine layoutFieldExtractionEngine() { return new LayoutFieldExtractionEngine(); }

    @Bean
    @ConditionalOnBean({FileParseArtifactPort.class, FileParseWorkloadGuard.class})
    @ConditionalOnMissingBean
    DocumentPdfLayoutExtractProcessor documentPdfLayoutExtractProcessor(FileParseArtifactPort artifacts,
            LayoutFieldExtractionEngine fields, ObjectMapper mapper, FileParseWorkloadGuard workload) {
        return new DocumentPdfLayoutExtractProcessor(artifacts, fields, mapper, workload);
    }

    @Bean
    @ConditionalOnBean(DocumentOcrExtractProcessor.class)
    @ConditionalOnMissingBean
    DocumentLayoutExtractProcessor documentLayoutExtractProcessor(DocumentOcrExtractProcessor ocr,
            LayoutFieldExtractionEngine fields, ObjectMapper mapper) {
        return new DocumentLayoutExtractProcessor(ocr, fields, mapper);
    }

    @Bean
    @ConditionalOnBean({SynchronousOcrRecognitionService.class, FileParseArtifactPort.class,
            FileApplicationService.class, AppContextResolver.class})
    @ConditionalOnMissingBean
    OcrLayoutFileParseRegionDetector ocrLayoutFileParseRegionDetector(SynchronousOcrRecognitionService ocr,
            ObjectMapper mapper, FileApplicationService files, AppContextResolver apps, FileParseArtifactPort artifacts,
            ObjectProvider<OcrExecutionProfileRegistry> profiles,
            ObjectProvider<io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls> resources,
            ObjectProvider<FileParseArtifactRelationRepository> relations,
            ObjectProvider<io.saasforge.fileparsing.port.FileParsePublishedOcrSettlement> publishedOcr) {
        return new OcrLayoutFileParseRegionDetector(ocr, mapper, files, apps, artifacts,
                profiles.getIfAvailable(OcrExecutionProfileRegistry::empty)).withResourceCalls(resources.getIfAvailable(), relations.getIfAvailable())
                .withPublishedOcrSettlement(publishedOcr.getIfAvailable(io.saasforge.fileparsing.port.FileParsePublishedOcrSettlement::none));
    }
}
