package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseExecutionUnitMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseTerminalJobRecoveryMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseTerminalJobRecoveryPort;
import io.saasforge.fileparsing.port.FileParseTerminalJobRecoveryPort;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.apache.ibatis.session.SqlSessionFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

import java.util.function.Supplier;

/** Uses the existing @Mapper package scan; introduces no additional broad scan. */
@AutoConfiguration(after = {FileParsingPersistenceAutoConfiguration.class, FileParsingFoundationAutoConfiguration.class})
@ConditionalOnBean(SqlSessionFactory.class)
public class FileParsingExecutionUnitPersistenceAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseExecutionUnitRepository.class)
    public FileParseExecutionUnitRepository fileParseExecutionUnitRepository(FileParseExecutionUnitMapper mapper,
            ObjectMapper json, @Qualifier("fileParsingIdSupplier") Supplier<Long> ids, io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner planner, java.time.Clock clock) {
        return new MybatisFileParseExecutionUnitRepository(mapper, json, ids, planner, clock);
    }
    @Bean
    @ConditionalOnMissingBean(FileParseTerminalJobRecoveryPort.class)
    public FileParseTerminalJobRecoveryPort fileParseTerminalJobRecoveryPort(FileParseTerminalJobRecoveryMapper mapper) {
        return new MybatisFileParseTerminalJobRecoveryPort(mapper);
    }
}
