package io.saasforge.managedfunction.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.adapter.local.DemoEchoFunctionDefinitionProvider;
import io.saasforge.managedfunction.adapter.local.DemoEchoLocalExecutor;
import io.saasforge.managedfunction.adapter.persistence.InMemoryManagedFunctionRouteRepository;
import io.saasforge.managedfunction.autoconfigure.ManagedFunctionProperties;
import io.saasforge.managedfunction.domain.ExecutionStatus;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManagedFunctionServiceLocalAsyncTest {

    private CapturingAsyncInvocationSupport asyncSupport;
    private ManagedFunctionService service;

    @BeforeEach
    void setUp() {
        asyncSupport = new CapturingAsyncInvocationSupport();
        ManagedFunctionProperties properties = new ManagedFunctionProperties();
        ManagedFunctionProperties.LogicalFunctionProperties logical = new ManagedFunctionProperties.LogicalFunctionProperties();
        logical.setRouteConfigVersion("v1");
        ManagedFunctionProperties.TargetProperties target = new ManagedFunctionProperties.TargetProperties();
        target.setCode("local-async");
        target.setPlatform("GENERIC");
        target.setTransport("LOCAL");
        target.setSessionRoutingType("NONE");
        target.setInvocationMode("ASYNC");
        target.setWeight(1);
        target.setEnabled(true);
        target.setTimeout(Duration.ofSeconds(5));
        logical.setTargets(List.of(target));
        properties.setLogicalFunctions(Map.of("demo.echo", logical));
        properties.validate();
        Clock clock = Clock.fixed(Instant.parse("2026-07-24T15:00:00Z"), ZoneOffset.UTC);

        service = new ManagedFunctionService(
                new FunctionDefinitionRegistry(List.of(new DemoEchoFunctionDefinitionProvider())),
                new ManagedFunctionRouteSelector(),
                routeSource(properties, clock),
                List.of(new DemoEchoLocalExecutor()),
                List.of(),
                new ManagedFunctionEnvelopeCodec(new tools.jackson.databind.json.JsonMapper()),
                clock,
                asyncSupport
        );
    }

    @Test
    void acceptsLocalAsyncInvocationAndDelegatesToAsyncSupport() throws Exception {
        ManagedFunctionInvokeResult result = service.invoke(new ManagedFunctionInvokeCommand(
                "demo.echo",
                InvocationMode.ASYNC,
                Map.of("message", "hello-async"),
                "inv-async-00000001",
                "9001",
                "1",
                "1",
                "trace-async-1"
        ));

        assertThat(result.executionStatus()).isEqualTo(ExecutionStatus.ACCEPTED);
        assertThat(result.runtimeRequestId()).startsWith("local-async-");
        assertThat(asyncSupport.lastCommand()).isNotNull();
        assertThat(asyncSupport.lastCommand().functionCode()).isEqualTo("demo.echo");
        assertThat(asyncSupport.lastCommand().jobId()).isEqualTo("9001");
        assertThat(asyncSupport.lastDefinition()).isNotNull();
        assertThat(asyncSupport.lastTask()).isNotNull();
        assertThat(asyncSupport.lastTask().call()).containsEntry("message", "hello-async");
    }

    @Test
    void rejectsLocalAsyncWithoutJobId() {
        assertThatThrownBy(() -> service.invoke(new ManagedFunctionInvokeCommand(
                "demo.echo",
                InvocationMode.ASYNC,
                Map.of("message", "hello-async"),
                "inv-async-00000002",
                null,
                "1",
                "1",
                null
        ))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("JOB_ID_REQUIRED");
    }

    @Test
    void rejectsLocalAsyncWhenSupportIsMissing() {
        ManagedFunctionProperties properties = new ManagedFunctionProperties();
        ManagedFunctionProperties.LogicalFunctionProperties logical = new ManagedFunctionProperties.LogicalFunctionProperties();
        logical.setRouteConfigVersion("v1");
        ManagedFunctionProperties.TargetProperties target = new ManagedFunctionProperties.TargetProperties();
        target.setCode("local-async");
        target.setPlatform("GENERIC");
        target.setTransport("LOCAL");
        target.setSessionRoutingType("NONE");
        target.setInvocationMode("ASYNC");
        target.setWeight(1);
        target.setEnabled(true);
        target.setTimeout(Duration.ofSeconds(5));
        logical.setTargets(List.of(target));
        properties.setLogicalFunctions(Map.of("demo.echo", logical));
        properties.validate();
        Clock clock = Clock.fixed(Instant.parse("2026-07-24T15:00:00Z"), ZoneOffset.UTC);

        ManagedFunctionService unsupported = new ManagedFunctionService(
                new FunctionDefinitionRegistry(List.of(new DemoEchoFunctionDefinitionProvider())),
                new ManagedFunctionRouteSelector(),
                routeSource(properties, clock),
                List.of(new DemoEchoLocalExecutor()),
                List.of(),
                new ManagedFunctionEnvelopeCodec(new tools.jackson.databind.json.JsonMapper()),
                clock,
                null
        );

        assertThatThrownBy(() -> unsupported.invoke(new ManagedFunctionInvokeCommand(
                "demo.echo",
                InvocationMode.ASYNC,
                Map.of("message", "hello-async"),
                "inv-async-00000003",
                "9003",
                "1",
                "1",
                null
        ))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ASYNC_UNSUPPORTED");
    }

    private static ManagedFunctionRouteSource routeSource(
            ManagedFunctionProperties properties,
            Clock clock
    ) {
        InMemoryManagedFunctionRouteRepository repository = new InMemoryManagedFunctionRouteRepository();
        repository.insertIfAbsent(new ManagedFunctionRouteView(io.saasforge.metadata.MetadataScope.APP,
                1L,
                "demo.echo",
                "v1",
                clock.instant(),
                0,
                properties.targetSnapshots("demo.echo")), null);
        return new RepositoryManagedFunctionRouteSource(repository);
    }

    private static final class CapturingAsyncInvocationSupport implements ManagedFunctionService.AsyncInvocationSupport {

        private final AtomicReference<ManagedFunctionInvokeCommand> lastCommand = new AtomicReference<>();
        private final AtomicReference<FunctionDefinition> lastDefinition = new AtomicReference<>();
        private final AtomicReference<Callable<Map<String, Object>>> lastTask = new AtomicReference<>();

        @Override
        public ManagedFunctionEnvelopeCodec.Writeback createWriteback(ManagedFunctionInvokeCommand command) {
            throw new UnsupportedOperationException("capture-only test double");
        }

        @Override
        public void executeLocalAsync(
                ManagedFunctionInvokeCommand command,
                FunctionDefinition definition,
                Callable<Map<String, Object>> task
        ) {
            lastCommand.set(command);
            lastDefinition.set(definition);
            lastTask.set(task);
        }

        ManagedFunctionInvokeCommand lastCommand() {
            return lastCommand.get();
        }

        FunctionDefinition lastDefinition() {
            return lastDefinition.get();
        }

        Callable<Map<String, Object>> lastTask() {
            return lastTask.get();
        }
    }
}
