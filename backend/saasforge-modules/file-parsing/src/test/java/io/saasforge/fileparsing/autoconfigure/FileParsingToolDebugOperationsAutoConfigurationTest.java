package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.toolflow.transform.NormalizeCandidateTool;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugOperationRegistry;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParsingToolDebugOperationsAutoConfigurationTest {
    @Test void realAdaptersRegisterWithoutSelfConditionsAndMissingResourcesAreExplicitlyUnavailable() {
        var json=JsonContractSupport.strictMapper();
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolDebugOperationsAutoConfiguration.class))
                .withBean(ObjectMapper.class,()->json).withBean(FileParseProjectionTransformRegistry.class,()->FileParseProjectionTransformRegistry.builtins(json))
                .withBean(FileParseToolRegistry.class,()->new FileParseToolRegistry(List.of(new NormalizeCandidateTool())))
                .run(context->{
                    assertThat(context).hasNotFailed().hasSingleBean(ToolDebugOperationRegistry.class);
                    var registry=context.getBean(ToolDebugOperationRegistry.class);assertThat(registry.list()).hasSize(1);
                    var original=context.getBean(FileParseToolRegistry.class).require("candidate.normalize","1");
                    var operation=registry.find("candidate.normalize","1").orElseThrow();
                    assertThat(operation.descriptor()).isEqualTo(original.descriptor());
                    assertThat(registry.capability(user(),"candidate.normalize","1").supported()).isFalse();
                    assertThat(registry.capability(user(),"candidate.normalize","1").unavailableReason()).isEqualTo("TOOL_DEBUG_RESOURCE_RUNTIME_UNAVAILABLE");
                    assertThatThrownBy(()->registry.capability(user(),"candidate.normalize","2")).isInstanceOf(IllegalArgumentException.class);
                    assertThatThrownBy(()->registry.capability(user(),"candidate.normalize","missing")).isInstanceOf(IllegalArgumentException.class);
                });
    }
    @Test void explicitDebugOperationRequiresTheSameExactCatalogDescriptor() {
        var operation=org.mockito.Mockito.mock(io.saasforge.fileparsing.port.tooldebug.ToolDebugOperation.class);
        org.mockito.Mockito.when(operation.descriptor()).thenReturn(new NormalizeCandidateTool().descriptor());
        assertThatThrownBy(()->new ToolDebugOperationRegistry(List.of(operation),new FileParseToolRegistry(List.of())))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void explicitAdapterCannotAdvertiseAChangedCapabilityIdentity() {
        var tool=new NormalizeCandidateTool();var operation=org.mockito.Mockito.mock(io.saasforge.fileparsing.port.tooldebug.ToolDebugOperation.class);
        org.mockito.Mockito.when(operation.descriptor()).thenReturn(tool.descriptor());
        org.mockito.Mockito.when(operation.capability()).thenReturn(new io.saasforge.fileparsing.port.tooldebug.ToolDebugOperation.Capability("candidate.normalize","1","b".repeat(64),true,null,"JSON",Set.of(),1024,tool.descriptor().inputSchema(),tool.descriptor().parameterSchema(),false,Set.of()));
        assertThatThrownBy(()->new ToolDebugOperationRegistry(List.of(operation),new FileParseToolRegistry(List.of(tool)))).isInstanceOf(IllegalArgumentException.class);
    }
    private static SecurityContext user() {return new SecurityContext(new TenantContext(7L,"tenant","BUSINESS","Tenant",0),new AppContext(10L,"app","App",0),
            new SecurityActor(PrincipalType.SYS_USER,88L,"User","ADMIN"),Set.of(),Set.of(),List.of(),"trace");}
}
