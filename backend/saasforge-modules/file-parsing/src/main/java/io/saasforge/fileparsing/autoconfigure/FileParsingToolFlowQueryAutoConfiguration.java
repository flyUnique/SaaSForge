package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowQueryService;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowReadAccess;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowReadRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {FileParsingToolFlowQueryPersistenceAutoConfiguration.class,
        FileParsingToolFlowQueryAccessAutoConfiguration.class})
@ConditionalOnBean({FileParseFlowRunRepository.class, FileParseFlowReadRepository.class, FileParseFlowReadAccess.class})
public class FileParsingToolFlowQueryAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseFlowQueryService.class)
    public FileParseFlowQueryService fileParseFlowQueryService(FileParseFlowRunRepository runs,
            FileParseFlowReadRepository repository, FileParseFlowReadAccess access,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver> plans) {
        return new FileParseFlowQueryService(runs, repository, access, plans::getIfAvailable);
    }
}
