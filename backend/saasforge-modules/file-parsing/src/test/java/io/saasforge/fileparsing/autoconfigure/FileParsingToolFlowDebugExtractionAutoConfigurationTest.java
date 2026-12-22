package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFileWriter;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowInvocationBindings;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowExtractionBindings;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowExtractionInvocation;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolReader;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;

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

class FileParsingToolFlowDebugExtractionAutoConfigurationTest {
    final DebugFlowInvocationBindings qualified=mock(DebugFlowInvocationBindings.class);
    final DebugFlowFileWriter writer=mock(DebugFlowFileWriter.class);
    ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowDebugExtractionAutoConfiguration.class))
                .withBean(DebugFlowInvocationBindings.class,()->qualified).withBean(DebugFlowToolSources.class,()->mock(DebugFlowToolSources.class))
                .withBean(DebugFlowOwnerAdapter.class,()->mock(DebugFlowOwnerAdapter.class)).withBean(DebugFlowSourceAccess.class,()->mock(DebugFlowSourceAccess.class))
                .withBean(DebugFlowToolReader.class,()->mock(DebugFlowToolReader.class))
                .withBean(io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService.class,()->mock(io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService.class))
                .withBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver.class,()->mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver.class))
                .withBean(io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof.class,()->mock(io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof.class))
                .withBean(FileParseResourceAdmission.class,()->mock(FileParseResourceAdmission.class)).withBean(FileParseResourceCalls.class,()->mock(FileParseResourceCalls.class))
                .withBean("fileParseFlowCpuPolicy",FileParseResourcePolicy.class,()->mock(FileParseResourcePolicy.class))
                .withBean(FileParseToolRegistry.class,()->new FileParseToolRegistry(List.of(new io.saasforge.fileparsing.adapter.toolflow.extract.OcrExtractTool(),
                        new io.saasforge.fileparsing.adapter.toolflow.extract.MultimodalExtractTool(),new io.saasforge.fileparsing.adapter.toolflow.extract.NativeExtractTool())));
    }
    @Test void onlyActualRegisteredAtomicToolsGetTheIndependentDebugOwnerFactory() {
        runner().withBean(DebugFlowFileWriter.class,()->writer).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(DebugFlowExtractionInvocation.BindingResolver.class);
            assertThat(context.getBean(DebugFlowExtractionInvocation.BindingResolver.class)).isInstanceOf(DebugFlowExtractionBindings.class);
            var registrations=context.getBean("fileParseDebugExtractionInvocationFactory",FileParseFlowInvocationFactory.class).registrations(context.getBean(FileParseToolRegistry.class));
            assertThat(registrations).singleElement().satisfies(row->{assertThat(row.owners()).isEqualTo(Set.of(FileParseFlowOwner.Kind.DEBUG_CASE));assertThat(row.tools()).containsExactlyInAnyOrder(new ToolRef("document.native-extract","1"));});
            verifyNoInteractions(qualified,writer);
        });
    }
    @Test void missingNativeWriterDoesNotCreateAPublishableInvocationFactory() {
        runner().run(context->assertThat(context).hasNotFailed().doesNotHaveBean("fileParseDebugExtractionInvocationFactory"));
    }
    @Test void providerFactoriesRequireBothNativeExecutorAndCurrentTargetResolver() {
        var service=io.saasforge.ocr.application.NativeOcrRecognitionService.class;
        var target=io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets.class;
        var facts=io.saasforge.ocr.port.OcrNativeRecognitionRepository.class;
        runner().withBean(DebugFlowFileWriter.class,()->writer).withBean(service,()->mock(service)).withBean(target,()->mock(target))
                .withBean(facts,()->mock(facts)).run(context->{
            var registrations=context.getBean("fileParseDebugExtractionInvocationFactory",FileParseFlowInvocationFactory.class).registrations(context.getBean(FileParseToolRegistry.class));
            assertThat(registrations).singleElement().satisfies(row->assertThat(row.tools()).containsExactlyInAnyOrder(new ToolRef("document.native-extract","1"),new ToolRef("document.ocr-extract","1")));
        });
    }
    @Test void explicitNativeBindingResolverIsPreserved() {
        var custom=mock(DebugFlowExtractionInvocation.BindingResolver.class);
        runner().withBean(DebugFlowFileWriter.class,()->writer).withBean(DebugFlowExtractionInvocation.BindingResolver.class,()->custom)
                .run(context->{assertThat(context).hasNotFailed().hasSingleBean(DebugFlowExtractionInvocation.BindingResolver.class);assertThat(context.getBean(DebugFlowExtractionInvocation.BindingResolver.class)).isSameAs(custom);});
    }
}
