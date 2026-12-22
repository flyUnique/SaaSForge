package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseExecutionUnitMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingExecutionUnitPersistenceAutoConfigurationTest {
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void assemblesExecutionRepositoryFromExistingPackageMapperAndSharedJsonIdMechanisms(boolean injectedClock) {
        var runner = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingFoundationAutoConfiguration.class,
                FileParsingExecutionUnitPersistenceAutoConfiguration.class))
                .withBean(io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseTerminalJobRecoveryMapper.class, () -> mock(io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseTerminalJobRecoveryMapper.class))
                .withBean(org.apache.ibatis.session.SqlSessionFactory.class, () -> mock(org.apache.ibatis.session.SqlSessionFactory.class))
                .withBean(FileParseExecutionUnitMapper.class, () -> mock(FileParseExecutionUnitMapper.class));
        var clock = java.time.Clock.fixed(java.time.Instant.parse("2026-10-30T00:00:00Z"),java.time.ZoneOffset.UTC);
        if (injectedClock) runner = runner.withBean(java.time.Clock.class,() -> clock);
        runner.run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(FileParseExecutionUnitRepository.class);
                    assertThat(context).hasSingleBean(java.time.Clock.class);
                    if (injectedClock) assertThat(context.getBean(java.time.Clock.class)).isSameAs(clock);
                    assertThat(context.getBean(FileParseExecutionUnitRepository.class)).isInstanceOf(MybatisFileParseExecutionUnitRepository.class);
                });
    }
}
