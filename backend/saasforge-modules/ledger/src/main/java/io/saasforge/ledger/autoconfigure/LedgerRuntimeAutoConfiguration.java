package io.saasforge.ledger.autoconfigure;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import io.saasforge.ledger.core.LedgerService;
import io.saasforge.ledger.port.LedgerDefinitionProvider;
import io.saasforge.ledger.port.LedgerEvidenceResolver;
import io.saasforge.ledger.port.LedgerSource;
import io.saasforge.ledger.port.LedgerStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import java.time.Clock;

@AutoConfiguration(after = {LedgerPersistenceAutoConfiguration.class, LedgerBiAutoConfiguration.class})
@ConditionalOnBean(LedgerStore.class)
@EnableConfigurationProperties(LedgerProperties.class)
public class LedgerRuntimeAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    LedgerService ledgerService(ObjectProvider<LedgerDefinitionProvider> definitions, ObjectProvider<LedgerSource> sources,
                                ObjectProvider<LedgerEvidenceResolver> resolvers, LedgerStore store, ObjectProvider<Clock> clock,
                                LedgerProperties properties) {
        return new LedgerService(definitions.orderedStream().flatMap(p -> p.definitions().stream()).toList(),
                sources.orderedStream().toList(), resolvers.orderedStream().toList(), store,
                clock.getIfAvailable(Clock::systemUTC), IdWorker::getId,
                properties.getMaximumRows(), properties.getMaximumBytes(), properties.getRetentionHours());
    }
}
