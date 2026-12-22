package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.asynctask.FileParseFlowNodeAsyncJobHandler;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNodeExecutionService;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowAttemptRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNodeRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRuntimeRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={FileParsingToolFlowInvocationAutoConfiguration.class,FileParsingToolFlowCoordinationAutoConfiguration.class})
@ConditionalOnBean({FileParseFlowRunRepository.class,FileParseFlowNodeRepository.class,FileParseFlowAttemptRepository.class,FileParseFlowRuntimeRepository.class,
        FileParseFlowPlanResolver.class,FileParseToolRegistry.class,FileParseFlowToolInvocationPort.class,FileParseFlowRecoveryPort.class})
public class FileParsingToolFlowNodeExecutionAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseFlowNodeExecutionService.class)
    public FileParseFlowNodeExecutionService fileParseFlowNodeExecutionService(FileParseFlowRunRepository runs,FileParseFlowNodeRepository nodes,
            FileParseFlowAttemptRepository attempts,FileParseFlowRuntimeRepository runtime,FileParseFlowPlanResolver plans,FileParseToolRegistry tools,
            FileParseFlowToolInvocationPort invocations,Clock clock,FileParseFlowRecoveryPort recovery) {
        return new FileParseFlowNodeExecutionService(runs,nodes,attempts,runtime,plans,tools,invocations,clock,recovery);
    }
    @Bean
    @ConditionalOnMissingBean(FileParseFlowNodeAsyncJobHandler.class)
    public FileParseFlowNodeAsyncJobHandler fileParseFlowNodeAsyncJobHandler(FileParseFlowNodeExecutionService service) {
        return new FileParseFlowNodeAsyncJobHandler(service);
    }
}
