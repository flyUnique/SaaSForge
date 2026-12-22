package io.saasforge.httpclient.core.service;

import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.core.model.HttpCallContext;
import io.saasforge.httpclient.core.model.HttpCallRequest;
import io.saasforge.httpclient.core.model.HttpCallResponse;
import io.saasforge.httpclient.core.model.HttpCallException;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.httpclient.port.HttpTransport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.net.InetAddress;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.ArgumentMatchers.any;

class HttpNetworkPolicyTest {
    private final HttpEndpointProfileRepository profiles=mock(HttpEndpointProfileRepository.class);
    private final HttpTransport transport=mock(HttpTransport.class);
    private HttpEndpointProfile profile(boolean allowPrivate) {
        return HttpEndpointProfile.create(3L,1L,2L,"network","Network",URI.create("https://example.com"),List.of("/*"),Set.of("POST"),Set.of(),allowPrivate,HttpAuthType.NONE,null,Duration.ofSeconds(10),Instant.EPOCH,7L);
    }
    @ParameterizedTest
    @ValueSource(strings={"127.0.0.1","169.254.169.254","10.1.1.1","192.168.1.1","100.64.0.1","198.18.0.1","192.0.2.1","::1","fe80::1","fd00::1","2001:db8::1"})
    void deniesPrivateLocalAndReservedAddressesBeforeSending(String address) throws Exception {
        when(profiles.findById(1L,2L,3L)).thenReturn(Optional.of(profile(false)));
        var service=new HttpInvocationService(profiles,(c,p,u,d)->io.saasforge.httpclient.port.PreparedHttpAuthentication.empty(),(host,timeout)->List.of(InetAddress.getByName(address)),transport,Clock.systemUTC());
        assertThatThrownBy(()->service.invoke(io.saasforge.httpclient.testsupport.HttpTestContexts.call(1L,2L,"job:1"),new HttpCallRequest(3L,"/run","POST",Map.of(),new byte[0])))
                .isInstanceOf(HttpCallException.class).satisfies(error->assertThat(((HttpCallException)error).outcome()).isEqualTo(HttpCallException.Outcome.NOT_SENT));
        verifyNoInteractions(transport);
    }
    @Test void permitsPrivateAddressOnlyWhenProfileExplicitlyAllowsIt() {
        when(profiles.findById(1L,2L,3L)).thenReturn(Optional.of(profile(true)));
        when(transport.send(any())).thenReturn(new HttpCallResponse(200,Map.of(),new byte[0],0));
        var service=new HttpInvocationService(profiles,(c,p,u,d)->io.saasforge.httpclient.port.PreparedHttpAuthentication.empty(),(host,timeout)->List.of(InetAddress.getLoopbackAddress()),transport,Clock.systemUTC());
        assertThat(service.invoke(io.saasforge.httpclient.testsupport.HttpTestContexts.call(1L,2L,"job:1"),new HttpCallRequest(3L,"/run","POST",Map.of(),new byte[0])).statusCode()).isEqualTo(200);
    }
}
