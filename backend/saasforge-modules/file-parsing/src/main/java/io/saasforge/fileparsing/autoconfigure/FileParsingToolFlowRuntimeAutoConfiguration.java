package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.expression.port.ExpressionEvaluator;
import io.saasforge.expression.port.ExpressionProviderDescriptorResolver;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowExpressionAdapter;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowReducer;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** Pure mechanisms never grant publication readiness or manufacture execution owners. */
@AutoConfiguration(after=FileParsingToolFlowToolsAutoConfiguration.class,
        afterName="io.saasforge.expression.aviator.autoconfigure.ExpressionRuntimeAutoConfiguration",
        before=FileParsingToolFlowAuthoringAutoConfiguration.class)
@ConditionalOnBean({ExpressionCompiler.class,ExpressionEvaluator.class,ExpressionProviderDescriptorResolver.class,FileParseToolRegistry.class})
public class FileParsingToolFlowRuntimeAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public FileParseFlowExpressionAdapter fileParseFlowExpressionAdapter(ExpressionCompiler compiler,ExpressionEvaluator evaluator,
            ExpressionProviderDescriptorResolver descriptors) {
        return new FileParseFlowExpressionAdapter(compiler,evaluator,descriptors);
    }
    @Bean
    @ConditionalOnMissingBean
    public FileParseFlowCompiler fileParseFlowCompiler(FileParseToolRegistry tools,FileParseFlowExpressionAdapter expressions) {
        return new FileParseFlowCompiler(tools,expressions);
    }
    @Bean
    @ConditionalOnMissingBean
    public io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas fileParseFlowStageSchemas() {
        return new io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas();
    }
    @Bean
    @ConditionalOnMissingBean
    public FileParseFlowReducer fileParseFlowReducer() {return new FileParseFlowReducer();}
}
