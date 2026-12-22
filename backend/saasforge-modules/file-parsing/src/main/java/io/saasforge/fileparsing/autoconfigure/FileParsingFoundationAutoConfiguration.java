package io.saasforge.fileparsing.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.file.port.InternalArtifactBindingPolicy;
import io.saasforge.fileparsing.adapter.capability.FileParseImageNormalizer;
import io.saasforge.fileparsing.adapter.capability.FileParsePdfInspector;
import io.saasforge.fileparsing.adapter.capability.FileParseZipInspector;
import io.saasforge.fileparsing.adapter.file.FileParsingInternalArtifactBindingPolicy;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.time.Clock;
import java.util.Set;
import java.util.function.Supplier;

@AutoConfiguration
@EnableConfigurationProperties(FileParsingProperties.class)
public class FileParsingFoundationAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    io.saasforge.fileparsing.application.quality.FileParseStrategyProofVerifier fileParseStrategyProofVerifier(
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.port.FileParseExecutionUnitRepository> units,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.port.FileParseArtifactRepository> artifacts,
            ObjectMapper mapper, io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner planner,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.application.quality.FileParseFlowUnitProofVerifier> flows) {
        return new io.saasforge.fileparsing.application.quality.FileParseStrategyProofVerifier(units::getObject, artifacts::getObject, mapper, planner,flows.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean
    io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner fileParseExpectedChildPlanner(
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.application.preprocess.FileParsePreprocessService> service,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository> units,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.port.FileParseArtifactRepository> artifacts,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry> registry,
            ObjectMapper mapper,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.port.FileParseProfileRepository> profiles,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.port.FileParseRequestRepository> requests,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.port.FileParseStageReceiptRepository> receipts,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions> transactions) {
        return new io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner(service::getObject, units::getObject, artifacts::getObject, registry::getObject, mapper, profiles::getObject, requests::getObject, receipts::getObject, transactions::getObject);
    }

    @Bean
    @ConditionalOnMissingBean
    public FileParsePayloadJsonCodec fileParsePayloadJsonCodec(
            FileParsingProperties properties,
            ObjectMapper objectMapper
    ) {
        properties.validate();
        return new FileParsePayloadJsonCodec(objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock fileParsingClock(FileParsingProperties properties) {
        properties.validate();
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean(ObjectMapper.class)
    public ObjectMapper fileParsingObjectMapper(FileParsingProperties properties) {
        properties.validate();
        return new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    }

    @Bean
    @ConditionalOnMissingBean(name = "fileParsingIdSupplier")
    public Supplier<Long> fileParsingIdSupplier(FileParsingProperties properties) {
        properties.validate();
        return MybatisPlusIdGenerator::nextId;
    }

    @Bean
    @ConditionalOnMissingBean(name = "fileParsingMetricTagAllowlist")
    public Set<String> fileParsingMetricTagAllowlist(FileParsingProperties properties) {
        properties.validate();
        return Set.of(
                "profile",
                "stage",
                "processor",
                "target",
                "outcome",
                "errorClass",
                "errorCode",
                "checkpointType",
                "artifactRole",
                "candidateItemState"
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public FileParseZipInspector fileParseZipInspector(FileParsingProperties properties) {
        properties.validate();
        return new FileParseZipInspector();
    }

    @Bean
    @ConditionalOnMissingBean
    public FileParsePdfInspector fileParsePdfInspector(FileParsingProperties properties) {
        properties.validate();
        return new FileParsePdfInspector();
    }

    @Bean
    @ConditionalOnMissingBean
    public FileParseImageNormalizer fileParseImageNormalizer(FileParsingProperties properties) {
        properties.validate();
        return new FileParseImageNormalizer();
    }

    @Bean
    @ConditionalOnMissingBean(name = "fileParsingInternalArtifactBindingPolicy")
    public InternalArtifactBindingPolicy fileParsingInternalArtifactBindingPolicy(FileParsingProperties properties) {
        properties.validate();
        return new FileParsingInternalArtifactBindingPolicy();
    }
}
