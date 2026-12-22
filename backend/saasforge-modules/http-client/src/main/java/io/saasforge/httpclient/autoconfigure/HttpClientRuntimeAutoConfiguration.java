package io.saasforge.httpclient.autoconfigure;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.httpclient.adapter.http.BoundedHttpDnsResolver;
import io.saasforge.httpclient.adapter.http.PinnedHttpTransport;
import io.saasforge.httpclient.core.service.HttpInvocationService;
import io.saasforge.httpclient.port.HttpAuthenticationPort;
import io.saasforge.httpclient.port.PreparedHttpAuthentication;
import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.httpclient.core.model.HttpCallException;
import io.saasforge.httpclient.port.HttpDnsResolver;
import io.saasforge.httpclient.port.HttpTransport;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.ObjectProvider;
import java.time.Clock;
@AutoConfiguration(after=HttpClientPersistenceAutoConfiguration.class)
@ConditionalOnBean(HttpEndpointProfileRepository.class)
public class HttpClientRuntimeAutoConfiguration {
    @Bean @ConditionalOnMissingBean(HttpAuthenticationPort.class)
    public HttpAuthenticationPort httpAuthenticationPort() {
        return (context, profile, request, deadline) -> {
            if (profile.authType() == HttpAuthType.NONE && profile.authentication().tlsBindingId() == null) {
                return PreparedHttpAuthentication.empty();
            }
            throw new HttpCallException("HTTP_CREDENTIAL_UNAVAILABLE", HttpCallException.Outcome.NOT_SENT, null);
        };
    }
    @Bean @ConditionalOnMissingBean(HttpDnsResolver.class)
    public HttpDnsResolver httpDnsResolver() { return new BoundedHttpDnsResolver(); }
    @Bean @ConditionalOnMissingBean(HttpTransport.class)
    public HttpTransport httpTransport(ObjectProvider<Clock> clock) { return new PinnedHttpTransport(new BoundedPinnedHttpTransport(),clock.getIfAvailable(Clock::systemUTC)); }
    @Bean @ConditionalOnMissingBean(HttpInvocationService.class)
    public HttpInvocationService httpInvocationService(HttpEndpointProfileRepository profiles,HttpAuthenticationPort authentication,HttpDnsResolver dns,HttpTransport transport,ObjectProvider<Clock> clock) { return new HttpInvocationService(profiles,authentication,dns,transport,clock.getIfAvailable(Clock::systemUTC)); }
}
