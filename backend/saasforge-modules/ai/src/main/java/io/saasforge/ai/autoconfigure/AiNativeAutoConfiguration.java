package io.saasforge.ai.autoconfigure;

import io.saasforge.ai.adapter.payload.JsonAiInvocationPayloadCodec;
import io.saasforge.ai.adapter.persistence.mybatis.JdbcAiNativeModelRepository;
import io.saasforge.ai.application.NativeAiModelTurnService;
import io.saasforge.ai.port.AiInvocationDebugRepository;
import io.saasforge.ai.port.AiInvocationPayloadCodec;
import io.saasforge.ai.port.AiInvocationRetentionPolicy;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.ai.port.AiNativeModelTargetResolver;
import io.saasforge.common.json.JsonContractSupport;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Source storage needs no current provider credential; execution needs an explicit exact target resolver. */
@AutoConfiguration(after={AiPersistenceAutoConfiguration.class,AiSynchronousRuntimeAutoConfiguration.class})
@EnableConfigurationProperties(AiProperties.class)
@ConditionalOnBean({DataSource.class,PlatformTransactionManager.class,AiInvocationDebugRepository.class})
public class AiNativeAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(AiNativeModelRepository.class)
    public AiNativeModelRepository aiNativeModelRepository(DataSource source,PlatformTransactionManager transactions,
            AiInvocationDebugRepository attempts,AiProperties properties,ObjectProvider<AiInvocationPayloadCodec> codecs,
            ObjectProvider<AiInvocationRetentionPolicy> policies,ObjectProvider<Clock> clocks) {
        var json=JsonContractSupport.strictMapper();
        var codec=codecs.getIfAvailable(()->new JsonAiInvocationPayloadCodec(json));
        var retention=policies.getIfAvailable(()->new AiInvocationRetentionPolicy(properties.getGovernedResponseRetention()));
        return new JdbcAiNativeModelRepository(new JdbcTemplate(source),new TransactionTemplate(transactions),json,
                com.baomidou.mybatisplus.core.toolkit.IdWorker::getId,clocks.getIfAvailable(Clock::systemUTC),codec,attempts,retention.governedResponseRetention());
    }
    @Bean
    @ConditionalOnBean(AiNativeModelTargetResolver.class)
    @ConditionalOnMissingBean(NativeAiModelTurnService.class)
    public NativeAiModelTurnService nativeAiModelTurnService(AiNativeModelRepository repository,AiNativeModelTargetResolver targets) {
        return new NativeAiModelTurnService(repository,targets);
    }
}
