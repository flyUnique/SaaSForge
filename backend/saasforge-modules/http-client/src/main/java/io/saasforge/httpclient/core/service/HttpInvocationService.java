package io.saasforge.httpclient.core.service;

import io.saasforge.common.http.PublicNetworkAddress;
import io.saasforge.httpclient.core.model.HttpCallContext;
import io.saasforge.httpclient.core.model.HttpCallRequest;
import io.saasforge.httpclient.core.model.HttpCallResponse;
import io.saasforge.httpclient.core.model.HttpCallException;
import io.saasforge.httpclient.port.HttpAuthenticationPort;
import io.saasforge.httpclient.port.UnsignedHttpRequest;
import io.saasforge.httpclient.port.HttpDnsResolver;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.httpclient.port.HttpTransport;
import io.saasforge.httpclient.port.HttpInvocationLifecycle;
import java.time.Instant;
import java.util.Objects;
import java.time.Clock;
import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

public final class HttpInvocationService {
    private final HttpEndpointProfileRepository profiles;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(HttpInvocationService.class);
    private final HttpAuthenticationPort authentication;
    private final HttpDnsResolver dns;
    private final HttpTransport transport;
    private final Clock clock;
    public HttpInvocationService(HttpEndpointProfileRepository profiles,HttpAuthenticationPort authentication,HttpDnsResolver dns,HttpTransport transport,Clock clock) {
        this.profiles=profiles;this.authentication=authentication;this.dns=dns;this.transport=transport;this.clock=clock;
    }
    public HttpCallResponse invoke(HttpCallContext context,HttpCallRequest request) {
        return invoke(context, request, null, HttpInvocationLifecycle.none());
    }

