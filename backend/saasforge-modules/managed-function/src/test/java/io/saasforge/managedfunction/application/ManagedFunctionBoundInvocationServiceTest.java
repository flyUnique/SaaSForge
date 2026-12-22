package io.saasforge.managedfunction.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.managedfunction.adapter.binding.DefaultManagedFunctionBoundInvocationService;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.domain.ExecutionStatus;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.LocalFunctionExecutor;
import io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManagedFunctionBoundInvocationServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-09-03T00:00:00Z"), ZoneOffset.UTC);
    private static final ManagedFunctionEnvelopeCodec CODEC =
            new ManagedFunctionEnvelopeCodec(new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build());

    @Test
    void invokesPinnedRemoteTargetAndSendsTraceparentOnlyAsTransportHeader() {
        RecordingInvoker invoker = new RecordingInvoker();
        ManagedFunctionBoundInvocationService service = service(invoker, List.of(), definition(
                Set.of(ManagedFunctionTransport.DIRECT_HTTP),
                input -> true,
                output -> true
        ));
        ManagedFunctionRouteBinding binding = binding("pinned-http", ManagedFunctionTransport.DIRECT_HTTP);

        ManagedFunctionInvokeResult result = service.invoke(binding,
                command(Map.of("message", "hello"), "opaque-trace-id"),
                ManagedFunctionTransportHeaders.ofTraceparent(
                        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
                ));

        assertThat(result.executionStatus()).isEqualTo(ExecutionStatus.COMPLETED);
        assertThat(result.output()).containsEntry("ok", true);
        assertThat(invoker.capturedTargetCode).isEqualTo("pinned-http");
        assertThat(invoker.capturedHeaders.traceparent()).contains(
                "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
        );
        assertThat(new String(invoker.capturedEnvelope))
                .doesNotContain("traceparent")
                .doesNotContain("opaque-trace-id");
    }

    @Test
    void explicitProviderRejectsUnsupportedTransportHeaders() {
        UnsupportedHeadersInvoker invoker = new UnsupportedHeadersInvoker();
        ManagedFunctionBoundInvocationService service = service(invoker, List.of(), definition(
                Set.of(ManagedFunctionTransport.DIRECT_HTTP),
                input -> true,
                output -> true
        ));

        ManagedFunctionInvokeResult result = service.invoke(binding("unsupported-http", ManagedFunctionTransport.DIRECT_HTTP),
                command(Map.of("message", "hello"), null),
                ManagedFunctionTransportHeaders.ofTraceparent(
                        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
                ));

        assertThat(result.executionStatus()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(result.error()).isNotNull();
        assertThat(result.error().code()).isEqualTo("UNSUPPORTED_TRANSPORT_HEADERS");
        assertThat(invoker.invokeCount.get()).isZero();
    }

    @Test
    void refusesToReRouteWhenBindingFunctionCodeDoesNotMatchCommand() {
        RecordingInvoker invoker = new RecordingInvoker();
        ManagedFunctionBoundInvocationService service = service(invoker, List.of(), definition(
                Set.of(ManagedFunctionTransport.DIRECT_HTTP),
                input -> true,
                output -> true
        ));

        assertThatThrownBy(() -> service.invoke(new ManagedFunctionRouteBinding(
                        ManagedFunctionRouteReference.app(42L),
                        "sandbox.other",
                        "operation-1",
                        "routes-v1",
                        target("pinned-http", ManagedFunctionTransport.DIRECT_HTTP),
                        "digest-1"
                ),
                command(Map.of("message", "hello"), null),
                ManagedFunctionTransportHeaders.empty()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("FUNCTION_BINDING_MISMATCH");
        assertThat(invoker.invokeCount.get()).isZero();
    }

    @Test
    void localTargetRejectsTransportHeadersBecauseThereIsNoRemoteHeaderBoundary() {
        LocalFunctionExecutor executor = new LocalFunctionExecutor() {
            @Override
            public boolean supports(String functionCode) {
                return true;
            }

            @Override
            public Map<String, Object> execute(Map<String, Object> input) {
                return Map.of("ok", true);
            }
        };
        ManagedFunctionBoundInvocationService service = service(new RecordingInvoker(), List.of(executor), definition(
                Set.of(ManagedFunctionTransport.LOCAL),
                input -> true,
                output -> true
        ));

        ManagedFunctionInvokeResult result = service.invoke(binding("local", ManagedFunctionTransport.LOCAL),
                command(Map.of("message", "hello"), null),
                ManagedFunctionTransportHeaders.ofTraceparent(
                        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
                ));

        assertThat(result.executionStatus()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(result.error()).isNotNull();
        assertThat(result.error().code()).isEqualTo("UNSUPPORTED_TRANSPORT_HEADERS");
    }

    private static ManagedFunctionBoundInvocationService service(
            RemoteFunctionInvoker invoker,
            List<LocalFunctionExecutor> localExecutors,
            FunctionDefinition definition
    ) {
        return new DefaultManagedFunctionBoundInvocationService(
                new FunctionDefinitionRegistry(List.of(() -> List.of(definition))),
                localExecutors,
                List.of(invoker),
                CODEC,
                CLOCK
        );
    }

    private static FunctionDefinition definition(
            Set<ManagedFunctionTransport> transports,
            Predicate<Map<String, Object>> inputValidator,
            Predicate<Map<String, Object>> outputValidator
    ) {
        return new FunctionDefinition(
                "sandbox.cloud-function",
                Set.of(InvocationMode.SYNC),
                transports,
                Duration.ofSeconds(30),
                4096,
                4096,
                inputValidator,
                outputValidator
        );
    }

    private static ManagedFunctionInvokeCommand command(Map<String, Object> input, String traceId) {
        return new ManagedFunctionInvokeCommand(
                "sandbox.cloud-function",
                InvocationMode.SYNC,
                input,
                "invocation-1",
                "job-1",
                "tenant-1",
                "42",
                traceId
        );
    }

    private static ManagedFunctionRouteBinding binding(String targetCode, ManagedFunctionTransport transport) {
        return new ManagedFunctionRouteBinding(
                ManagedFunctionRouteReference.app(42L),
                "sandbox.cloud-function",
                "operation-1",
                "routes-v1",
                target(targetCode, transport),
                "digest-1"
        );
    }

    private static ManagedFunctionTargetSnapshot target(String code, ManagedFunctionTransport transport) {
        return new ManagedFunctionTargetSnapshot(
                code,
                io.saasforge.managedfunction.domain.ManagedFunctionPlatform.GENERIC,
                transport,
                InvocationMode.SYNC,
                1,
                true,
                null,
                transport == ManagedFunctionTransport.DIRECT_HTTP ? null : "cn-hongkong",
                transport == ManagedFunctionTransport.DIRECT_HTTP || transport == ManagedFunctionTransport.LOCAL
                        ? null
                        : "sandbox-function-v1",
                null,
                transport == ManagedFunctionTransport.DIRECT_HTTP
                        ? URI.create("https://" + code + ".example.test/invoke")
                        : null,
                io.saasforge.managedfunction.application.ManagedFunctionSessionRouting.none(),
                Duration.ofSeconds(30),
                "routes-v1"
        );
    }

    private static final class RecordingInvoker implements RemoteFunctionInvoker {

        private final AtomicInteger invokeCount = new AtomicInteger();
        private ManagedFunctionTransportHeaders capturedHeaders;
        private byte[] capturedEnvelope;
        private String capturedTargetCode;

        @Override
        public ManagedFunctionTransport transport() {
            return ManagedFunctionTransport.DIRECT_HTTP;
        }

        @Override
        public ManagedFunctionInvocationOutcome invoke(
                ManagedFunctionTargetSnapshot target,
                byte[] encodedEnvelope,
                boolean async,
                ManagedFunctionTransportHeaders headers
        ) {
            invokeCount.incrementAndGet();
            capturedTargetCode = target.code();
            capturedEnvelope = encodedEnvelope.clone();
            capturedHeaders = headers;
            return new ManagedFunctionInvocationOutcome.Completed(
                    ManagedFunctionInvokeResult.completed(Map.of("ok", true), "remote-request-1")
            );
        }
    }

    private static final class UnsupportedHeadersInvoker implements RemoteFunctionInvoker {

        private final AtomicInteger invokeCount = new AtomicInteger();

        @Override
        public ManagedFunctionTransport transport() {
            return ManagedFunctionTransport.DIRECT_HTTP;
        }

        @Override
        public ManagedFunctionInvocationOutcome invoke(
                ManagedFunctionTargetSnapshot target,
                byte[] encodedEnvelope,
                boolean async,
                ManagedFunctionTransportHeaders headers
        ) {
            if (!headers.isEmpty()) {
                return new ManagedFunctionInvocationOutcome.Rejected("UNSUPPORTED_TRANSPORT_HEADERS", "unsupported transport headers");
            }
            invokeCount.incrementAndGet();
            return new ManagedFunctionInvocationOutcome.Completed(
                    ManagedFunctionInvokeResult.completed(Map.of("ok", true), "test-request-1")
            );
        }
    }
}
