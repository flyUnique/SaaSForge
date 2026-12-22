package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowBudgetedInvocationPort;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowInvocationRouter;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowPureInvocation;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/** Native factories are explicit server registrations; PURE work still shares owner/Flow/CPU admission. */
@AutoConfiguration(after={FileParsingResourceAutoConfiguration.class,FileParsingToolFlowToolsAutoConfiguration.class,FileParsingToolFlowCpuPolicyAutoConfiguration.class,FileParsingToolFlowProductionPreprocessAutoConfiguration.class,FileParsingToolFlowProductionExtractionAutoConfiguration.class})
@EnableConfigurationProperties(FileParsingProperties.class)
@ConditionalOnBean({FileParseResourceAdmission.class,FileParseResourceCalls.class,FileParseToolRegistry.class})
public class FileParsingToolFlowInvocationAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseFlowToolInvocationPort.class)
    public FileParseFlowToolInvocationPort fileParseFlowToolInvocation(FileParseResourceAdmission admission,FileParseResourceCalls calls,
            @Qualifier("fileParseFlowCpuPolicy") FileParseResourcePolicy cpu,FileParseToolRegistry tools,FileParsingProperties properties,
            List<io.saasforge.fileparsing.port.toolflow.FileParseFlowInvocationFactory.Registration> registrations,List<io.saasforge.fileparsing.port.toolflow.FileParseFlowInvocationFactory> factories) {
        var actual=new ArrayList<>(registrations);factories.forEach(factory->actual.addAll(factory.registrations(tools)));
        var pure=tools.list().stream().filter(tool->tool.descriptor().effectClass()==FileParseToolDescriptor.EffectClass.PURE)
                .map(tool->new ToolRef(tool.descriptor().code(),tool.descriptor().version())).collect(Collectors.toSet());
        if(!pure.isEmpty())actual.add(new io.saasforge.fileparsing.port.toolflow.FileParseFlowInvocationFactory.Registration("builtin.pure",EnumSet.allOf(FileParseFlowOwner.Kind.class),pure,
                new FileParseFlowPureInvocation(admission,cpu,calls)));
        return new FileParseFlowBudgetedInvocationPort(admission,new FileParseFlowInvocationRouter(actual),properties.getOwnerConcurrency(),properties.getResourcePolicyGeneration());
    }
}
