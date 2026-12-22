package io.saasforge.app.sandbox.fileparsing;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.port.SandboxStageExecutorPort;
import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import io.saasforge.sandbox.application.execution.SandboxExecutionResult;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class FileParsingSandboxConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(FileParsingSandboxConfiguration.class)
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test
    void registersSandboxStageExecutorWhenEnabledAndFacadeExists() {
        contextRunner.withPropertyValues(enabledProperties())
                .withBean(SandboxExecutionFacade.class, () -> command -> new SandboxExecutionResult(
                        SandboxExecutionResult.Status.UNKNOWN,
                        101L,
                        null,
                        102L,
                        null,
                        Map.of(),
                        List.of(),
                        Map.of(),
                        new SandboxError(
                                "TEST",
                                SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                                "test",
                                false
                        ),
                        true
                ))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(SandboxStageExecutorPort.class);
                    assertThat(context).hasSingleBean(FileParsingSandboxStageExecutor.class);
                });
    }

    @Test
    void doesNotRegisterWhenDisabled() {
        contextRunner.withPropertyValues("saasforge.file-parsing.sandbox.enabled=false")
                .withBean(SandboxExecutionFacade.class, () -> command -> {
                    throw new AssertionError("not used");
                })
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(SandboxStageExecutorPort.class);
                    assertThat(context).doesNotHaveBean(FileParsingSandboxStageExecutor.class);
                });
    }

    @Test
    void doesNotRegisterWhenFacadeIsMissing() {
        contextRunner.withPropertyValues(enabledProperties())
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(SandboxStageExecutorPort.class);
                    assertThat(context).doesNotHaveBean(FileParsingSandboxStageExecutor.class);
                });
    }

    @Test
    void customSandboxStageExecutorBacksOffAutoConfiguredAdapter() {
        SandboxStageExecutorPort customExecutor = context -> FileParseProcessorResult.success(Map.of("custom", true));

        contextRunner.withPropertyValues(enabledProperties())
                .withBean(SandboxExecutionFacade.class, () -> command -> {
                    throw new AssertionError("not used");
                })
                .withBean(SandboxStageExecutorPort.class, () -> customExecutor)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(SandboxStageExecutorPort.class);
                    assertThat(context.getBean(SandboxStageExecutorPort.class)).isSameAs(customExecutor);
                    assertThat(context).doesNotHaveBean(FileParsingSandboxStageExecutor.class);
                });
    }

    private static String[] enabledProperties() {
        return new String[]{
                "saasforge.file-parsing.sandbox.enabled=true",
                "saasforge.file-parsing.sandbox.template-code=file-parse-python",
                "saasforge.file-parsing.sandbox.template-version=2",
                "saasforge.file-parsing.sandbox.profile-code=file-parse-small",
                "saasforge.file-parsing.sandbox.profile-version=3",
                "saasforge.file-parsing.sandbox.provider-route-code=file-parse-default",
                "saasforge.file-parsing.sandbox.provider-route-version=4",
                "saasforge.file-parsing.sandbox.executable=python3",
                "saasforge.file-parsing.sandbox.args[0]=runner.py",
                "saasforge.file-parsing.sandbox.args[1]=workspace/request.json",
                "saasforge.file-parsing.sandbox.args[2]=workspace/result.json",
                "saasforge.file-parsing.sandbox.cwd=workspace",
                "saasforge.file-parsing.sandbox.request-path=workspace/request.json",
                "saasforge.file-parsing.sandbox.result-path=workspace/result.json",
                "saasforge.file-parsing.sandbox.sandbox-ttl=10m",
                "saasforge.file-parsing.sandbox.wait-timeout=20s",
                "saasforge.file-parsing.sandbox.max-result-bytes=4096"
        };
    }
}
