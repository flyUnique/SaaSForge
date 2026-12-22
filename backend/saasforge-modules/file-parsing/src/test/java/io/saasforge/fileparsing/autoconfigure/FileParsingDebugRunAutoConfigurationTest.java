package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.debug.FileParseDebugRunService;
import io.saasforge.fileparsing.application.debug.FileParseDebugRunExecutor;
import io.saasforge.fileparsing.adapter.asynctask.FileParseDebugAsyncJobHandler;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingDebugRunAutoConfigurationTest {
    @Test void nativeRunMechanismWiresWithoutSelfConditionalBeans() {
        var runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingDebugRunAutoConfiguration.class));
        for(Class<?> type:java.util.List.of(io.saasforge.fileparsing.port.FileParseDebugRepository.class,
                io.saasforge.fileparsing.application.debug.FileParseDebugCaseService.class,
                io.saasforge.fileparsing.application.debug.FileParseDebugPlanFactory.class,
                io.saasforge.fileparsing.application.debug.FileParseDebugSourceService.class,
                io.saasforge.fileparsing.application.debug.FileParseDebugReferenceService.class,
                io.saasforge.fileparsing.application.debug.FileParseDebugReuseService.class,
                io.saasforge.fileparsing.application.debug.FileParseDebugOutputService.class,
                io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner.class,
                io.saasforge.fileparsing.application.debug.FileParseRuleReplayService.class,
                io.saasforge.fileparsing.application.debug.FileParseDebugCompareService.class,
                io.saasforge.fileparsing.port.FileParseDebugFilePort.class,
                io.saasforge.asynctask.core.AsyncJobService.class,
                io.saasforge.asynctask.core.AsyncJobControlService.class,
                io.saasforge.asynctask.port.AsyncJobRepository.class,
                org.springframework.transaction.PlatformTransactionManager.class)) runner=bean(runner,type);
        runner.withBean(java.time.Clock.class,java.time.Clock::systemUTC)
                .withBean(tools.jackson.databind.ObjectMapper.class,tools.jackson.databind.json.JsonMapper::new)
                .withBean(io.saasforge.fileparsing.core.debug.FileParseGoldenComparator.class,io.saasforge.fileparsing.core.debug.FileParseGoldenComparator::new)
                .run(context -> assertThat(context).hasSingleBean(FileParseDebugRunService.class).hasSingleBean(FileParseDebugRunExecutor.class).hasSingleBean(FileParseDebugAsyncJobHandler.class));
    }
    private <T> ApplicationContextRunner bean(ApplicationContextRunner runner,Class<T> type) { return runner.withBean(type,() -> mock(type)); }
}
