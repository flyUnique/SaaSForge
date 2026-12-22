package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseDebugFlowAuthority;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class FileParsingToolFlowDebugAuthorityAutoConfigurationTest {
    final ApplicationContextRunner runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowDebugAuthorityAutoConfiguration.class));
    @Test void actualNativeAuthorityExistsWithoutAnyModuleFlagOrProviderCredential() {
        var persistence=mock(FileParseFlowPersistenceSupport.class);var debug=mock(FileParseDebugRepository.class);
        runner.withBean(FileParseFlowPersistenceSupport.class,()->persistence).withBean(FileParseDebugRepository.class,()->debug)
                .run(context->{assertThat(context).hasNotFailed().hasSingleBean(FileParseDebugFlowAuthorityPort.class);assertThat(context.getBean(FileParseDebugFlowAuthorityPort.class)).isInstanceOf(MybatisFileParseDebugFlowAuthority.class);verifyNoInteractions(persistence,debug);});
    }
    @Test void missingActualNativePersistenceDoesNotCreateAnAlternativeAuthority() {
        runner.withBean(FileParseDebugRepository.class,()->mock(FileParseDebugRepository.class))
                .run(context->assertThat(context).hasNotFailed().doesNotHaveBean(FileParseDebugFlowAuthorityPort.class));
    }
    @Test void explicitOwnerAuthorityRemainsTheOnlyAuthority() {
        var custom=mock(FileParseDebugFlowAuthorityPort.class);
        runner.withBean(FileParseFlowPersistenceSupport.class,()->mock(FileParseFlowPersistenceSupport.class)).withBean(FileParseDebugRepository.class,()->mock(FileParseDebugRepository.class))
                .withBean(FileParseDebugFlowAuthorityPort.class,()->custom).run(context->{assertThat(context).hasNotFailed().hasSingleBean(FileParseDebugFlowAuthorityPort.class);assertThat(context.getBean(FileParseDebugFlowAuthorityPort.class)).isSameAs(custom);});
    }
}
