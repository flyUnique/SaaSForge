package io.saasforge.fileparsing.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.file.port.InternalArtifactBindingPolicy;
import io.saasforge.fileparsing.adapter.capability.FileParseImageNormalizer;
import io.saasforge.fileparsing.adapter.capability.FileParsePdfInspector;
import io.saasforge.fileparsing.adapter.capability.FileParseZipInspector;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.config.FileParsingProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class FileParsingFoundationAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FileParsingFoundationAutoConfiguration.class));

    @Test
    void enabledParsingAssemblesWithoutContentEncryptionKeys() {
        runner
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void registersFoundationBeansWhenEnabledWithoutContentKeys() {
        runner.withPropertyValues(validEnabledProperties())
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(FileParsingProperties.class);
                    assertThat(context).hasSingleBean(Clock.class);
                    assertThat(context).hasSingleBean(ObjectMapper.class);
                    assertThat(context).hasBean("fileParsingIdSupplier");
                    assertThat(context.getBean("fileParsingIdSupplier")).isInstanceOf(Supplier.class);
                    assertThat(context).hasBean("fileParsingMetricTagAllowlist");
                    Object metricTagAllowlist = context.getBean("fileParsingMetricTagAllowlist");
                    assertThat(metricTagAllowlist).isInstanceOf(Set.class);
                    assertThat(metricTagAllowlist).isEqualTo(Set.of(
                            "profile",
                            "stage",
                            "processor",
                            "target",
                            "outcome",
                            "errorClass",
                            "errorCode",
                            "checkpointType",
                            "artifactRole",
                            "candidateItemState"
                    ));
                    assertThat(context).hasSingleBean(FileParseZipInspector.class);
                    assertThat(context).hasSingleBean(FileParsePdfInspector.class);
                    assertThat(context).hasSingleBean(FileParseImageNormalizer.class);
                    assertThat(context).hasSingleBean(FileParsePayloadJsonCodec.class);
                    assertThat(context).hasSingleBean(io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner.class);
                    assertThat(context).hasSingleBean(io.saasforge.fileparsing.application.quality.FileParseStrategyProofVerifier.class);
                    assertThat(context.getBean(FileParsePayloadJsonCodec.class))
                            .isInstanceOf(FileParsePayloadJsonCodec.class);
                    assertThat(context).hasSingleBean(InternalArtifactBindingPolicy.class);
                    assertThat(context.getBean(InternalArtifactBindingPolicy.class).bizType())
                            .isEqualTo("FILE_PARSE_REQUEST");
                });
    }

    @Test
    void backsOffForUserProvidedClockAndObjectMapper() {
        Clock customClock = Clock.systemUTC();
        ObjectMapper customMapper = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();

        runner.withPropertyValues(validEnabledProperties())
                .withBean(Clock.class, () -> customClock)
                .withBean(ObjectMapper.class, () -> customMapper)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(Clock.class)).isSameAs(customClock);
                    assertThat(context.getBean(ObjectMapper.class)).isSameAs(customMapper);
                });
    }

    @Test void actualFlowRootsUseTheIndependentlyInstalledUnitSourceVerifierInBothApps() {
        var units=org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class);
        var flows=org.mockito.Mockito.mock(io.saasforge.fileparsing.application.quality.FileParseFlowUnitProofVerifier.class);
        runner.withBean(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class,()->units)
                .withBean(io.saasforge.fileparsing.application.quality.FileParseFlowUnitProofVerifier.class,()->flows)
                .run(context->{
                    var service=context.getBean(io.saasforge.fileparsing.application.quality.FileParseStrategyProofVerifier.class);
                    for(long app:java.util.List.of(21L,22L)) {
                        var scope=new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(7L,app,10L);
                        var root=org.mockito.Mockito.mock(io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot.class);
                        var plan=new io.saasforge.fileparsing.core.flow.FileParseUnitPlan("root",110L,java.util.List.of(61L),500L,"handler","flow.extract","1",java.util.Map.of("flow",java.util.Map.of()),"a".repeat(64),null,io.saasforge.fileparsing.core.flow.FileParseUnitKind.ROOT,null);
                        org.mockito.Mockito.when(root.plan()).thenReturn(plan);org.mockito.Mockito.when(units.findByRequest(scope)).thenReturn(java.util.List.of(root));
                        var profile=org.mockito.Mockito.mock(io.saasforge.fileparsing.core.profile.FileParseProfileVersion.class);org.mockito.Mockito.when(profile.appId()).thenReturn(app);
                        var stage=new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,"flow.extract","1","native",1,false,java.util.Map.of("flow",java.util.Map.of()));
                        org.mockito.Mockito.when(profile.stageConfig()).thenReturn(java.util.List.of(stage));
                        service.verifyGroup(scope,110L,profile,7);
                        org.mockito.Mockito.verify(flows).verifyRoot(scope,root,profile,7);
                    }
                });
    }

    private static String[] validEnabledProperties() {
        return new String[]{
                };
    }
}
