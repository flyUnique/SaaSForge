package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseManagedFunctionToolExecution;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseManagedFunctionToolTargets;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteToolFiles;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteArtifacts;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseToolEnvelopeCodec;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.managedfunction.application.FunctionDefinitionRegistry;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSource;
import io.saasforge.managedfunction.application.ManagedFunctionNativeInvocationService;
import io.saasforge.managedfunction.port.ManagedFunctionNativeInvocationRepository;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class FileParsingToolFlowRemoteAutoConfigurationTest {
    @Test void actualTargetAndNativeProducerMechanismsAssembleWithNoConfiguredExternalTarget() {
        var routes=mock(ManagedFunctionRouteSource.class);var facts=mock(ManagedFunctionNativeInvocationRepository.class);
        var service=mock(ManagedFunctionNativeInvocationService.class);
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingManagedToolTargetsAutoConfiguration.class))
            .withBean(FunctionDefinitionRegistry.class,()->new FunctionDefinitionRegistry(List.of()))
            .withBean(ManagedFunctionRouteSource.class,()->routes).withBean(ManagedFunctionNativeInvocationRepository.class,()->facts)
            .withBean(ManagedFunctionNativeInvocationService.class,()->service)
            .withBean(FileParseToolEnvelopeCodec.class,()->new FileParseToolEnvelopeCodec(io.saasforge.common.json.JsonContractSupport.strictMapper()))
            .run(context->{assertThat(context).hasNotFailed().hasSingleBean(FileParseManagedFunctionToolTargets.class).hasSingleBean(FileParseManagedFunctionToolExecution.class);
                verifyNoInteractions(routes,facts,service);});
    }
    @Test void productionRemoteFactoryRequiresActualOwnerAndFilePublicationDependencies() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowProductionRemoteAutoConfiguration.class))
            .run(context->assertThat(context).hasNotFailed().doesNotHaveBean(FileParseRemoteToolFiles.class)
                .doesNotHaveBean(FileParseRemoteArtifacts.class).doesNotHaveBean("fileParseProductionRemoteInvocationFactory"));
    }
}
