package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.adapter.binding.DefaultManagedFunctionBoundInvocationService;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.LocalFunctionExecutor;
import io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ManagedFunctionInvocationAdmissionTest {
    private static final String FUNCTION = "test.function";
    private static final ManagedFunctionEnvelopeCodec CODEC = new ManagedFunctionEnvelopeCodec(new JsonMapper());
    private final AtomicInteger executions = new AtomicInteger();

    @Test
    void selectedInvocationStillEnforcesSchemaModeAndCurrentAppRoute() {
        var sync = target(InvocationMode.SYNC, ManagedFunctionTransport.LOCAL);
        var bounded = service(InvocationMode.SYNC, 1, 1024, Map.of(), List.of());
        assertThatThrownBy(() -> bounded.invokeSelected(command(InvocationMode.SYNC, Map.of("key", "value")), sync))
                .hasMessageContaining("INPUT_TOO_LARGE");
        var service = service(InvocationMode.SYNC, 1024, 1024, Map.of(), List.of());
        assertThatThrownBy(() -> service.invokeSelected(command(InvocationMode.ASYNC, Map.of()), sync))
                .hasMessageContaining("TARGET_MODE_MISMATCH");
        var unavailable = service(InvocationMode.ASYNC, 1024, 1024, Map.of(), List.of());
        assertThatThrownBy(() -> unavailable.invokeSelected(command(InvocationMode.SYNC, Map.of()), sync))
                .hasMessageContaining("TARGET_CHANGED");
        var otherApp = new ManagedFunctionInvokeCommand(FUNCTION, InvocationMode.SYNC, Map.of(), "inv-1", "9001", "7", "43", null);
        assertThatThrownBy(() -> service(InvocationMode.SYNC, 1024, 1024, Map.of(), List.of()).invokeSelected(otherApp, sync))
                .hasMessageContaining("TARGET_CHANGED");
        assertThat(executions).hasValue(0);
        assertThat(service(InvocationMode.SYNC, 1024, 1024, Map.of("ok", true), List.of())
                .invokeSelected(command(InvocationMode.SYNC, Map.of()), sync).output()).containsEntry("ok", true);
    }

    @Test
    void ordinaryInvocationRejectsTargetOfAnotherModeBeforeExecution() {
        ManagedFunctionService service = service(InvocationMode.ASYNC, 1024, 1024, Map.of("ok", true), List.of());
        assertThatThrownBy(() -> service.invoke(command(InvocationMode.SYNC, Map.of())))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("invocationMode");
        assertThat(executions).hasValue(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\\\\\\\\\\\\\\\\", "中文😀中文😀"})
    void ordinaryAndBoundInputsUseActualJsonUtf8Bytes(String text) {
        Map<String, Object> input = Map.of("value", text);
        int bytes = new JsonMapper().writeValueAsBytes(input).length;
        ManagedFunctionService service = service(InvocationMode.SYNC, bytes - 1, 1024, Map.of(), List.of());
        assertThatThrownBy(() -> service.invoke(command(InvocationMode.SYNC, input)))
                .hasMessageContaining("INPUT_TOO_LARGE");
        assertThatThrownBy(() -> bound(bytes - 1, 1024, Map.of()).invoke(binding(),
                command(InvocationMode.SYNC, input), ManagedFunctionTransportHeaders.empty()))
                .hasMessageContaining("INPUT_TOO_LARGE");
        assertThat(executions).hasValue(0);
    }

    @Test
    void ordinaryAndBoundOutputsUseActualJsonUtf8BytesAtExactBoundary() {
        Map<String, Object> output = Map.of("value", "\\\\\\\\\\\\\\\\中文😀");
        int bytes = new JsonMapper().writeValueAsBytes(output).length;
        assertThatThrownBy(() -> service(InvocationMode.SYNC, 1024, bytes - 1, output, List.of())
                .invoke(command(InvocationMode.SYNC, Map.of())))
                .hasMessageContaining("OUTPUT_TOO_LARGE");
        assertThatThrownBy(() -> bound(1024, bytes - 1, output).invoke(binding(),
                command(InvocationMode.SYNC, Map.of()), ManagedFunctionTransportHeaders.empty()))
                .hasMessageContaining("OUTPUT_TOO_LARGE");
        assertThat(service(InvocationMode.SYNC, 1024, bytes, output, List.of())
                .invoke(command(InvocationMode.SYNC, Map.of())).output()).isEqualTo(output);
    }

    @Test
    void asyncRemoteCompletedOutputMustPassTheSameValidator() {
        RemoteFunctionInvoker invoker = mock(RemoteFunctionInvoker.class);
        when(invoker.transport()).thenReturn(ManagedFunctionTransport.DIRECT_HTTP);
        when(invoker.invoke(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq(true), org.mockito.ArgumentMatchers.any()))
                .thenReturn(new RemoteFunctionInvoker.ManagedFunctionInvocationOutcome.Completed(
                        ManagedFunctionInvokeResult.completed(Map.of("value", "\\".repeat(30)), "remote-1")));
        ManagedFunctionService.AsyncInvocationSupport support = mock(ManagedFunctionService.AsyncInvocationSupport.class);
        when(support.createWriteback(org.mockito.ArgumentMatchers.any())).thenReturn(
                new ManagedFunctionEnvelopeCodec.Writeback("https://api.test", "token", Instant.now().plusSeconds(30)));
        var target = target(InvocationMode.ASYNC, ManagedFunctionTransport.DIRECT_HTTP);
        var service = new ManagedFunctionService(registry(1024, 40), new ManagedFunctionRouteSelector(),
                source(target), List.of(), List.of(invoker), CODEC, Clock.systemUTC(), support);
        assertThatThrownBy(() -> service.invoke(command(InvocationMode.ASYNC, Map.of())))
                .hasMessageContaining("OUTPUT_TOO_LARGE");
    }

    private ManagedFunctionService service(InvocationMode mode, int input, int output,
            Map<String, Object> result, List<RemoteFunctionInvoker> invokers) {
        return new ManagedFunctionService(registry(input, output), new ManagedFunctionRouteSelector(),
                source(target(mode, ManagedFunctionTransport.LOCAL)),
                List.of(executor(result)), invokers, CODEC, Clock.systemUTC(), null);
    }

    private DefaultManagedFunctionBoundInvocationService bound(int input, int output, Map<String, Object> result) {
        return new DefaultManagedFunctionBoundInvocationService(registry(input, output), List.of(executor(result)),
                List.of(), CODEC, Clock.systemUTC());
    }

    private LocalFunctionExecutor executor(Map<String, Object> output) {
        return new LocalFunctionExecutor() {
            public boolean supports(String code) { return FUNCTION.equals(code); }
            public Map<String, Object> execute(Map<String, Object> input) { executions.incrementAndGet(); return output; }
        };
    }

    private static FunctionDefinitionRegistry registry(int input, int output) {
        return new FunctionDefinitionRegistry(List.of(() -> List.of(new FunctionDefinition(FUNCTION,
                Set.of(InvocationMode.SYNC, InvocationMode.ASYNC),
                Set.of(ManagedFunctionTransport.LOCAL, ManagedFunctionTransport.DIRECT_HTTP),
                Duration.ofSeconds(30), input, output, value -> true, value -> true))));
    }

    private static ManagedFunctionInvokeCommand command(InvocationMode mode, Map<String, Object> input) {
        return new ManagedFunctionInvokeCommand(FUNCTION, mode, input, "inv-1", "9001", "7", "42", null);
    }

    private static ManagedFunctionRouteSource source(ManagedFunctionTargetSnapshot target) {
        ManagedFunctionRouteSource source = mock(ManagedFunctionRouteSource.class);
        when(source.targetSnapshots(42L, FUNCTION)).thenReturn(List.of(target));
        return source;
    }

    private static ManagedFunctionRouteBinding binding() {
        return new ManagedFunctionRouteBinding(ManagedFunctionRouteReference.app(42L), FUNCTION, "inv-1", "v1",
                target(InvocationMode.SYNC, ManagedFunctionTransport.LOCAL), "digest");
    }

    private static ManagedFunctionTargetSnapshot target(InvocationMode mode, ManagedFunctionTransport transport) {
        return new ManagedFunctionTargetSnapshot("target", ManagedFunctionPlatform.GENERIC, transport, mode, 1, true,
                null, null, null, null, transport == ManagedFunctionTransport.LOCAL ? null : URI.create("https://api.test"),
                ManagedFunctionSessionRouting.none(), Duration.ofSeconds(30), "v1");
    }
}
