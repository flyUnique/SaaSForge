package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseManagedFunctionToolTargets;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteTool;
import io.saasforge.fileparsing.port.toolflow.FileParseToolFunctionDefinitionProvider;
import io.saasforge.managedfunction.adapter.remote.DirectHttpRemoteFunctionInvoker;
import io.saasforge.managedfunction.application.FunctionDefinition;
import io.saasforge.managedfunction.application.FunctionDefinitionRegistry;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSource;
import io.saasforge.managedfunction.application.ManagedFunctionSessionRouting;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseManagedFunctionToolTargetsTest {
    static final class Provider implements FileParseToolFunctionDefinitionProvider {
        final FunctionDefinition definition = new FunctionDefinition("tool.fixture", Set.of(InvocationMode.SYNC, InvocationMode.ASYNC),
                Set.of(ManagedFunctionTransport.DIRECT_HTTP), Duration.ofSeconds(60), 1048576, 1048576,
                input -> "file-parse-tool/v1".equals(input.get("contractVersion")), output -> "file-parse-tool/v1".equals(output.get("contractVersion")));
        public List<FunctionDefinition> definitions() { return List.of(definition); }
        public ExpressionImplementationManifest implementation() {
            return new ExpressionImplementationManifest(Map.of("provider", "sha256:" + FileParseImplementationDigests.of(Provider.class)), Map.of(), Map.of());
        }
    }
    final Provider provider = new Provider();
    final FunctionDefinitionRegistry registry = new FunctionDefinitionRegistry(List.of(provider));
    final ManagedFunctionRouteSource routes = mock(ManagedFunctionRouteSource.class);
    final HttpClient http = client();
    final DirectHttpRemoteFunctionInvoker invoker = new DirectHttpRemoteFunctionInvoker(http,
            new ManagedFunctionEnvelopeCodec(JsonContractSupport.strictMapper()), ignored -> { });
    { org.mockito.Mockito.clearInvocations(http); }
    private static HttpClient client() {
        var value = mock(HttpClient.class); when(value.followRedirects()).thenReturn(HttpClient.Redirect.NEVER); return value;
    }
    final FileParsingProperties properties = new FileParsingProperties();
    final FileParseRemoteTool tool = tool();

    private static FileParseRemoteTool tool() {
        var descriptor = mock(FileParseToolDescriptor.class);
        when(descriptor.code()).thenReturn("remote.fixture"); when(descriptor.version()).thenReturn("1");
        when(descriptor.implementationDigest()).thenReturn("a".repeat(64));
        when(descriptor.effectClass()).thenReturn(FileParseToolDescriptor.EffectClass.EXTERNAL_CALL);
        when(descriptor.portGrants()).thenReturn(Set.of(FileParseToolDescriptor.PortGrant.REMOTE_TOOL));
        when(descriptor.resourceLimits()).thenReturn(FileParseToolDescriptor.ResourceLimits.defaults());
        return new FileParseRemoteTool() {
            public FileParseToolDescriptor descriptor() { return descriptor; }
            public VerifiedRemoteExecution.Producer producer() { return VerifiedRemoteExecution.Producer.MANAGED_FUNCTION; }
            public io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult project(
                    io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput input,
                    io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion completion,
                    Map<String,io.saasforge.fileparsing.core.toolflow.proof.AcceptedArtifactRef> files) { throw new AssertionError("metadata does not project a result"); }
        };
    }
    private static ManagedFunctionTargetSnapshot target(long app, InvocationMode mode) {
        return new ManagedFunctionTargetSnapshot("controlled", ManagedFunctionPlatform.GENERIC, ManagedFunctionTransport.DIRECT_HTTP,
                mode, 1, true, null, null, null, null, URI.create("http://127.0.0.1:" + (9000 + app) + "/invoke"),
                ManagedFunctionSessionRouting.none(), Duration.ofSeconds(60), "registered-1");
    }
    private FileParseManagedFunctionToolTargets targets() {
        return new FileParseManagedFunctionToolTargets(registry, List.of(provider), routes, List.of(invoker), List.of(), properties, Optional.empty());
    }
    private static Map<String, Object> parameters(String version) {
        return Map.of("executionProfile", Map.of("code", "tool.fixture", "version", version, "targetCode", "controlled"));
    }

    @Test void installedNativeProviderCreatesTheActualExecutorWithoutPreparingAnyEffect() {
        when(routes.targetSnapshots(21L,"tool.fixture")).thenReturn(List.of(target(21L,InvocationMode.SYNC)));
        var facts=mock(io.saasforge.managedfunction.port.ManagedFunctionNativeInvocationRepository.class);
        var service=mock(io.saasforge.managedfunction.application.ManagedFunctionNativeInvocationService.class);
        var provider=new io.saasforge.fileparsing.adapter.toolflow.remote.FileParseManagedFunctionToolExecution(targets(),facts,service,
            new io.saasforge.fileparsing.adapter.toolflow.remote.FileParseToolEnvelopeCodec(JsonContractSupport.strictMapper()));
        var resolved=provider.resolve(21L,parameters("registered-1"),tool);
        assertThat(provider.producer()).isEqualTo(VerifiedRemoteExecution.Producer.MANAGED_FUNCTION);
        var invocation=new io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolExecutionProvider.Invocation(
            mock(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease.class),
            mock(io.saasforge.fileparsing.core.toolflow.remote.FileParseRemoteToolSourceSnapshot.class),
            new io.saasforge.asynctask.core.AsyncJobRequester(io.saasforge.security.PrincipalType.SYS_USER,7L),()->{},ignored->List.of(),(identity,slots)->Map.of());
        assertThat(resolved.operation().apply(invocation)).isInstanceOf(io.saasforge.fileparsing.adapter.toolflow.remote.ManagedFunctionToolExecutor.class);
        verifyNoInteractions(facts,service,http);
    }

    @Test void exactAppFunctionRouteAndActualSdkAreFrozenWithoutCallingTheFunction() {
        for (Long app : List.of(21L, 22L)) {
            when(routes.targetSnapshots(app, "tool.fixture")).thenReturn(List.of(target(app, InvocationMode.SYNC)));
            var result = targets().resolve(app, parameters("registered-1"), tool);
            assertThat(result.binding().consumerAppId()).isEqualTo(app);
            assertThat(result.binding().targetCode()).isEqualTo("tool.fixture");
            assertThat(result.binding().targetVersion()).isEqualTo("registered-1");
            assertThat(result.definition()).isSameAs(provider.definition);
            assertThat(result.target().endpoint().getPort()).isEqualTo(9000 + app.intValue());
            assertThat(result.binding().implementation().codeArtifacts()).containsKey("managed-function-tool-runtime");
            assertThat(result.timeout()).isEqualTo(Duration.ofSeconds(60));
        }
        verifyNoInteractions(http);
    }

    @Test void oldFunctionDefinitionsAndMissingActualTransportCannotBecomeToolV1Targets() {
        when(routes.targetSnapshots(21L, "tool.fixture")).thenReturn(List.of(target(21L, InvocationMode.SYNC)));
        var unmarked = new FileParseManagedFunctionToolTargets(registry, List.of(), routes, List.of(invoker), List.of(), properties, Optional.empty());
        assertThatThrownBy(() -> unmarked.resolve(21L, parameters("registered-1"), tool)).isInstanceOf(IllegalArgumentException.class);
        var absent = new FileParseManagedFunctionToolTargets(registry, List.of(provider), routes, List.of(), List.of(), properties, Optional.empty());
        assertThatThrownBy(() -> absent.resolve(21L, parameters("registered-1"), tool)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(http);
    }

    @Test void latestForeignAppAndAsyncWithoutAnActualCallbackEndpointAreRejected() {
        when(routes.targetSnapshots(21L, "tool.fixture")).thenReturn(List.of(target(21L, InvocationMode.SYNC)));
        assertThatThrownBy(() -> targets().resolve(21L, parameters("latest"), tool)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> targets().resolve(22L, parameters("registered-1"), tool)).isInstanceOf(IllegalArgumentException.class);
        when(routes.targetSnapshots(21L, "tool.fixture")).thenReturn(List.of(target(21L, InvocationMode.ASYNC)));
        assertThatThrownBy(() -> targets().resolve(21L, parameters("registered-1"), tool)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(http);
    }

    @Test void resourcePolicyDriftChangesTheFrozenBinding() {
        when(routes.targetSnapshots(21L, "tool.fixture")).thenReturn(List.of(target(21L, InvocationMode.SYNC)));
        var before = targets().resolve(21L, parameters("registered-1"), tool).binding();
        properties.setResourceConcurrency(properties.getResourceConcurrency() + 1);
        var after = targets().resolve(21L, parameters("registered-1"), tool).binding();
        assertThat(after.bindingDigest()).isNotEqualTo(before.bindingDigest()); verifyNoInteractions(http);
    }
}
