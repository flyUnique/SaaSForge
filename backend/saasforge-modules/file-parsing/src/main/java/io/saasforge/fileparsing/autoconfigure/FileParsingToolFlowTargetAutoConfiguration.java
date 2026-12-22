package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowNativeTargetBindings;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowHostAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeTargetSource;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** Static preview and actual publication share target metadata; publication additionally needs a complete native Host. */
@AutoConfiguration(after={FileParsingToolFlowImplementationAutoConfiguration.class,FileParsingToolFlowPreprocessTargetsAutoConfiguration.class,FileParsingToolFlowExtractionTargetsAutoConfiguration.class},
        before=FileParsingToolFlowAuthoringAutoConfiguration.class)
@ConditionalOnBean(value={FileParseFlowCompiler.class,FileParseFlowStageSchemas.class,FileParseToolRegistry.class},name="fileParseFlowRuntimeImplementation")
public class FileParsingToolFlowTargetAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseFlowTargetBindingPort.class)
    public FileParseFlowTargetBindingPort fileParseFlowTargetBindings(FileParseToolRegistry tools,List<FileParseFlowNativeTargetSource> sources) {
        return new FileParseFlowNativeTargetBindings(tools,sources);
    }
    @Bean
    @ConditionalOnMissingBean(FileParseFlowPublicationAdmission.class)
    public FileParseFlowPublicationAdmission fileParseFlowPublicationAdmission(FileParseFlowCompiler compiler,FileParseFlowStageSchemas schemas,
            ObjectProvider<FileParseFlowHostAdmission> hosts,@Qualifier("fileParseFlowRuntimeImplementation") ExpressionImplementationManifest implementation,
            FileParseFlowTargetBindingPort targets) {
        return new FileParseFlowPublicationAdmission(compiler,schemas::require,(stage,target,plan)->{
            var actual=hosts.getIfAvailable();if(actual==null)throw new IllegalStateException("FLOW_HOST_NOT_READY");actual.requireReady(stage,target,plan);
        },implementation,targets);
    }
}
