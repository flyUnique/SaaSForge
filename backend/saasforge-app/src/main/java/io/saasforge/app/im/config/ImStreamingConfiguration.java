package io.saasforge.app.im.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.app.im.web.ImUiQueries;
import io.saasforge.app.web.config.WebDateTimeProperties;
import io.saasforge.app.web.config.WebJsonMapper;
import io.saasforge.im.application.ImAccess;
import io.saasforge.im.autoconfigure.ImClock;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.im.port.ImContentCodec;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.jdbc.core.JdbcTemplate;

@AutoConfiguration(afterName = {
        "io.saasforge.app.im.config.ImPlatformConfiguration",
        "io.saasforge.im.autoconfigure.ImApplicationAutoConfiguration"
})
@ConditionalOnBean({ImApplicationPolicy.class, ImUiQueries.class, ImAccess.class, ImIdentityPort.class,
        ImContentCodec.class, JdbcTemplate.class})
public class ImStreamingConfiguration {
    @Bean
    public io.saasforge.app.im.stream.ImNativeOutputObserver imNativeOutputObserver(
            JdbcTemplate jdbc,
            ImUiQueries queries,
            ImIdentityPort identities,
            ImApplicationPolicy policy,
            ImAccess access,
            ImContentCodec payloads,
            @Qualifier("imClock") ImClock clock) {
        return new io.saasforge.app.im.stream.ImNativeOutputObserver(
                jdbc, queries, identities, policy, access, payloads, clock.clock());
    }

    @Bean
    public io.saasforge.app.im.stream.ImStreamLifecycleReconciliation
            imStreamLifecycleReconciliation(JdbcTemplate jdbc) {
        return new io.saasforge.app.im.stream.ImStreamLifecycleReconciliation(jdbc);
    }


    @Bean
    public io.saasforge.app.im.stream.ImEventService imEvents(
            JdbcTemplate jdbc,
            ImApplicationPolicy policy,
            ImAccess access,
            ImIdentityPort identities,
            ImContentCodec payloads,
            ImMessageRepository messages,
            @Qualifier("imClock") ImClock clock,
            org.springframework.beans.factory.ObjectProvider<
                            io.saasforge.app.im.agent.ImAgentSourceAccess>
                    sources) {
        return new io.saasforge.app.im.stream.ImEventService(
                jdbc,
                policy,
                access,
                identities,
                payloads,
                messages,
                clock.clock(),
                (c, s, r, m) -> {
                    var sourceAccess = sources.getIfAvailable();
                    if (sourceAccess == null) {
                        throw new io.saasforge.agent.application.runtime.AgentRuntimePolicyException(
                                "AGENT_SESSION_SOURCE_UNAVAILABLE");
                    }
                    sourceAccess.validateStream(c, s, r, m);
                });
    }

    @Bean
    public io.saasforge.app.im.stream.ImSseService.ReplayReads imSseReplayTransactions(
            org.springframework.transaction.PlatformTransactionManager manager) {
        var reads = new org.springframework.transaction.support.TransactionTemplate(manager);
        reads.setReadOnly(true);
        reads.setIsolationLevel(
                org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        reads.setPropagationBehavior(
                org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        reads.setTimeout(5);
        return new io.saasforge.app.im.stream.ImSseService.ReplayReads(reads);
    }

    @Bean
    public io.saasforge.app.im.stream.ImSseService imSse(
            io.saasforge.app.im.stream.ImEventService events,
            ObjectMapper json,
            WebDateTimeProperties webDateTime,
            io.saasforge.app.im.stream.ImSseService.ReplayReads reads) {
        return new io.saasforge.app.im.stream.ImSseService(
                events, WebJsonMapper.copyOf(json, webDateTime), reads.operations());
    }
}
