package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization;
import io.saasforge.fileparsing.application.debug.FileParseDebugOutputService;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.application.query.FileParseQueryApplicationService;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowCurrentReadAccess;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowReadAccess;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {FileParsingRuntimeAutoConfiguration.class, FileParsingDebugCaseAutoConfiguration.class,
        FileParsingDebugSourceAutoConfiguration.class})
@ConditionalOnBean({FileParseQueryApplicationService.class, FileParseArtifactRepository.class, FileParseDebugSourceService.class,
        FileParseDebugRepository.class, FileParseDebugOutputService.class, FileParseDebugAuthorization.class, FileParseDebugOutputFilePort.class})
public class FileParsingToolFlowQueryAccessAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseFlowReadAccess.class)
    public FileParseFlowCurrentReadAccess fileParseFlowReadAccess(FileParseQueryApplicationService queries,
            FileParseArtifactRepository artifacts, FileParseDebugSourceService sources, FileParseDebugRepository debug,
            FileParseDebugOutputService outputs, FileParseDebugAuthorization authorization, FileParseDebugOutputFilePort files) {
        return new FileParseFlowCurrentReadAccess(queries, artifacts, sources, debug, outputs, authorization, files);
    }
}
