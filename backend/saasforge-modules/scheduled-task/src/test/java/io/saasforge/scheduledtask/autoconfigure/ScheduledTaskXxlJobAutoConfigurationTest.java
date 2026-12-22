package io.saasforge.scheduledtask.autoconfigure;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.xxl.job.core.executor.impl.XxlJobSpringExecutor;
import io.saasforge.scheduledtask.adapter.scheduler.xxl.ScheduledTaskXxlJobProperties;
import io.saasforge.scheduledtask.adapter.scheduler.xxl.XxlJobAdminClient;
import io.saasforge.scheduledtask.adapter.scheduler.xxl.XxlJobScheduleSynchronizer;
import io.saasforge.scheduledtask.adapter.scheduler.xxl.XxlJobScheduledTaskHandler;
import io.saasforge.scheduledtask.adapter.scheduler.xxl.XxlJobScheduledTaskSchedulerAdapter;
import io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity;
import io.saasforge.scheduledtask.core.service.ScheduledTaskTriggerOrchestrator;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ScheduledTaskXxlJobAutoConfigurationTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final CompletableFuture<JsonNode> registered = new CompletableFuture<>();
    private final CompletableFuture<JsonNode> removed = new CompletableFuture<>();

    private HttpServer adminServer;
    private int executorPort;
    private ApplicationContextRunner contextRunner;
    private ApplicationContextRunner contextRunnerWithoutOrchestrator;

    @BeforeEach
    void startFixture(@TempDir Path logDirectory) throws IOException {
        adminServer = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        adminServer.createContext("/api/registry", exchange -> recordRequest(exchange, "/api/registry", registered));
        adminServer.createContext("/api/registryRemove",
                exchange -> recordRequest(exchange, "/api/registryRemove", removed));
        adminServer.start();

        // XXL-JOB treats port 0 as a request to scan from 9999, then binds its own socket.
        try (ServerSocket socket = new ServerSocket(0)) {
            executorPort = socket.getLocalPort();
        }
        contextRunnerWithoutOrchestrator = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        ScheduledTaskXxlJobValidationAutoConfiguration.class,
                        ScheduledTaskXxlJobAutoConfiguration.class
                ))
                .withPropertyValues(
                        "saasforge.scheduled-task.xxl-job.executor.ip=" + LOOPBACK,
                        "saasforge.scheduled-task.xxl-job.executor.port=" + executorPort,
                        "saasforge.scheduled-task.xxl-job.executor.log-path=" + logDirectory
                );
        contextRunner = contextRunnerWithoutOrchestrator
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(ScheduledTaskNodeIdentity.class, () -> ScheduledTaskNodeIdentity.of("node-a"))
                .withBean(ScheduledTaskScheduleRepository.class, () -> mock(ScheduledTaskScheduleRepository.class))
                .withBean(ScheduledTaskTriggerOrchestrator.class, () -> mock(ScheduledTaskTriggerOrchestrator.class));
    }

    @AfterEach
    void stopFixture() {
        if (adminServer != null) {
            adminServer.stop(0);
        }
    }

    @Test
    void doesNotRegisterXxlBeansByDefault() {
        contextRunner.run(context -> {
            assertThat(context).doesNotHaveBean(XxlJobSpringExecutor.class);
            assertThat(context).doesNotHaveBean(XxlJobScheduledTaskSchedulerAdapter.class);
        });
    }

    @Test
    void registersXxlBeansWhenEnabledAndConfigured() throws Exception {
        String appname = "saasforge-scheduled-task-test-" + UUID.randomUUID();
        JsonNode expectedRequest = JSON.createObjectNode()
                .put("registryGroup", "EXECUTOR")
                .put("registryKey", appname)
                .put("registryValue", "http://" + LOOPBACK + ":" + executorPort + "/");

        configuredContextRunner()
                .withPropertyValues(
                        adminAddressProperty(),
                        "saasforge.scheduled-task.xxl-job.admin.job-group-id=7",
                        "saasforge.scheduled-task.xxl-job.executor.appname=" + appname
                )
                .run(context -> {
                    assertThat(context).hasSingleBean(ScheduledTaskXxlJobProperties.class);
                    assertThat(context).hasSingleBean(XxlJobSpringExecutor.class);
                    assertThat(context).hasSingleBean(XxlJobScheduledTaskHandler.class);
                    assertThat(context).hasSingleBean(XxlJobScheduledTaskSchedulerAdapter.class);
                    assertThat(registered.get(10, TimeUnit.SECONDS)).isEqualTo(expectedRequest);
                });

        assertThat(removed.get(10, TimeUnit.SECONDS)).isEqualTo(expectedRequest);
    }

    @Test
    void failsWhenEnabledConfigurationUsesUnexpectedHandlerName() {
        contextRunner
                .withPropertyValues(
                        "saasforge.scheduled-task.xxl-job.enabled=true",
                        adminAddressProperty(),
                        "saasforge.scheduled-task.xxl-job.admin.job-group-id=7",
                        "saasforge.scheduled-task.xxl-job.executor.appname=saasforge-scheduled-task",
                        "saasforge.scheduled-task.xxl-job.executor.handler-name=unexpectedHandler"
                )
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void failsWhenEnabledConfigurationOmitsAdminAddresses() {
        configuredContextRunner()
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void failsWhenEnabledConfigurationOmitsAdminJobGroupId() {
        configuredContextRunner()
                .withPropertyValues(adminAddressProperty())
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void failsWhenEnabledConfigurationOmitsExecutorAppname() {
        configuredContextRunner()
                .withPropertyValues(
                        adminAddressProperty(),
                        "saasforge.scheduled-task.xxl-job.admin.job-group-id=7",
                        "saasforge.scheduled-task.xxl-job.executor.appname="
                )
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void failsWhenEnabledConfigurationOmitsRequiredPropertiesWithoutOrchestrator() {
        contextRunnerWithoutOrchestrator
                .withPropertyValues("saasforge.scheduled-task.xxl-job.enabled=true")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void doesNotRegisterExecutorOrHandlerWiringWhenEnabledWithoutOrchestrator() {
        contextRunnerWithoutOrchestrator
                .withPropertyValues(
                        "saasforge.scheduled-task.xxl-job.enabled=true",
                        adminAddressProperty(),
                        "saasforge.scheduled-task.xxl-job.admin.job-group-id=7",
                        "saasforge.scheduled-task.xxl-job.executor.appname=saasforge-scheduled-task"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(XxlJobSpringExecutor.class);
                    assertThat(context).doesNotHaveBean(XxlJobScheduledTaskHandler.class);
                    assertThat(context).doesNotHaveBean(XxlJobAdminClient.class);
                    assertThat(context).doesNotHaveBean(XxlJobScheduleSynchronizer.class);
                    assertThat(context).doesNotHaveBean(XxlJobScheduledTaskSchedulerAdapter.class);
                });
    }

    @Test
    void validatesEnabledConfigurationWhenAdminClientAndExecutorAreApplicationProvided() {
        configuredContextRunner()
                .withBean(XxlJobAdminClient.class, () -> mock(XxlJobAdminClient.class))
                .withBean(XxlJobSpringExecutor.class, () -> mock(XxlJobSpringExecutor.class))
                .run(context -> assertThat(context).hasFailed());
    }

    private ApplicationContextRunner configuredContextRunner() {
        return contextRunner.withPropertyValues("saasforge.scheduled-task.xxl-job.enabled=true");
    }

    private String adminAddressProperty() {
        return "saasforge.scheduled-task.xxl-job.admin.addresses=http://" + LOOPBACK + ":"
                + adminServer.getAddress().getPort();
    }

    private static void recordRequest(HttpExchange exchange, String path, CompletableFuture<JsonNode> request)
            throws IOException {
        try (exchange) {
            if (!"POST".equals(exchange.getRequestMethod()) || !path.equals(exchange.getRequestURI().getPath())) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            JsonNode body = JSON.readTree(exchange.getRequestBody());
            byte[] response = "{\"code\":200,\"msg\":\"Success\",\"data\":null}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            request.complete(body);
        }
    }
}
