package io.saasforge.notification.adapter.channel.http;

import io.saasforge.httpclient.core.model.HttpCallContext;
import io.saasforge.httpclient.core.model.HttpCallRequest;
import io.saasforge.httpclient.core.model.HttpCallException;
import io.saasforge.httpclient.core.service.HttpInvocationService;
import io.saasforge.httpclient.port.HttpInvocationLifecycle;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.notification.port.SendFailureDisposition;
import java.time.Instant;
import java.util.Arrays;
import java.util.Set;
import java.util.function.Function;

/** A bounded single HTTP request inside the notification's own Job, never a child HTTP Job. */
public final class HttpCallbackMessageChannelPort implements MessageChannelPort {
    private final HttpInvocationService http;
    private final Function<SendMessageCommand, Invocation> owner;
    public HttpCallbackMessageChannelPort(HttpInvocationService http, Function<SendMessageCommand,Invocation> owner) {
        this.http=http; this.owner=owner;
    }
    public record Invocation(HttpCallContext context, Long profileId, String path, byte[] body, Instant deadline,
            HttpInvocationLifecycle lifecycle) { }
    @Override public MessageChannel channel() { return MessageChannel.HTTP_CALLBACK; }
    @Override public String providerCode() { return "http-callback"; }
    @Override public SendMessageResult send(SendMessageCommand command) {
        if (command.execution()==null) return failure("NOTIFICATION_HTTP_EXECUTION_REQUIRED",SendFailureDisposition.PERMANENT);
        Invocation invocation=null;
        try {
            invocation=owner.apply(command);
            var response=http.invoke(invocation.context(),new HttpCallRequest(invocation.profileId(),invocation.path(),"POST",
                    io.saasforge.notification.application.http.NotificationHttpSubmissionService.headers(command.deliveryId()),
                    invocation.body(),1024*1024,Set.of()),invocation.deadline(),invocation.lifecycle());
            return status(response.statusCode());
        } catch (HttpCallException failure) {
            if (failure.outcome()==HttpCallException.Outcome.RESPONSE_RECEIVED && failure.statusCode()!=null) return status(failure.statusCode());
            if (failure.outcome()==HttpCallException.Outcome.OUTCOME_UNKNOWN) return failure("HTTP_OUTCOME_UNKNOWN",SendFailureDisposition.UNKNOWN);
            boolean transientFailure=Set.of("HTTP_DNS_UNAVAILABLE","HTTP_TRANSPORT_NOT_SENT").contains(failure.errorCode());
            return failure(failure.errorCode(),transientFailure?SendFailureDisposition.RETRYABLE:SendFailureDisposition.PERMANENT);
        } catch (RuntimeException denied) {
            return failure("NOTIFICATION_HTTP_AUTHORITY_DENIED",SendFailureDisposition.PERMANENT);
        } finally {
            if (invocation!=null) Arrays.fill(invocation.body(),(byte)0);
        }
    }
    private static SendMessageResult status(int status) {
        return new SendMessageResult(status>=200 && status<300,null,Integer.toString(status),
                status>=200 && status<300?null:"HTTP_STATUS_"+status,null,"http-callback",SendFailureDisposition.PERMANENT);
    }
    private static SendMessageResult failure(String code,SendFailureDisposition disposition) {
        return new SendMessageResult(false,null,null,code,"HTTP notification could not be confirmed","http-callback",disposition);
    }
}
