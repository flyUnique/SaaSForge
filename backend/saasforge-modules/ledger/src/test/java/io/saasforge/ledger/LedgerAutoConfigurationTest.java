package io.saasforge.ledger;

import io.saasforge.ledger.autoconfigure.LedgerPersistenceAutoConfiguration;
import io.saasforge.ledger.autoconfigure.LedgerRuntimeAutoConfiguration;
import io.saasforge.ledger.core.LedgerService;
import io.saasforge.ledger.port.LedgerStore;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import javax.sql.DataSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class LedgerAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
            .withConfiguration(AutoConfigurations.of(LedgerPersistenceAutoConfiguration.class, LedgerRuntimeAutoConfiguration.class))
            .withBean(DataSource.class, () -> mock(DataSource.class));

    @Test void defaultCapabilityRequiresNoSwitchAndRegistersNoBusinessProviders() {
        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(LedgerStore.class).hasSingleBean(LedgerService.class);
            assertThat(context.getBean(LedgerService.class).catalog(LedgerServiceTest.context(1, 2, 3))).isEmpty();
        });
    }
}
