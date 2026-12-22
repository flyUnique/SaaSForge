package io.saasforge.app.im;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import io.saasforge.app.im.config.ImStreamingConfiguration;
import io.saasforge.app.im.stream.ImEventService;
import io.saasforge.app.im.stream.ImSseService;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class ImStreamingConfigurationTest {
    @Test
    void streamAssemblyRegistersActualBridgesAndBoundedReconciliation() {
        new ApplicationContextRunner()
                .withUserConfiguration(
                        ImStreamingConfiguration.class,
                        io.saasforge.app.web.config.WebJsonConfiguration.class)

                .withBean(
                        org.springframework.transaction.PlatformTransactionManager.class,
                        () ->
                                mock(
                                        org.springframework.transaction.PlatformTransactionManager
                                                .class))
                .withBean(
                        org.springframework.jdbc.core.JdbcTemplate.class,
                        () -> mock(org.springframework.jdbc.core.JdbcTemplate.class))
                .withBean(
                        tools.jackson.databind.ObjectMapper.class,
                        () -> tools.jackson.databind.json.JsonMapper.builder().build())
                .withBean(
                        "imTransactions",
                        io.saasforge.im.autoconfigure.ImTransactions.class,
                        () ->
                                new io.saasforge.im.autoconfigure.ImTransactions(
                                        mock(
                                                org.springframework.transaction.support
                                                        .TransactionOperations.class)))
                .withBean(
                        "imClock",
                        io.saasforge.im.autoconfigure.ImClock.class,
                        () ->
                                new io.saasforge.im.autoconfigure.ImClock(
                                        java.time.Clock.systemUTC()))
                .withBean(
                        io.saasforge.app.im.web.ImUiQueries.class,
                        () -> mock(io.saasforge.app.im.web.ImUiQueries.class))
                .withBean(
                        io.saasforge.app.im.security.ImApplicationPolicy.class,
                        () -> mock(io.saasforge.app.im.security.ImApplicationPolicy.class))
                .withBean(
                        io.saasforge.im.application.ImAccess.class,
                        () -> mock(io.saasforge.im.application.ImAccess.class))
                .withBean(
                        io.saasforge.im.port.ImIdentityPort.class,
                        () -> mock(io.saasforge.im.port.ImIdentityPort.class))
                .withBean(
                        io.saasforge.im.port.ImContentCodec.class,
                        () -> mock(io.saasforge.im.port.ImContentCodec.class))
                .withBean(
                        io.saasforge.im.port.ImMessageRepository.class,
                        () -> mock(io.saasforge.im.port.ImMessageRepository.class))
                .withBean(
                        io.saasforge.agent.port.runtime.AgentRuntimeGovernancePort.class,
                        () ->
                                mock(
                                        io.saasforge.agent.port.runtime.AgentRuntimeGovernancePort
                                                .class))
                .run(
                        context -> {
                            var reads =
                                    (org.springframework.transaction.support.TransactionTemplate)
                                            context.getBean(ImSseService.ReplayReads.class)
                                                    .operations();
                            assertThat(reads.isReadOnly()).isTrue();
                            assertThat(reads.getTimeout()).isEqualTo(5);
                            assertThat(reads.getIsolationLevel())
                                    .isEqualTo(
                                            org.springframework.transaction.TransactionDefinition
                                                    .ISOLATION_READ_COMMITTED);
                            assertThat(reads.getPropagationBehavior())
                                    .isEqualTo(
                                            org.springframework.transaction.TransactionDefinition
                                                    .PROPAGATION_REQUIRES_NEW);
                            var sourceCheck = (ImEventService.SourceAuthorization)
                                    org.springframework.test.util.ReflectionTestUtils.getField(
                                            context.getBean(ImEventService.class), "sources");
                            assertThatThrownBy(() -> sourceCheck.validate(
                                            ImIdentityAdapterTest.context(101L, 201L, 301L, 401L),
                                            new io.saasforge.im.core.ImScope(101L, 201L), 701L, 801L))
                                    .hasMessage("AGENT_SESSION_SOURCE_UNAVAILABLE");
                            assertThat(context)
                                    .hasNotFailed()
                                    .hasSingleBean(ImEventService.class)
                                    .hasSingleBean(ImSseService.class)
                                    .hasSingleBean(
                                            tools.jackson.databind.ObjectMapper.class)
                                    .hasSingleBean(
                                            io.saasforge.app.web.config.WebDateTimeProperties
                                                    .class)
                                    .hasSingleBean(
                                            io.saasforge.agent.port.runtime
                                                    .AgentProvisionalOutputObserver.class)
                                    .hasSingleBean(
                                            io.saasforge.app.im.stream.ImNativeOutputObserver
                                                    .class)
                                    .doesNotHaveBean("imStreamRetentionReconciliation")
                                    .hasBean("imStreamLifecycleReconciliation");
                        });
    }

    @Test
    void missingDurabilityDoesNotCreateAcceptingStreamServices() {
        new ApplicationContextRunner()
                .withUserConfiguration(ImStreamingConfiguration.class)
                .run(context -> assertThat(context).doesNotHaveBean(ImEventService.class));
        new ApplicationContextRunner()
                .withUserConfiguration(ImStreamingConfiguration.class)

                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ImEventService.class));
    }
}
