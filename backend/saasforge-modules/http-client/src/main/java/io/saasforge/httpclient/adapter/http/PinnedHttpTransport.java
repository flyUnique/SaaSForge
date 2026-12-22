package io.saasforge.httpclient.adapter.http;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.httpclient.core.model.HttpCallException;
import io.saasforge.httpclient.core.model.HttpCallResponse;
import io.saasforge.httpclient.port.HttpTransport;
import java.time.Clock;
public final class PinnedHttpTransport implements HttpTransport {
    private final BoundedPinnedHttpTransport transport;
    private final Clock clock;
    public PinnedHttpTransport(BoundedPinnedHttpTransport transport, Clock clock) { this.transport=transport;this.clock=clock; }
    @Override public HttpCallResponse send(Request request) {
        var start=clock.instant();
        try {
            var selectedTransport = request.tlsContext() == null ? transport : new BoundedPinnedHttpTransport(request.tlsContext());
            var pinned = new BoundedPinnedHttpTransport.Request(request.uri(), request.approvedAddresses(), request.headers(),
                    request.body(), request.timeout(), request.maxResponseBytes(), request.responseHeaderNames());
            var result = request.retainResponseStatusOnBodyFailure()
                    ? selectedTransport.sendRetainingResponseStatus(request.method(), pinned, status -> {
                        var observedAt = clock.instant();
                        if (request.responseHeaders() != null) { request.responseHeaders().receive(status, observedAt); }
                    })
                    : selectedTransport.send(request.method(), pinned);
            return new HttpCallResponse(result.status(),result.headers(),result.body(),Math.max(0,java.time.Duration.between(start,clock.instant()).toMillis()));
        } catch(BoundedPinnedHttpTransport.Failure failure) {
            throw new HttpCallException(failure.getMessage(),failure.statusCode()==null?HttpCallException.Outcome.OUTCOME_UNKNOWN:HttpCallException.Outcome.RESPONSE_RECEIVED,failure.statusCode());
        } catch(RuntimeException failure) {
            throw new HttpCallException("HTTP_OUTCOME_UNKNOWN",HttpCallException.Outcome.OUTCOME_UNKNOWN,null);
        }
    }
}
