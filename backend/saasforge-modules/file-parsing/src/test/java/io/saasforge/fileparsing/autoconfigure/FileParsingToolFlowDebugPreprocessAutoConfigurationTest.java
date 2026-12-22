package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFileWriter;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowInvocationBindings;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowPreprocessBindings;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowPreprocessInvocation;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolReader;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowInvocationFactory;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class FileParsingToolFlowDebugPreprocessAutoConfigurationTest {
    final DebugFlowInvocationBindings qualified=mock(DebugFlowInvocationBindings.class);
    final DebugFlowFileWriter writer=mock(DebugFlowFileWriter.class);
    ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowDebugPreprocessAutoConfiguration.class))
                .withBean(DebugFlowInvocationBindings.class,()->qualified).withBean(DebugFlowToolSources.class,()->mock(DebugFlowToolSources.class))
                .withBean(DebugFlowOwnerAdapter.class,()->mock(DebugFlowOwnerAdapter.class)).withBean(DebugFlowSourceAccess.class,()->mock(DebugFlowSourceAccess.class))
                .withBean(DebugFlowToolReader.class,()->mock(DebugFlowToolReader.class)).withBean(FileParsePreprocessRegistry.class,()->mock(FileParsePreprocessRegistry.class))
                .withBean(FileParseResourceAdmission.class,()->mock(FileParseResourceAdmission.class)).withBean(FileParseResourceCalls.class,()->mock(FileParseResourceCalls.class))
                .withBean("fileParseFlowCpuPolicy",FileParseResourcePolicy.class,()->mock(FileParseResourcePolicy.class))
                .withBean(FileParseToolRegistry.class,()->new FileParseToolRegistry(List.of(new io.saasforge.fileparsing.adapter.toolflow.preprocess.PdfInspectTool(),
                        new io.saasforge.fileparsing.adapter.toolflow.preprocess.RegionCropTool(),new io.saasforge.fileparsing.adapter.toolflow.extract.NativeExtractTool())));
    }
    @Test void onlyActualRegisteredAtomicToolsGetTheIndependentDebugOwnerFactory() {
        runner().withBean(DebugFlowFileWriter.class,()->writer).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(DebugFlowPreprocessInvocation.BindingResolver.class);
            assertThat(context.getBean(DebugFlowPreprocessInvocation.BindingResolver.class)).isInstanceOf(DebugFlowPreprocessBindings.class);
            var registrations=context.getBean("fileParseDebugPreprocessInvocationFactory",FileParseFlowInvocationFactory.class).registrations(context.getBean(FileParseToolRegistry.class));
            assertThat(registrations).singleElement().satisfies(row->{assertThat(row.owners()).isEqualTo(Set.of(FileParseFlowOwner.Kind.DEBUG_CASE));assertThat(row.tools()).containsExactlyInAnyOrder(new ToolRef("pdf.inspect","1"),new ToolRef("region.crop","1"));});
            verifyNoInteractions(qualified,writer);
        });
    }
    @Test void missingNativeWriterDoesNotCreateAPublishableInvocationFactory() {
        runner().run(context->assertThat(context).hasNotFailed().doesNotHaveBean("fileParseDebugPreprocessInvocationFactory"));
    }
    @Test void explicitNativeBindingResolverIsPreserved() {
        var custom=mock(DebugFlowPreprocessInvocation.BindingResolver.class);
        runner().withBean(DebugFlowFileWriter.class,()->writer).withBean(DebugFlowPreprocessInvocation.BindingResolver.class,()->custom)
                .run(context->{assertThat(context).hasNotFailed().hasSingleBean(DebugFlowPreprocessInvocation.BindingResolver.class);assertThat(context.getBean(DebugFlowPreprocessInvocation.BindingResolver.class)).isSameAs(custom);});
    }
}
