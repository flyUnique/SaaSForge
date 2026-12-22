package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.FileParsePreprocessNativeTargets;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={FileParsingToolFlowImplementationAutoConfiguration.class,FileParsingToolFlowCpuPolicyAutoConfiguration.class,FileParsingPreprocessAutoConfiguration.class})
@org.springframework.boot.context.properties.EnableConfigurationProperties(io.saasforge.fileparsing.config.FileParsingProperties.class)
@ConditionalOnBean(value=FileParsePreprocessRegistry.class,name={"fileParseFlowRuntimeImplementation","fileParseFlowCpuPolicy"})
public class FileParsingToolFlowPreprocessTargetsAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParsePreprocessNativeTargets.class)
    public FileParsePreprocessNativeTargets fileParsePreprocessNativeTargets(FileParsePreprocessRegistry operations,
            @Qualifier("fileParseFlowCpuPolicy") FileParseResourcePolicy cpu,
            @Qualifier("fileParseFlowRuntimeImplementation") ExpressionImplementationManifest implementation,io.saasforge.fileparsing.config.FileParsingProperties properties) {
        return new FileParsePreprocessNativeTargets(operations,cpu,implementation,properties);
    }
}
