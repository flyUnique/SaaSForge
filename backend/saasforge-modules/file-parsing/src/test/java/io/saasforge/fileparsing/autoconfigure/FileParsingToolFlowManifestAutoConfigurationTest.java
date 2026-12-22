package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeRawSources;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeInspectionRegistry;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.FileParseDebugStagingRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowManifestPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import java.time.Clock;
import java.util.List;
import java.util.function.Supplier;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingToolFlowManifestAutoConfigurationTest {
    private ApplicationContextRunner runtime() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowDebugProofAutoConfiguration.class,FileParsingToolFlowManifestAutoConfiguration.class))
                .withBean(Clock.class,Clock::systemUTC).withBean("fileParsingIdSupplier",Supplier.class,()->(Supplier<Long>)()->1L)
                .withBean(FileParseFlowPlanResolver.class,()->mock(FileParseFlowPlanResolver.class))
                .withBean(FileParseFlowProofRepository.class,()->mock(FileParseFlowProofRepository.class))
                .withBean(FileParseArtifactRepository.class,()->mock(FileParseArtifactRepository.class))
                .withBean(FileParseGroupRepository.class,()->mock(FileParseGroupRepository.class))
                .withBean(FileParseDebugRepository.class,()->mock(FileParseDebugRepository.class))
                .withBean(FileParseDebugStagingRepository.class,()->mock(FileParseDebugStagingRepository.class))
                .withBean(FileParseFlowNativeInspectionRegistry.class,()->new FileParseFlowNativeInspectionRegistry(List.of()));
    }
    @Test void actualOriginalProofAndManifestMechanismsExistWithoutNativeProviders() {
        runtime().run(context->assertThat(context).hasNotFailed().hasSingleBean(DebugNativeRawSources.class)
                .hasSingleBean(DebugFlowRetainedFileProof.class).hasSingleBean(FileParseFlowManifestPort.class)
                .doesNotHaveBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowHostAdmission.class));
    }
    @Test void explicitManifestAuthorityIsPreserved() {
        var manifest=mock(FileParseFlowManifestPort.class);
        runtime().withBean(FileParseFlowManifestPort.class,()->manifest).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowManifestPort.class);
            assertThat(context.getBean(FileParseFlowManifestPort.class)).isSameAs(manifest);
        });
    }
}
