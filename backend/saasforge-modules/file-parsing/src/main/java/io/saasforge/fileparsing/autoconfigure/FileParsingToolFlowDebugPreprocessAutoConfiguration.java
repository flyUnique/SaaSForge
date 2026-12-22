package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFileWriter;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowInvocationBindings;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowPreprocessBindings;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowPreprocessInvocation;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolReader;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowInvocationFactory;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={FileParsingToolFlowDebugFilesAutoConfiguration.class,FileParsingToolFlowCpuPolicyAutoConfiguration.class,
        FileParsingToolFlowPreprocessAutoConfiguration.class,FileParsingResourceAutoConfiguration.class},before=FileParsingToolFlowInvocationAutoConfiguration.class)
@EnableConfigurationProperties(FileParsingProperties.class)
@ConditionalOnBean(value={DebugFlowInvocationBindings.class,DebugFlowToolSources.class,DebugFlowOwnerAdapter.class,DebugFlowSourceAccess.class,
        DebugFlowToolReader.class,DebugFlowFileWriter.class,FileParsePreprocessRegistry.class,FileParseResourceAdmission.class,FileParseResourceCalls.class,FileParseToolRegistry.class},
        name="fileParseFlowCpuPolicy")
public class FileParsingToolFlowDebugPreprocessAutoConfiguration {
    @Bean @ConditionalOnMissingBean(DebugFlowPreprocessInvocation.BindingResolver.class)
    public DebugFlowPreprocessInvocation.BindingResolver debugFlowPreprocessBindings(DebugFlowInvocationBindings bindings,DebugFlowToolSources sources,FileParsingProperties properties) {
        return new DebugFlowPreprocessBindings(bindings,sources,properties);
    }
    @Bean("fileParseDebugPreprocessInvocationFactory")
    @ConditionalOnMissingBean(name="fileParseDebugPreprocessInvocationFactory")
    public FileParseFlowInvocationFactory fileParseDebugPreprocessInvocationFactory(DebugFlowPreprocessInvocation.BindingResolver bindings,DebugFlowOwnerAdapter owners,
            DebugFlowSourceAccess access,DebugFlowToolSources sources,DebugFlowToolReader reader,DebugFlowFileWriter writer,FileParsePreprocessRegistry operations,
            FileParseResourceAdmission resources,@Qualifier("fileParseFlowCpuPolicy") FileParseResourcePolicy cpu,FileParseResourceCalls runner) {
        var executor=new DebugFlowPreprocessInvocation(bindings,owners,access,sources,reader,writer,operations,resources,cpu,runner);
        return tools->{
            var supported=tools.list().stream().filter(DebugFlowPreprocessBindings::supports)
                    .map(tool->new ToolRef(tool.descriptor().code(),tool.descriptor().version())).collect(Collectors.toSet());
            return supported.isEmpty()?List.of():List.of(new FileParseFlowInvocationFactory.Registration("debug.preprocess",Set.of(FileParseFlowOwner.Kind.DEBUG_CASE),supported,executor));
        };
    }
}
