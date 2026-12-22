package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.fileparsing.adapter.asynctask.ToolDebugAsyncJobHandler;
import io.saasforge.fileparsing.application.tooldebug.ToolDebugService;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugFilePort;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugOperationRegistry;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugRepository;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugRequesterResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ToolDebugRuntimeAutoConfigurationTest {
    private final ApplicationContextRunner context=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ToolDebugRuntimeAutoConfiguration.class))
            .withBean(ToolDebugRepository.class,()->mock(ToolDebugRepository.class)).withBean(ToolDebugOperationRegistry.class,()->new ToolDebugOperationRegistry(List.of()))
            .withBean(FileApplicationService.class,()->mock(FileApplicationService.class)).withBean(AsyncJobService.class,()->mock(AsyncJobService.class))
            .withBean(AsyncJobRepository.class,()->mock(AsyncJobRepository.class)).withBean(PlatformTransactionManager.class,()->mock(PlatformTransactionManager.class))
            .withBean(ObjectMapper.class,tools.jackson.databind.json.JsonMapper::new).withBean(Clock.class,Clock::systemUTC);
    @Test void independentRuntimeAssemblesWithoutProductionRequestRepository(){context.withBean(ToolDebugRequesterResolver.class,()->scope->{throw new SecurityException();}).run(c->{assertThat(c).hasNotFailed().hasSingleBean(ToolDebugService.class).hasSingleBean(ToolDebugFilePort.class).hasSingleBean(ToolDebugAsyncJobHandler.class);});}
    @Test void missingCurrentIamResolverDoesNotAdmitRuntime(){context.run(c->assertThat(c).hasNotFailed().doesNotHaveBean(ToolDebugService.class).doesNotHaveBean(ToolDebugAsyncJobHandler.class));}
}
