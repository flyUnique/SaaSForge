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
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class ManagedFunctionServiceLocalSyncTest {

    private ManagedFunctionService service;

    @BeforeEach
    void setUp() {
        ManagedFunctionProperties properties = new ManagedFunctionProperties();
        ManagedFunctionProperties.LogicalFunctionProperties logical = new ManagedFunctionProperties.LogicalFunctionProperties();
        logical.setRouteConfigVersion("v1");
        ManagedFunctionProperties.TargetProperties target = new ManagedFunctionProperties.TargetProperties();
        target.setCode("local-default");
        target.setPlatform("GENERIC");
        target.setTransport("LOCAL");
        target.setSessionRoutingType("NONE");
        target.setInvocationMode("SYNC");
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
                null
        );
    }

    private static ManagedFunctionRouteSource routeSource(
            ManagedFunctionProperties properties,
            Clock clock
    ) {
        long appId = new AppContext(1L, "app-one", "App One", 0L).appId();
        InMemoryManagedFunctionRouteRepository repository = new InMemoryManagedFunctionRouteRepository();
        repository.insertIfAbsent(new ManagedFunctionRouteView(io.saasforge.metadata.MetadataScope.APP,
                appId,
                "demo.echo",
                "v1",
                clock.instant(),
                0,
                properties.targetSnapshots("demo.echo")), null);
        return new RepositoryManagedFunctionRouteSource(repository);
    }

    @Test
    void invokesDemoEchoLocally(CapturedOutput output) {
        ManagedFunctionInvokeResult result = service.invoke(new ManagedFunctionInvokeCommand(
                "demo.echo",
                InvocationMode.SYNC,
                Map.of("message", "hello"),
                "inv-00000000000001",
                "1",
                "1",
                "1",
                "trace-1"
        ));

        assertThat(result.executionStatus()).isEqualTo(ExecutionStatus.COMPLETED);
        assertThat(result.output()).containsEntry("message", "hello");
        assertThat(output.getOut())
                .contains("managedFunctionInvoked functionCode=demo.echo")
                .contains("invocationMode=SYNC")
                .contains("transport=LOCAL")
                .contains("targetCode=local-default")
                .contains("status=COMPLETED")
                .contains("traceId=trace-1")
                .doesNotContain("invocationCode=inv-00000000000001")
                .doesNotContain("hello");
    }

    @Test
    void rejectsUnknownFunction() {
        assertThatThrownBy(() -> service.invoke(new ManagedFunctionInvokeCommand(
                "missing.fn",
                InvocationMode.SYNC,
                Map.of("message", "hello"),
                null,
                "1",
                null,
                null,
                null
        ))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("UNKNOWN_FUNCTION");
    }

    @Test
    void rejectsKnownFunctionWhenAppIdIsMissing() {
        assertThatThrownBy(() -> service.invoke(new ManagedFunctionInvokeCommand(
                "demo.echo",
                InvocationMode.SYNC,
                Map.of("message", "hello"),
                "inv-00000000000002",
                "1",
                "1",
                null,
                null
        ))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("APP_ID_REQUIRED");
    }

    @Test
    void rejectsInvalidInput() {
        assertThatThrownBy(() -> service.invoke(new ManagedFunctionInvokeCommand(
                "demo.echo",
                InvocationMode.SYNC,
                Map.of("message", " "),
                null,
                "1",
                null,
                null,
                null
        ))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("INPUT_INVALID");
    }
}
