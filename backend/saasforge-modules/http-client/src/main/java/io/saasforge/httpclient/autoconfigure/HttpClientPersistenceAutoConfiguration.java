package io.saasforge.httpclient.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.httpclient.adapter.persistence.mybatis.httpprofile.HttpEndpointProfileEntityConverter;
import io.saasforge.httpclient.adapter.persistence.mybatis.httpprofile.HttpEndpointProfileMapper;
import io.saasforge.httpclient.adapter.persistence.mybatis.httpprofile.MybatisPlusHttpEndpointProfileRepository;
import io.saasforge.httpclient.core.service.HttpEndpointProfileService;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.httpclient.port.HttpProfileAuthenticationPolicyPort;
import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.httpclient.core.model.HttpAuthenticationBinding;
import io.saasforge.security.SecurityContext;
import java.net.URI;
import org.apache.ibatis.annotations.Mapper;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;
import java.time.Clock;

@AutoConfiguration(afterName = "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration")
@ConditionalOnBean(org.apache.ibatis.session.SqlSessionFactory.class)
public class HttpClientPersistenceAutoConfiguration {
    @Bean
    public static MapperScannerConfigurer httpClientMapperScannerConfigurer() {
        var scanner = new MapperScannerConfigurer();
        scanner.setBasePackage("io.saasforge.httpclient.adapter.persistence.mybatis");
        scanner.setAnnotationClass(Mapper.class);
        return scanner;
    }
    @Bean @ConditionalOnMissingBean(HttpEndpointProfileRepository.class)
    public HttpEndpointProfileRepository httpEndpointProfileRepository(HttpEndpointProfileMapper mapper, ObjectMapper json) {
        return new MybatisPlusHttpEndpointProfileRepository(mapper, new HttpEndpointProfileEntityConverter(json));
    }
    @Bean @ConditionalOnMissingBean(HttpEndpointProfileService.class)
    public HttpEndpointProfileService httpEndpointProfileService(HttpEndpointProfileRepository repository, org.springframework.beans.factory.ObjectProvider<Clock> clock,
            HttpProfileAuthenticationPolicyPort policy) {
        return new HttpEndpointProfileService(repository, MybatisPlusIdGenerator::nextId, clock.getIfAvailable(Clock::systemUTC), policy);
    }

    @Bean @ConditionalOnMissingBean(HttpProfileAuthenticationPolicyPort.class)
    public HttpProfileAuthenticationPolicyPort httpProfileAuthenticationPolicyPort() {
        return new HttpProfileAuthenticationPolicyPort() {
            @Override public void lockCredentialOwners(SecurityContext context, HttpAuthenticationBinding previous, HttpAuthenticationBinding requested) {
                requireUnbound(previous); requireUnbound(requested);
            }
            @Override public void validateBindings(SecurityContext context, Long id, URI target, HttpAuthType type, HttpAuthenticationBinding binding) {
                binding.validateFor(type); requireUnbound(binding);
            }
            private void requireUnbound(HttpAuthenticationBinding binding) {
                if (binding.credentialBindingId() != null || binding.tlsBindingId() != null) {
                    throw new IllegalStateException("HTTP_CREDENTIAL_BINDING_UNAVAILABLE");
                }
            }
        };
    }
}
