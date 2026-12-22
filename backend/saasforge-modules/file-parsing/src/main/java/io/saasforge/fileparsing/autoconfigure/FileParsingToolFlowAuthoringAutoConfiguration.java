package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowAuthoringService;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** Registered software metadata is always available; runtime qualification never defaults to a synthetic executor. */
@AutoConfiguration(after = FileParsingRuntimeAutoConfiguration.class)
public class FileParsingToolFlowAuthoringAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseToolRegistry.class)
    public FileParseToolRegistry fileParseToolRegistry(List<FileParseTool> tools) {
        return new FileParseToolRegistry(tools);
    }

    @Bean
    @ConditionalOnBean(FileParseProfileManagementApplicationService.class)
    @ConditionalOnMissingBean(FileParseFlowAuthoringService.class)
    public FileParseFlowAuthoringService fileParseFlowAuthoringService(FileParseProfileManagementApplicationService profiles,
            ObjectProvider<FileParseFlowPublicationAdmission> admission) {
        return new FileParseFlowAuthoringService(profiles, admission::getIfAvailable);
    }
}
