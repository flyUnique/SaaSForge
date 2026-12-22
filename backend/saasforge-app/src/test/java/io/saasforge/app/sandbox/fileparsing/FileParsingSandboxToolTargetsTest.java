package io.saasforge.app.sandbox.fileparsing;

import io.saasforge.app.sandbox.execution.SandboxProcessExecutionConfigParser;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteTool;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import io.saasforge.sandbox.application.execution.SandboxNativeExecutionService;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.sandbox.port.SandboxNativeExecutionRepository;
import java.time.Instant;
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

class FileParsingSandboxToolTargetsTest {
    private static final String HASH = "a".repeat(64);
    private static final Instant NOW = Instant.parse("2026-11-02T00:00:00Z");
    private final SandboxConfigurationRepository metadata = mock(SandboxConfigurationRepository.class);
    private final SandboxExecutionFacade facade = mock(io.saasforge.sandbox.application.execution.DefaultSandboxExecutionFacade.class);
    private final SandboxNativeExecutionRepository facts = mock(SandboxNativeExecutionRepository.class);
    private final SandboxNativeExecutionService service = mock(SandboxNativeExecutionService.class);
    private final Map<String,Object> parameters = Map.of("executionProfile", Map.of("code","tool-python","version","1"));
    private static final class Software implements FileParseRemoteTool {
        public VerifiedRemoteExecution.Producer producer() { return VerifiedRemoteExecution.Producer.SANDBOX; }
        public FileParseToolDescriptor descriptor() {
            var schema = JsonContractSupport.strictMapper().readTree("{\"type\":\"object\",\"additionalProperties\":false}");
            return new FileParseToolDescriptor("test.sandbox", "1", HASH, Set.of(FileParseStageCode.EXTRACT), Set.of(FileParseExecutionTarget.IN_PROCESS),
                    schema,schema,schema,FileParseToolDescriptor.EffectClass.EXTERNAL_CALL, FileParseToolDescriptor.ResourceLimits.defaults(),Set.of(),
                    FileParseToolDescriptor.ReplayContract.NATIVE_FACT_VERIFY,Set.of(),Set.of(),"tool/v1",
                    new FileParseToolDescriptor.RetryContract(Set.of(),1,true,true),Set.of(FileParseToolDescriptor.PortGrant.REMOTE_TOOL));
        }
        public FileParseToolResult project(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput input,
                io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion completion,
                Map<String,io.saasforge.fileparsing.core.toolflow.proof.AcceptedArtifactRef> artifacts) { throw new AssertionError("metadata only"); }
    }
    private FileParsingSandboxToolTargets targets() {
        var config = SandboxProcessExecutionConfigParser.parseScoped(JsonContractSupport.strictMapper().readTree("""
                {"template":{"scope":"APP","code":"python","version":1},"profile":{"scope":"APP","code":"small","version":1},
                 "providerRoute":{"scope":"APP","code":"route","version":1},"process":{"executable":"python3","args":["tool.py"],
                 "limits":{"cpuCount":1,"memoryBytes":134217728,"outputBytes":1048576,"wallClockTimeoutMillis":30000}},
                 "outputPaths":["workspace/result.json"],"waitTimeoutMillis":30000}
                """), "FILE_PARSE_TOOL_REQUEST");
        FileParsingSandboxToolProfileProvider provider = new FileParsingSandboxToolProfileProvider() {
            public List<Definition> definitions(Long app) { return List.of(new Definition("tool-python", "1", "FILE_PARSE_TOOL", config,
                    new ExpressionImplementationManifest(Map.of("python-sdk","sha256:"+HASH),Map.of(),Map.of()))); }
        };
        return new FileParsingSandboxToolTargets(List.of(provider),metadata,facade,facts,service,new FileParsingProperties(),List.of());
    }
    private void published(long app) {
        when(facade.supportsNativeSelection()).thenReturn(true);when(facade.supportsNativeLimits()).thenReturn(true);when(facade.supportsNativeCapture()).thenReturn(true);
        when(metadata.findTemplate(MetadataScope.APP,app,"python",1)).thenReturn(Optional.of(new SandboxConfigurationRepository.SandboxTemplateRow(
                10L,MetadataScope.APP,app,"python",1,"sha256:"+HASH,"{}",true,NOW,NOW,NOW,0,null,null,null,null)));
        when(metadata.findProfile(MetadataScope.APP,app,"small",1)).thenReturn(Optional.of(new SandboxConfigurationRepository.SandboxProfileRow(
                11L,MetadataScope.APP,app,"small",1,"sha256:"+HASH,60,true,false,true,NOW,NOW,NOW,0,null,null,null,null)));
        when(metadata.findProviderRoute(MetadataScope.APP,app,"route",1)).thenReturn(Optional.of(new SandboxConfigurationRepository.SandboxProviderRouteRow(
                12L,MetadataScope.APP,app,"route",1,MetadataScope.APP,app,"python",1,"sha256:"+HASH,"controlled","1","sha256:"+HASH,"{}",true,NOW,NOW,NOW,0,null,null,null,null)));
    }
    @Test void exactPublishedTargetsAreScopedAndMetadataOnly() {
        published(21L);published(22L);var targets=targets();var software=new Software();
        var first=targets.resolve(21L,parameters,software);var second=targets.resolve(22L,parameters,software);
        assertThat(first.target().consumerAppId()).isEqualTo(21L);assertThat(second.target().consumerAppId()).isEqualTo(22L);
        assertThat(first.target().bindingDigest()).isNotEqualTo(second.target().bindingDigest());
        assertThat(first.operation()).isNotNull();verifyNoInteractions(facts,service);
    }
    @Test void absentNativeCaptureOrForeignMetadataCannotQualify() {
        published(21L);var targets=targets();when(facade.supportsNativeCapture()).thenReturn(false);
        assertThatThrownBy(()->targets.resolve(21L,parameters,new Software())).hasMessage("FLOW_SANDBOX_TOOL_TARGET_UNAVAILABLE");
        when(facade.supportsNativeCapture()).thenReturn(true);
        assertThatThrownBy(()->targets.resolve(22L,parameters,new Software())).hasMessage("FLOW_SANDBOX_TOOL_TARGET_UNAVAILABLE");
        verifyNoInteractions(facts,service);
    }
    @Test void defaultAssemblyExistsWithoutExternalDeclarations() {
        new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(FileParsingSandboxToolTargetsConfiguration.class))
                .withBean(SandboxConfigurationRepository.class, () -> metadata)
                .withBean(SandboxExecutionFacade.class, () -> facade)
                .withBean(SandboxNativeExecutionRepository.class, () -> facts)
                .withBean(SandboxNativeExecutionService.class, () -> service)
                .withBean(FileParsingProperties.class, FileParsingProperties::new)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(FileParsingSandboxToolTargets.class);
                    assertThat(context.getBean(FileParsingSandboxToolTargets.class).producer()).isEqualTo(VerifiedRemoteExecution.Producer.SANDBOX);
                    assertThatThrownBy(() -> context.getBean(FileParsingSandboxToolTargets.class).resolve(21L, parameters, new Software()))
                            .hasMessage("FLOW_SANDBOX_TOOL_TARGET_UNAVAILABLE");
                });
    }

}
