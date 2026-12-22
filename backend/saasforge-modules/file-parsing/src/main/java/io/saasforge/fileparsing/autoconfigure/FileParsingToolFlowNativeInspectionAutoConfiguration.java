package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.ai.autoconfigure.AiNativeAutoConfiguration;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileInspection;
import io.saasforge.fileparsing.adapter.toolflow.extract.AiNativeInspection;
import io.saasforge.fileparsing.adapter.toolflow.extract.OcrNativeInspection;
import io.saasforge.fileparsing.adapter.toolflow.extract.OcrNativeQualitySource;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeInspectionRegistry;
import io.saasforge.fileparsing.port.FileParseDebugStagingRepository;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeInspectionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseOwnedNativeInspection;
import io.saasforge.ocr.autoconfigure.OcrNativeAutoConfiguration;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** Mechanism defaults never turn an absent original source into a known effect or a ready execution target. */
@AutoConfiguration(after={OcrNativeAutoConfiguration.class,AiNativeAutoConfiguration.class,
        FileParsingToolFlowPreprocessAutoConfiguration.class,FileParsingRemoteToolAutoConfiguration.class,
        FileParsingDebugPersistenceAutoConfiguration.class,FileParsingResourceAutoConfiguration.class})
public class FileParsingToolFlowNativeInspectionAutoConfiguration {
    @Bean
    @ConditionalOnBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository.class)
    @ConditionalOnMissingBean(io.saasforge.fileparsing.adapter.toolflow.preprocess.PreprocessNativeQualitySource.class)
    public io.saasforge.fileparsing.adapter.toolflow.preprocess.PreprocessNativeQualitySource preprocessNativeQualitySource(
            io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository repository) {
        return new io.saasforge.fileparsing.adapter.toolflow.preprocess.PreprocessNativeQualitySource(repository);
    }
    @Bean
    @ConditionalOnMissingBean(FileParseFlowNativeInspectionPort.class)
    public FileParseFlowNativeInspectionRegistry fileParseFlowNativeInspection(List<FileParseOwnedNativeInspection> sources) {
        return new FileParseFlowNativeInspectionRegistry(sources);
    }
    @Bean
    @ConditionalOnBean({OcrNativeRecognitionRepository.class,FileParseResourceAdmission.class})
    @ConditionalOnMissingBean(OcrNativeInspection.class)
    public OcrNativeInspection ocrNativeInspection(OcrNativeRecognitionRepository repository,FileParseResourceAdmission resources) {
        return new OcrNativeInspection(repository,resources);
    }
    @Bean
    @ConditionalOnBean({AiNativeModelRepository.class,FileParseResourceAdmission.class})
    @ConditionalOnMissingBean(AiNativeInspection.class)
    public AiNativeInspection aiNativeInspection(AiNativeModelRepository repository,FileParseResourceAdmission resources) {
        return new AiNativeInspection(repository,resources);
    }
    @Bean
    @ConditionalOnBean({FileParseDebugStagingRepository.class,FileParseResourceAdmission.class})
    @ConditionalOnMissingBean(DebugNativeFileInspection.class)
    public DebugNativeFileInspection debugNativeFileInspection(FileParseDebugStagingRepository staging,FileParseResourceAdmission resources) {
        return new DebugNativeFileInspection(staging,resources);
    }
    @Bean
    @ConditionalOnBean(OcrNativeRecognitionRepository.class)
    @ConditionalOnMissingBean(OcrNativeQualitySource.class)
    public OcrNativeQualitySource ocrNativeQualitySource(OcrNativeRecognitionRepository repository) {
        return new OcrNativeQualitySource(repository);
    }
}
