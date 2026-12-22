package io.saasforge.ai.autoconfigure;

import io.saasforge.ai.application.NativeAiModelTurnService;
import io.saasforge.ai.port.AiInvocationDebugRepository;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.ai.port.AiNativeModelTargetResolver;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AiNativeAutoConfigurationTest {
    private ApplicationContextRunner persistence() {
        var source=mock(DataSource.class);
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AiNativeAutoConfiguration.class))
                .withBean(DataSource.class,()->source).withBean(PlatformTransactionManager.class,()->new DataSourceTransactionManager(source))
                .withBean(AiInvocationDebugRepository.class,()->mock(AiInvocationDebugRepository.class));
    }
    @Test void ownedFactsUseTheExistingRetentionSettingWithoutRequiringProviderCredentials() {
        persistence().withPropertyValues("saasforge.ai.governed-response-retention=PT8H")
                .run(context->assertThat(context).hasNotFailed().hasSingleBean(AiNativeModelRepository.class)
                        .doesNotHaveBean(NativeAiModelTurnService.class));
    }
    @Test void anExplicitQualifiedTargetResolverEnablesTheNativeService() {
        persistence().withBean(AiNativeModelTargetResolver.class,()->mock(AiNativeModelTargetResolver.class))
                .run(context->assertThat(context).hasNotFailed().hasSingleBean(NativeAiModelTurnService.class));
    }
    @Test void explicitRepositoryAndPayloadSettingsRemainAuthoritative() {
        var custom=mock(AiNativeModelRepository.class);
        persistence().withBean(AiNativeModelRepository.class,()->custom).run(context->{
            assertThat(context).hasNotFailed();assertThat(context.getBean(AiNativeModelRepository.class)).isSameAs(custom);});
    }
}
