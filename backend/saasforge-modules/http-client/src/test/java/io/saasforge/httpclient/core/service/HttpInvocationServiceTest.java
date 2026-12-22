package io.saasforge.httpclient.core.service;

import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.core.model.HttpCallContext;
import io.saasforge.httpclient.core.model.HttpCallRequest;
import io.saasforge.httpclient.core.model.HttpCallResponse;
import io.saasforge.httpclient.core.model.HttpCallException;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.httpclient.port.HttpInvocationLifecycle;
import io.saasforge.httpclient.port.HttpTransport;
import org.junit.jupiter.api.Test;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HttpInvocationServiceTest {
    private final HttpEndpointProfileRepository repository = mock(HttpEndpointProfileRepository.class);
    private final HttpTransport transport = mock(HttpTransport.class);
    private HttpEndpointProfile profile(HttpAuthType auth) {
        return HttpEndpointProfile.create(3L,1L,2L,"test","Test",URI.create("https://example.com/base"),List.of("/*"),Set.of("POST","GET"),Set.of("Content-Type","X-Request-Id"),false,auth,auth==HttpAuthType.NONE?null:new io.saasforge.httpclient.core.model.HttpAuthenticationBinding(7L,null,null),Duration.ofSeconds(20),Instant.EPOCH,7L);
    }
    private HttpInvocationService service(HttpEndpointProfile profile) {
        when(repository.findById(1L,2L,3L)).thenReturn(Optional.of(profile));
        return new HttpInvocationService(repository, (c,p,u,d) -> new io.saasforge.httpclient.port.PreparedHttpAuthentication(p.authType()==HttpAuthType.NONE?Map.of():Map.of("Authorization","Bearer secret-value"),null,()->{},s->{},()->{}),
                (host, timeout) -> List.of(InetAddress.getByAddress(new byte[]{93,(byte)184,(byte)216,34})),transport,Clock.systemUTC());
    }
    private HttpCallRequest request(String path,Map<String,String> headers) {
        return new HttpCallRequest(3L,path,"POST",headers,new byte[0],1024,Set.of("content-type"));
    }
    @Test void returnsRawNonSuccessResponseAndInjectsAuthentication() {
        var service=service(profile(HttpAuthType.BEARER));
        when(transport.send(any())).thenAnswer(call -> {
            HttpTransport.Request req=call.getArgument(0);
            assertThat(req.uri().toString()).isEqualTo("https://example.com/base/run?a=1");
            assertThat(req.headers()).containsEntry("Authorization","Bearer secret-value");
            assertThat(req.approvedAddresses()).hasSize(1);
            return new HttpCallResponse(503,Map.of("content-type","application/json"),"body".getBytes(),3);
        });
        var result=service.invoke(io.saasforge.httpclient.testsupport.HttpTestContexts.call(1L,2L,"job:1"),request("/run?a=1",Map.of()));
        assertThat(result.statusCode()).isEqualTo(503);
        assertThat(result.body()).isEqualTo("body".getBytes());
    }
    @Test void rejectsCrossAppAndCrossTenantBeforeTransport() {
        var service=service(profile(HttpAuthType.NONE));
        for(var context:List.of(io.saasforge.httpclient.testsupport.HttpTestContexts.call(2L,2L,"job:1"),io.saasforge.httpclient.testsupport.HttpTestContexts.call(1L,3L,"job:1"))) {
            assertThatThrownBy(() -> service.invoke(context,request("/run",Map.of())))
                    .isInstanceOf(HttpCallException.class).hasMessage("HTTP_PROFILE_NOT_FOUND");
        }
    }
    @Test void rejectsTraversalDuplicateHeadersAndAuthenticationOverride() {
        var service=service(profile(HttpAuthType.NONE));
        for(var path:List.of("/allowed/..;v=1/admin","/allowed/%2e%2e%3bv=1/admin","/allowed/.;v=1/admin","/a/../b","/%2e%2e/b","/%252e%252e/b","/%2f%2fevil","/a\\b","https://evil.test/run"))
            assertThatThrownBy(() -> service.invoke(io.saasforge.httpclient.testsupport.HttpTestContexts.call(1L,2L,"job:1"),request(path,Map.of())))
                    .isInstanceOf(HttpCallException.class);
        for(var headers:List.of(Map.of("Authorization","x"),Map.of("X-Request-Id","one","x-request-id","two"),Map.of("X-Request-Id","a\r\nb")))
            assertThatThrownBy(() -> service.invoke(io.saasforge.httpclient.testsupport.HttpTestContexts.call(1L,2L,"job:1"),request("/run",headers)))
                    .isInstanceOf(HttpCallException.class);
    }
    @Test void rejectsPrivateDnsAndMissingCredentialsWithoutSending() {
        var profile=profile(HttpAuthType.API_KEY);
        when(repository.findById(1L,2L,3L)).thenReturn(Optional.of(profile));
        var service=new HttpInvocationService(repository,(c,p,u,d)->io.saasforge.httpclient.port.PreparedHttpAuthentication.empty(),(h,t)->List.of(InetAddress.getLoopbackAddress()),transport,Clock.systemUTC());
        assertThatThrownBy(() -> service.invoke(io.saasforge.httpclient.testsupport.HttpTestContexts.call(1L,2L,"job:1"),request("/run",Map.of())))
                .isInstanceOf(HttpCallException.class);
        org.mockito.Mockito.verifyNoInteractions(transport);
    }
    @Test void preservesLegitimateEscapedPathAndQuery() {
        var service=service(profile(HttpAuthType.NONE));
        when(transport.send(any())).thenAnswer(call -> {
            HttpTransport.Request request=call.getArgument(0);
            assertThat(request.uri().toString()).isEqualTo("https://example.com/base/hello%20world?a=%26b");
            return new HttpCallResponse(200,Map.of(),new byte[0],0);
        });
        assertThat(service.invoke(io.saasforge.httpclient.testsupport.HttpTestContexts.call(1L,2L,"job:1"),request("/hello%20world?a=%26b",Map.of())).statusCode()).isEqualTo(200);
    }

    @Test void dnsUsesRemainingTotalDeadline() {
        var p=HttpEndpointProfile.create(3L,1L,2L,"short","Short",URI.create("https://example.com"),List.of("/*"),Set.of("POST"),Set.of(),false,HttpAuthType.NONE,null,Duration.ofSeconds(1),Instant.EPOCH,7L);
        when(repository.findById(1L,2L,3L)).thenReturn(Optional.of(p));
        var service=new HttpInvocationService(repository, (c,profile,u,d)->io.saasforge.httpclient.port.PreparedHttpAuthentication.empty(), (host,timeout)->{
            assertThat(timeout).isPositive().isLessThanOrEqualTo(Duration.ofSeconds(1));
            return List.of(InetAddress.getByAddress(new byte[]{93,(byte)184,(byte)216,34}));
        },transport,Clock.fixed(Instant.EPOCH,java.time.ZoneOffset.UTC));
        when(transport.send(any())).thenReturn(new HttpCallResponse(200,Map.of(),new byte[0],0));
        service.invoke(io.saasforge.httpclient.testsupport.HttpTestContexts.call(1L,2L,"job:1"),request("/run",Map.of()));
    }

    @Test void enforcesRequestAndResponseBudgetsAndDefensiveCopies() {
        assertThatThrownBy(() -> new HttpCallRequest(3L,"/run","POST",Map.of(),new byte[2*1024*1024+1],1024,Set.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HttpCallRequest(3L,"/run","POST",Map.of(),new byte[0],16*1024*1024+1,Set.of()))
                .isInstanceOf(IllegalArgumentException.class);
        var bytes=new byte[]{1};var response=new HttpCallResponse(200,Map.of(),bytes,0);bytes[0]=2;
        assertThat(response.body()).containsExactly((byte)1);response.body()[0]=3;
        assertThat(response.body()).containsExactly((byte)1);
    }
    @Test void durableLifecycleRunsBeforeTransportAndObservesKnownResponse() {
        var events = new java.util.ArrayList<String>();
        var service = service(profile(HttpAuthType.NONE));
        when(transport.send(any())).thenAnswer(call -> {
            events.add("transport");
            return new HttpCallResponse(202, Map.of(), new byte[0], 0);
        });
        var observer = new io.saasforge.httpclient.port.HttpInvocationLifecycle() {
            public void beforeDispatch() { events.add("dispatch-committed"); }
            public void responseReceived(int status) { events.add("returned-" + status); }
        };
        service.invoke(io.saasforge.httpclient.testsupport.HttpTestContexts.call(1L,2L,"job:1"),
                request("/run", Map.of()), Instant.now().plusSeconds(5), observer);
        assertThat(events).containsExactly("dispatch-committed", "transport", "returned-202");
    }

    @Test void failedDispatchAdmissionNeverCallsTransport() {
        var events = new java.util.ArrayList<String>();
        var service = service(profile(HttpAuthType.NONE));
        when(transport.send(any())).thenAnswer(call -> { events.add("sent"); return null; });
        var observer = new io.saasforge.httpclient.port.HttpInvocationLifecycle() {
            public void beforeDispatch() { throw new IllegalStateException("transaction failed"); }
            public void responseReceived(int status) { throw new AssertionError(); }
        };
        assertThatThrownBy(() -> service.invoke(io.saasforge.httpclient.testsupport.HttpTestContexts.call(1L,2L,"job:1"),
                request("/run", Map.of()), Instant.now().plusSeconds(5), observer))
                .isInstanceOfSatisfying(HttpCallException.class, e -> assertThat(e.outcome()).isEqualTo(HttpCallException.Outcome.NOT_SENT));
        assertThat(events).isEmpty();
    }

    @Test void anOwnedDispatchCannotSkipTheSharedCredentialPermit() {
        var service = service(profile(HttpAuthType.BEARER));
        when(transport.send(any())).thenReturn(new HttpCallResponse(202, Map.of(), new byte[0], 0));
        var owner = new HttpInvocationLifecycle() {
            @Override public void admitDispatch(Runnable credentialAdmission) { beforeDispatch(); }
            @Override public void beforeDispatch() { }
            @Override public void responseReceived(int status) { }
        };
        assertThatThrownBy(() -> service.invoke(io.saasforge.httpclient.testsupport.HttpTestContexts.call(1L, 2L, "job:1"),
                request("/run", Map.of()), Instant.now().plusSeconds(5), owner))
                .isInstanceOfSatisfying(HttpCallException.class, e -> assertThat(e.outcome()).isEqualTo(HttpCallException.Outcome.NOT_SENT));
        org.mockito.Mockito.verifyNoInteractions(transport);
    }

    @Test void responsePersistenceFailureIsUnknownEvenWhenObserverThrowsNotSent() {
        var service = service(profile(HttpAuthType.NONE));
        when(transport.send(any())).thenReturn(new HttpCallResponse(200, Map.of(), new byte[0], 0));
        var observer = new io.saasforge.httpclient.port.HttpInvocationLifecycle() {
            public void beforeDispatch() { }
            public void responseReceived(int status) { throw new HttpCallException("DB_DOWN", HttpCallException.Outcome.NOT_SENT, null); }
        };
        assertThatThrownBy(() -> service.invoke(io.saasforge.httpclient.testsupport.HttpTestContexts.call(1L,2L,"job:1"),
                request("/run", Map.of()), Instant.now().plusSeconds(5), observer))
                .isInstanceOfSatisfying(HttpCallException.class, e -> assertThat(e.outcome()).isEqualTo(HttpCallException.Outcome.OUTCOME_UNKNOWN));
    }

    @Test void responseLimitExceptionStillPublishesReceivedStatus() {
        var statuses = new java.util.ArrayList<Integer>();
        var service = service(profile(HttpAuthType.NONE));
        when(transport.send(any())).thenThrow(new HttpCallException("HTTP_RESPONSE_TOO_LARGE", HttpCallException.Outcome.RESPONSE_RECEIVED, 201));
        var observer = new io.saasforge.httpclient.port.HttpInvocationLifecycle() {
            public void beforeDispatch() { }
            public void responseReceived(int status) { statuses.add(status); }
        };
        assertThatThrownBy(() -> service.invoke(io.saasforge.httpclient.testsupport.HttpTestContexts.call(1L,2L,"job:1"),
                request("/run", Map.of()), Instant.now().plusSeconds(5), observer))
                .isInstanceOfSatisfying(HttpCallException.class, e -> assertThat(e.outcome()).isEqualTo(HttpCallException.Outcome.RESPONSE_RECEIVED));
        assertThat(statuses).containsExactly(201);
    }

    @Test void callerDeadlineCapsCredentialAndTransportBudget() {
        var now = Instant.parse("2026-11-07T00:00:00Z");
        when(repository.findById(1L,2L,3L)).thenReturn(Optional.of(profile(HttpAuthType.NONE)));
        var service = new HttpInvocationService(repository, (c,p,u,d) -> {
            assertThat(d).isEqualTo(now.plusSeconds(2));
            return io.saasforge.httpclient.port.PreparedHttpAuthentication.empty();
        }, (h,t) -> List.of(InetAddress.getByAddress(new byte[]{93,(byte)184,(byte)216,34})), transport,
                Clock.fixed(now, java.time.ZoneOffset.UTC));
        when(transport.send(any())).thenAnswer(call -> {
            HttpTransport.Request wire = call.getArgument(0);
            assertThat(wire.timeout()).isEqualTo(Duration.ofSeconds(2));
            return new HttpCallResponse(200,Map.of(),new byte[0],0);
        });
        service.invoke(io.saasforge.httpclient.testsupport.HttpTestContexts.call(1L,2L,"job:1"), request("/run",Map.of()),
                now.plusSeconds(2), io.saasforge.httpclient.port.HttpInvocationLifecycle.none());
    }
}
