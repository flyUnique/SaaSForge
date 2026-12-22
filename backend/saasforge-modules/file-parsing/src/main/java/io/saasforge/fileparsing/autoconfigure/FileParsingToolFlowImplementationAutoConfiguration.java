package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.expression.port.ExpressionEngineProvider;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowImplementationManifest;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after=FileParsingToolFlowRuntimeAutoConfiguration.class)
@ConditionalOnBean(FileParseFlowCompiler.class)
public class FileParsingToolFlowImplementationAutoConfiguration {
    @Bean("fileParseFlowRuntimeImplementation")
    @ConditionalOnMissingBean(name="fileParseFlowRuntimeImplementation")
    public ExpressionImplementationManifest fileParseFlowRuntimeImplementation(List<ExpressionEngineProvider> providers) {
        return FileParseFlowImplementationManifest.registeredProviders(providers.stream().map(ExpressionEngineProvider::descriptor).toList());
    }
}
