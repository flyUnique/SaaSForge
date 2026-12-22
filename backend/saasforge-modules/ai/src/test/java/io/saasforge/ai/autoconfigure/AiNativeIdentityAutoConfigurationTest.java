package io.saasforge.ai.autoconfigure;

import io.saasforge.ai.port.AiNativeIdentityLookup;
import io.saasforge.ai.port.AiNativeModelRepository;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AiNativeIdentityAutoConfigurationTest {
    @Test void ownedLookupDoesNotNeedProviderCredentialsAndDoesNotReplaceTheExistingNativeRepository() {
        var facts=mock(AiNativeModelRepository.class);
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AiNativeIdentityAutoConfiguration.class))
                .withBean(DataSource.class,()->mock(DataSource.class)).withBean(AiNativeModelRepository.class,()->facts)
                .run(context->{assertThat(context).hasNotFailed().hasSingleBean(AiNativeIdentityLookup.class);assertThat(context.getBean(AiNativeModelRepository.class)).isSameAs(facts);});
    }
}
