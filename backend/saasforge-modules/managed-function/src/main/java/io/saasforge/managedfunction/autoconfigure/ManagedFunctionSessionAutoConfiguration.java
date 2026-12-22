package io.saasforge.managedfunction.autoconfigure;

import io.saasforge.managedfunction.adapter.session.aliyun.AliyunFcSessionApiFactory;
import io.saasforge.managedfunction.adapter.session.aliyun.AliyunFcSessionController;
import io.saasforge.managedfunction.adapter.session.aliyun.ResolvedAliyunFcSessionApiFactory;
import io.saasforge.managedfunction.port.ManagedFunctionControlPlaneCredentialResolver;
import io.saasforge.managedfunction.port.ManagedFunctionControlPlaneProfileResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(after = ManagedFunctionAutoConfiguration.class)
@ConditionalOnBean(ManagedFunctionControlPlaneCredentialResolver.class)
public class ManagedFunctionSessionAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public AliyunFcSessionApiFactory aliyunFcSessionApiFactory(
            ManagedFunctionControlPlaneCredentialResolver credentialResolver
    ) {
        return new ResolvedAliyunFcSessionApiFactory(credentialResolver);
    }

    @Bean
    @ConditionalOnMissingBean
    public AliyunFcSessionController aliyunFcSessionController(
            ManagedFunctionControlPlaneProfileResolver profileResolver,
            AliyunFcSessionApiFactory apiFactory,
            ObjectProvider<Clock> clockProvider
    ) {
        return new AliyunFcSessionController(
                profileResolver,
                apiFactory,
                clockProvider.getIfAvailable(Clock::systemUTC)
        );
    }
}
