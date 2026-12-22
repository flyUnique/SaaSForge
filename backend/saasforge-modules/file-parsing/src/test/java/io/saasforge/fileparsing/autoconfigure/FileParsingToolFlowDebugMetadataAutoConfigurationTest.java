package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofMetadataPort;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class FileParsingToolFlowDebugMetadataAutoConfigurationTest {
    final DebugFlowOwnerAdapter owners=mock(DebugFlowOwnerAdapter.class);
    ApplicationContextRunner runner() {return runner(false);}
    ApplicationContextRunner runner(boolean dependentSource) {
        var runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowDebugMetadataAutoConfiguration.class))
                .withBean(DebugFlowOwnerAdapter.class,()->owners).withBean(FileParseToolRegistry.class,()->new FileParseToolRegistry(List.of()))
                .withBean("fileParseFlowRuntimeImplementation",ExpressionImplementationManifest.class,()->new ExpressionImplementationManifest(Map.of("test","sha256:"+"a".repeat(64)),Map.of(),Map.of()));
        for(Class<?> type:List.of(io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileReuse.class,
                io.saasforge.fileparsing.port.FileParseDebugRepository.class,
                io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeInspectionRegistry.class,
                io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort.class))runner=add(runner,type);
        if(dependentSource)runner=runner.withUserConfiguration(SourceDependingOnProof.class);
        else runner=add(runner,io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess.class);
        return runner;
    }
    // Registered explicitly by this runner; it must not become a broad-scan component.
    static class SourceDependingOnProof {
        @org.springframework.context.annotation.Bean
        io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess source(
                @org.springframework.beans.factory.annotation.Qualifier("fileParseDebugProofMetadata") FileParseFlowProofMetadataPort.Registration metadata) {
            return mock(io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess.class);
        }
    }
    @Test void sourceMetadataMayUseTheProofRegistryWithoutEagerlyResolvingItsOwnSource() {
        runner(true).withBean(DebugFlowRetainedFileProof.class,()->mock(DebugFlowRetainedFileProof.class))
                .run(context->assertThat(context).hasNotFailed().hasSingleBean(io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess.class));
    }
    @Test void onlyTheActualDebugOwnerIsRegisteredWithoutNativeOrFileExecution() {
        runner().withBean(DebugFlowRetainedFileProof.class,()->mock(DebugFlowRetainedFileProof.class)).run(context->{
            assertThat(context).hasNotFailed();var row=context.getBean("fileParseDebugProofMetadata",FileParseFlowProofMetadataPort.Registration.class);
            assertThat(row.owners()).isEqualTo(Set.of(FileParseFlowOwner.Kind.DEBUG_CASE));
            assertThat(row.source().supports(FileParseFlowOwner.Kind.DEBUG_CASE)).isTrue();
            assertThat(row.source().supports(FileParseFlowOwner.Kind.PRODUCTION_UNIT)).isFalse();
            assertThat(context).doesNotHaveBean(FileParseFlowProofMetadataPort.class);
            verifyNoInteractions(owners);
        });
    }
    @Test void missingOriginalFileProofCannotInstallAQualifiedDebugSource() {
        runner().run(context->assertThat(context).hasNotFailed().doesNotHaveBean("fileParseDebugProofMetadata"));
    }
    @Test void anExplicitIndependentRegistrationIsPreserved() {
        var custom=new FileParseFlowProofMetadataPort.Registration(Set.of(FileParseFlowOwner.Kind.DEBUG_CASE),mock(FileParseFlowProofMetadataPort.class));
        runner().withBean(DebugFlowRetainedFileProof.class,()->mock(DebugFlowRetainedFileProof.class))
                .withBean("fileParseDebugProofMetadata",FileParseFlowProofMetadataPort.Registration.class,()->custom)
                .run(context->assertThat(context.getBean("fileParseDebugProofMetadata")).isSameAs(custom));
    }
    private static <T> ApplicationContextRunner add(ApplicationContextRunner runner,Class<T> type) {return runner.withBean(type,()->mock(type));}
}
