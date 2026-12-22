package io.saasforge.app.auth.config;

import io.saasforge.app.auth.adapter.IamExternalSessionAuthority;
import io.saasforge.app.auth.application.SysUserLoginIssuanceService;
import io.saasforge.app.auth.dingtalk.DingtalkLoginApplicationService;
import io.saasforge.app.auth.dingtalk.DingtalkSsoPolicyRegistry;
import io.saasforge.app.auth.dingtalk.DingtalkSsoTokenDecoder;
import io.saasforge.app.auth.dingtalk.ExternalLoginAttemptRepository;
import io.saasforge.app.auth.dingtalk.ExternalLoginAttemptService;
import io.saasforge.app.auth.dingtalk.persistence.ExternalLoginAttemptMapper;
import io.saasforge.app.auth.dingtalk.persistence.MybatisExternalLoginAttemptRepository;
import io.saasforge.authsession.adapter.security.SecureRandomRefreshTokenGenerator;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.iam.port.directory.ExternalIdentityRepository;
import io.saasforge.security.AppContextResolver;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.time.Clock;
@Configuration(proxyBeanMethods = false)
public class DingtalkLoginConfiguration {
    @Bean
    @ConditionalOnMissingBean(ExternalLoginAttemptRepository.class)
    ExternalLoginAttemptRepository externalLoginAttemptRepository(ExternalLoginAttemptMapper mapper) { return new MybatisExternalLoginAttemptRepository(mapper); }
    @Bean
    ExternalLoginAttemptService externalLoginAttemptService(ExternalLoginAttemptRepository attempts, ExternalIdentityRepository identities,
            DingtalkSsoPolicyRegistry policies, DingtalkSsoTokenDecoder decoder,
            io.saasforge.iam.port.IamUserRepository users, io.saasforge.iam.port.IamAppClientRepository clients,
            io.saasforge.iam.port.directory.DirectorySourceRegistry sources,
            AppContextResolver apps, Clock clock) {
        var codes = new SecureRandomRefreshTokenGenerator();
        var authority = new IamExternalSessionAuthority(identities, users, policies, sources, clients);
        return new ExternalLoginAttemptService(attempts, identities, policies, decoder, authority, apps,
                MybatisPlusIdGenerator::nextId, codes::generate, clock);
    }
    @Bean
    DingtalkLoginApplicationService dingtalkLoginApplicationService(ExternalLoginAttemptService attempts, SysUserLoginIssuanceService issuance) {
        return new DingtalkLoginApplicationService(attempts, issuance);
    }
}
