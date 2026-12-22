package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseDebugFlowAuthority;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** Actual Golden child authority precedes staging; it needs neither provider credentials nor a module switch. */
@AutoConfiguration(after={FileParsingToolFlowPersistenceAutoConfiguration.class,FileParsingDebugPersistenceAutoConfiguration.class},
        before=FileParsingDebugCaseAutoConfiguration.class)
@ConditionalOnBean({FileParseFlowPersistenceSupport.class,FileParseDebugRepository.class})
public class FileParsingToolFlowDebugAuthorityAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseDebugFlowAuthorityPort.class)
    public FileParseDebugFlowAuthorityPort fileParseDebugFlowAuthority(FileParseFlowPersistenceSupport persistence,FileParseDebugRepository debug) {
        return new MybatisFileParseDebugFlowAuthority(persistence,debug);
    }
}