    /** The caller deadline includes credential preparation and cannot extend the Profile budget. */
    public HttpCallResponse invoke(HttpCallContext context, HttpCallRequest request,
            Instant callerDeadline, HttpInvocationLifecycle lifecycle) {
        Objects.requireNonNull(lifecycle, "lifecycle must not be null");
        boolean dispatched = false;
        var start = clock.instant();
        try {
            var profile=profiles.findById(context.appId(),context.tenantId(),request.profileId()).orElseThrow(()->denied("HTTP_PROFILE_NOT_FOUND"));
            if(!profile.appId().equals(context.appId())||!profile.tenantId().equals(context.tenantId())||!profile.id().equals(request.profileId())) throw denied("HTTP_PROFILE_NOT_FOUND");
            var headers=new LinkedHashMap<>(request.headers());
            var names=new HashSet<String>();
            headers.forEach((name,value)->{
                if(!name.matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+")||!names.add(name.toLowerCase(Locale.ROOT))||value.contains("\r")||value.contains("\n")) throw denied("HTTP_HEADERS_DENIED");
            });
            profile.validateTarget(request.path(),request.method(),headers);
            var uri=profile.resolveTargetUri(request.path());
            var responseNames=new HashSet<String>();
            for(var name:request.responseHeaderNames()) {
                var lower=name.toLowerCase(Locale.ROOT);
                if(!lower.matches("[a-z0-9-]+")||Set.of("set-cookie","authorization","proxy-authenticate","cookie").contains(lower)) throw denied("HTTP_RESPONSE_HEADERS_DENIED");
                responseNames.add(lower);
            }
            var profileDeadline = start.plus(profile.timeout());
            var deadline = callerDeadline != null && callerDeadline.isBefore(profileDeadline) ? callerDeadline : profileDeadline;
            var dnsRemaining = Duration.between(clock.instant(), deadline);
            if (dnsRemaining.isNegative() || dnsRemaining.isZero()) throw denied("HTTP_DEADLINE_EXCEEDED");
            var dnsBudget = dnsRemaining.compareTo(Duration.ofSeconds(2)) < 0 ? dnsRemaining : Duration.ofSeconds(2);
            var addresses=dns.resolve(uri.getHost(),dnsBudget);
            if(addresses==null||addresses.isEmpty()||(!profile.allowPrivateNetwork()&&addresses.stream().anyMatch(a->!PublicNetworkAddress.isPublicAddress(a)))) throw denied("HTTP_DESTINATION_DENIED");
            try (var prepared = authentication.prepare(context, profile,
                    new UnsignedHttpRequest(uri, request.method().toUpperCase(Locale.ROOT), headers, request.body()), deadline)) {
                for (var entry : prepared.headers().entrySet()) {
                    String lower = entry.getKey().toLowerCase(Locale.ROOT);
                    if (names.contains(lower)) throw denied("HTTP_AUTHENTICATION_OVERRIDE");
                    if (!entry.getKey().matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
                            || entry.getValue().indexOf('\r') >= 0 || entry.getValue().indexOf('\n') >= 0
                            || entry.getValue().indexOf(0) >= 0 || !names.add(lower)) throw denied("HTTP_AUTHENTICATION_INVALID");
                    headers.put(entry.getKey(), entry.getValue());
                }
                if (!clock.instant().isBefore(deadline)) throw denied("HTTP_DEADLINE_EXCEEDED");
                var credentialAdmitted = new AtomicBoolean();
                lifecycle.admitDispatch(() -> {
                    prepared.admitDispatch();
                    if (!clock.instant().isBefore(deadline)) throw denied("HTTP_DEADLINE_EXCEEDED");
                    credentialAdmitted.set(true);
                });
                if (!credentialAdmitted.get()) throw denied("HTTP_DISPATCH_ADMISSION_REQUIRED");
                dispatched = true;
                // The durable fence may itself consume time. A committed dispatch with no remaining
                // budget is conservative UNKNOWN, so a later worker cannot replay it.
                var remaining = Duration.between(clock.instant(), deadline);
                if (remaining.isNegative() || remaining.isZero()) {
                    throw new HttpCallException("HTTP_OUTCOME_UNKNOWN", HttpCallException.Outcome.OUTCOME_UNKNOWN, null);
                }
                HttpCallResponse response;
                boolean retainStatus = lifecycle.retainResponseStatusOnBodyFailure();
                HttpTransport.ResponseHeaders observedHeaders = retainStatus ? (status, observedAt) -> {
                    if (observedAt.isBefore(deadline)) { lifecycle.responseHeadersReceived(status, observedAt); }
                } : null;
                try {
                    response = transport.send(new HttpTransport.Request(uri,request.method().toUpperCase(Locale.ROOT),headers,
                            request.body(),addresses,remaining,request.maxResponseBytes(),responseNames,prepared.tlsContext(),
                            retainStatus, observedHeaders));
                } catch (HttpCallException failure) {
                    if (failure.outcome() == HttpCallException.Outcome.RESPONSE_RECEIVED && failure.statusCode() != null) {
                        observeResponse(lifecycle, failure.statusCode());
                        try { prepared.responseReceived(failure.statusCode()); }
                        catch (RuntimeException ignored) { log.warn("HTTP_AUTHENTICATION_RESPONSE_OBSERVATION_FAILED profileId={}", profile.id()); }
                    }
                    throw failure;
                }
                observeResponse(lifecycle, response.statusCode());
                try { prepared.responseReceived(response.statusCode()); }
                catch (RuntimeException observerFailure) { log.warn("HTTP_AUTHENTICATION_RESPONSE_OBSERVATION_FAILED profileId={}", profile.id()); }
                return response;
            }
        } catch(HttpCallException ex) { throw ex; }
        catch(InterruptedException ex) { Thread.currentThread().interrupt();throw denied("HTTP_DNS_UNAVAILABLE"); }
        catch(Exception ex) { if (dispatched) throw new HttpCallException("HTTP_OUTCOME_UNKNOWN", HttpCallException.Outcome.OUTCOME_UNKNOWN, null); throw denied("HTTP_REQUEST_DENIED"); }
    }
    private static void observeResponse(HttpInvocationLifecycle lifecycle, int statusCode) {
        try {
            lifecycle.responseReceived(statusCode);
        } catch (RuntimeException persistenceFailure) {
            // Never let a caller's database exception claim the resource request was not sent.
            throw new HttpCallException("HTTP_RESPONSE_OBSERVATION_FAILED", HttpCallException.Outcome.OUTCOME_UNKNOWN, null);
        }
    }

    private static HttpCallException denied(String code) { return new HttpCallException(code,HttpCallException.Outcome.NOT_SENT,null); }
}
