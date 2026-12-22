package io.saasforge.ledger.autoconfigure;

import io.saasforge.ledger.adapter.persistence.JdbcLedgerStore;
import io.saasforge.ledger.port.LedgerStore;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import javax.sql.DataSource;

@AutoConfiguration(after = DataSourceAutoConfiguration.class)
@ConditionalOnBean(DataSource.class)
public class LedgerPersistenceAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(LedgerStore.class)
    LedgerStore ledgerStore(DataSource source) { return new JdbcLedgerStore(source); }
}
