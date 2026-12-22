package io.saasforge.authsession.config;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.authsession.adapter.persistence.mybatis.AuthRefreshSessionMapper;
import io.saasforge.authsession.adapter.persistence.mybatis.AuthRefreshTokenMapper;
import io.saasforge.authsession.adapter.persistence.mybatis.MybatisPlusRefreshSessionRepository;
import io.saasforge.authsession.adapter.retention.AuthRefreshSessionRetentionContributor;
import io.saasforge.authsession.adapter.retention.AuthRefreshTokenRetentionContributor;
import io.saasforge.authsession.adapter.security.HmacRefreshTokenHasher;
import io.saasforge.authsession.adapter.security.SecureRandomRefreshTokenGenerator;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.application.RefreshSessionTtlPolicy;
import io.saasforge.authsession.port.RefreshSessionRepository;
import io.saasforge.authsession.port.RefreshTokenGenerator;
import io.saasforge.authsession.port.RefreshTokenHasher;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(after = MybatisPlusAutoConfiguration.class)
@ConditionalOnClass({SqlSessionFactory.class, AuthRefreshSessionMapper.class, AuthRefreshTokenMapper.class})
@ConditionalOnBean(SqlSessionFactory.class)
@EnableConfigurationProperties(AuthSessionProperties.class)
public class AuthSessionAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean({AuthRefreshSessionMapper.class, AuthRefreshTokenMapper.class})
    public static MapperScannerConfigurer authSessionMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage(AuthRefreshSessionMapper.class.getPackageName());
        configurer.setAnnotationClass(Mapper.class);
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    Clock authSessionClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean(RefreshSessionRepository.class)
    RefreshSessionRepository refreshSessionRepository(
            AuthRefreshSessionMapper sessionMapper,
            AuthRefreshTokenMapper tokenMapper
    ) {
        return new MybatisPlusRefreshSessionRepository(sessionMapper, tokenMapper);
    }

    @Bean
    @ConditionalOnMissingBean(RefreshTokenGenerator.class)
    RefreshTokenGenerator refreshTokenGenerator() {
        return new SecureRandomRefreshTokenGenerator();
    }

    @Bean
    @ConditionalOnMissingBean(RefreshTokenHasher.class)
    RefreshTokenHasher refreshTokenHasher(AuthSessionProperties properties) {
        return new HmacRefreshTokenHasher(properties.getRefreshTokenPepper());
    }

    @Bean
    @ConditionalOnMissingBean(RefreshSessionTtlPolicy.class)
    RefreshSessionTtlPolicy refreshSessionTtlPolicy(AuthSessionProperties properties) {
        return new RefreshSessionTtlPolicy(
                properties.getAdminWebIdleTtl(),
                properties.getMiniappIdleTtl(),
                properties.getAbsoluteTtl()
        );
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.authsession.port.ExternalSessionAuthority.class)
    io.saasforge.authsession.port.ExternalSessionAuthority externalSessionAuthority() {
        return new io.saasforge.authsession.adapter.security.NativeOnlyExternalSessionAuthority();
    }

    @Bean
    @ConditionalOnMissingBean(RefreshSessionService.class)
    RefreshSessionService refreshSessionService(
            RefreshSessionRepository repository,
            RefreshTokenGenerator generator,
            RefreshTokenHasher hasher,
            Clock clock,
            RefreshSessionTtlPolicy ttlPolicy,
            io.saasforge.authsession.port.ExternalSessionAuthority authority
    ) {
        return new RefreshSessionService(repository, generator, hasher, clock, ttlPolicy, authority);
    }

    @Bean
    @ConditionalOnMissingBean(AuthRefreshTokenRetentionContributor.class)
    AuthRefreshTokenRetentionContributor authRefreshTokenRetentionContributor(AuthRefreshTokenMapper mapper) {
        return new AuthRefreshTokenRetentionContributor(mapper);
    }

    @Bean
    @ConditionalOnMissingBean(AuthRefreshSessionRetentionContributor.class)
    AuthRefreshSessionRetentionContributor authRefreshSessionRetentionContributor(AuthRefreshSessionMapper mapper) {
        return new AuthRefreshSessionRetentionContributor(mapper);
    }
}
