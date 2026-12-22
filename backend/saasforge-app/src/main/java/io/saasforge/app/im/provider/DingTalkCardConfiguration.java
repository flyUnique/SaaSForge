package io.saasforge.app.im.provider;

import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.app.im.stream.ImEventService;
import io.saasforge.im.autoconfigure.ImClock;
import io.saasforge.im.autoconfigure.ImTransactions;
import io.saasforge.im.port.ImAgentPort;
import io.saasforge.im.port.ImIdentityPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.Duration;

public final class DingTalkCardConfiguration {
    @Bean
    DingTalkCardStore dingTalkCardStore(JdbcTemplate jdbc) { return new DingTalkCardStore(jdbc); }

    @Bean
    DingTalkCardDelivery dingTalkCardDelivery(DingTalkCardStore cards, ImProviderStore store, ImProviderAdapter.Transport transport,
            ImApplicationPolicy policy, ImIdentityPort identities, ObjectProvider<ImEventService> streams,
            ObjectProvider<ImAgentPort> agents, ImProviderJobScheduler jobs, @Qualifier("imTransactions") ImTransactions tx,
            @Qualifier("imClock") ImClock clock) {
        return new DingTalkCardDelivery(cards, store, transport, policy, identities,
                streams::getObject, agents::getObject, tx.operations(), clock.clock(), jobs);
    }

    @Bean
    DingTalkCardJobs dingTalkCardJobs(DingTalkCardStore cards, DingTalkCardDelivery delivery, ImProviderJobScheduler jobs,
            ImApplicationPolicy policy, @Qualifier("imClock") ImClock clock,
            @Value("${saasforge.im.provider-card-reconcile-delay-ms:1500}") long delayMillis) {
        return new DingTalkCardJobs(cards, delivery, jobs, policy, clock.clock(), Duration.ofMillis(delayMillis));
    }
}
