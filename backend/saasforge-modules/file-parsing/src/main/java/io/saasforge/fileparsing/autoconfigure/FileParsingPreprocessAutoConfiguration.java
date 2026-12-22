package io.saasforge.fileparsing.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.core.region.FileParseRegionDetectorRegistry;
import io.saasforge.fileparsing.port.FileParseRegionDetector;
import io.saasforge.fileparsing.adapter.capability.BuiltinDocumentPreprocessProcessor;
import io.saasforge.fileparsing.adapter.capability.FileParseImageNormalizer;
import io.saasforge.fileparsing.adapter.capability.FileParsePdfInspector;
import io.saasforge.fileparsing.adapter.capability.FileParseZipInspector;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspaceWriter;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver;
import io.saasforge.fileparsing.port.FileParseMultimodalAiService;
import io.saasforge.fileparsing.port.FileParseWorkloadGuard;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;

/** Ordered after the default runtime: local beans are dependencies, never self-conditions. */
@AutoConfiguration(after = {FileParsingRuntimeAutoConfiguration.class, FileParsingPreprocessPersistenceAutoConfiguration.class})
@ConditionalOnBean({FileParseArtifactPort.class, FileParseArtifactRepository.class, FileParseStageReceiptRepository.class,
        FileParseStageWorkspaceWriter.class, io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository.class})
public class FileParsingPreprocessAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    io.saasforge.fileparsing.application.preprocess.FileParsePreprocessService fileParsePreprocessService(
            io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository units, FileParseArtifactPort files,
            FileParseArtifactRepository artifacts, FileParseStageReceiptRepository receipts,
            FileParseStageWorkspaceWriter writer, io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry operations,
            Clock clock, io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions transactions) {
        return new io.saasforge.fileparsing.application.preprocess.FileParsePreprocessService(units,
                operations, files, artifacts, receipts, writer, clock, transactions);
    }

    @Bean
    @ConditionalOnMissingBean
    BuiltinDocumentPreprocessProcessor builtinDocumentPreprocessProcessor(
            FileParseArtifactPort artifactPort,
            FileParseZipInspector zipInspector,
            FileParsePdfInspector pdfInspector,
            FileParseImageNormalizer imageNormalizer,
            FileParsingProperties properties,
            ObjectProvider<FileParseMultimodalAiService> multimodalAiService,
            ObjectProvider<FileParseAiExecutionContextResolver> aiExecutionContextResolver,
            ObjectMapper objectMapper,
            FileParseWorkloadGuard workloadGuard,
            FileParseRegionDetectorRegistry regionDetectors,
            io.saasforge.fileparsing.application.preprocess.FileParsePreprocessService preprocessService
    ) {
        FileParseMultimodalAiService preparseSummaryAiService = multimodalAiService.getIfAvailable();
        FileParseAiExecutionContextResolver contextResolver = aiExecutionContextResolver.getIfAvailable();
        if (preparseSummaryAiService != null && contextResolver != null) {
            return new BuiltinDocumentPreprocessProcessor(
                    artifactPort,
                    zipInspector,
                    pdfInspector,
                    imageNormalizer,
                    properties,
                    preparseSummaryAiService,
                    contextResolver,
                    objectMapper,
                    workloadGuard,
                    regionDetectors, preprocessService
            );
        }
        return new BuiltinDocumentPreprocessProcessor(
                artifactPort,
                zipInspector,
                pdfInspector,
                imageNormalizer,
                properties,
                workloadGuard,
                regionDetectors, preprocessService
        );
    }

}
