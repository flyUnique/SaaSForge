package io.saasforge.notification.adapter.messaging;

import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.notification.port.NotificationDeliveryRouting;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.port.MessageDeliveryDispatchPort;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public class AsyncJobMessageDeliveryDispatchPort implements MessageDeliveryDispatchPort {

    public static final String BIZ_TYPE = "message_delivery";

    private final io.saasforge.notification.application.http.NotificationHttpSubmissionService httpSubmissions;
    private final io.saasforge.notification.application.http.NotificationHttpExecutionService httpExecutions;
    private final AsyncJobService asyncJobService;
    private final NotificationDeliveryProperties properties;

    private final NotificationDeliveryRouting routing;
    private final AsyncJobTrigger trigger;

    public AsyncJobMessageDeliveryDispatchPort(AsyncJobService asyncJobService, NotificationDeliveryProperties properties,
            NotificationDeliveryRouting routing, AsyncJobTrigger trigger) {
        this(asyncJobService, properties, routing, trigger, null, null);
    }

    public AsyncJobMessageDeliveryDispatchPort(AsyncJobService asyncJobService, NotificationDeliveryProperties properties,
            NotificationDeliveryRouting routing, AsyncJobTrigger trigger,
            io.saasforge.notification.application.http.NotificationHttpSubmissionService httpSubmissions,
            io.saasforge.notification.application.http.NotificationHttpExecutionService httpExecutions) {
        this.httpSubmissions = httpSubmissions;
        this.httpExecutions = httpExecutions;
        this.asyncJobService = Objects.requireNonNull(asyncJobService, "asyncJobService must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.routing = Objects.requireNonNull(routing, "routing must not be null");
        this.trigger = Objects.requireNonNull(trigger, "trigger must not be null");
    }

    @Override
    public Map<Long, Long> httpJobIds(SecurityContext context, List<Long> deliveryIds) {
        return httpExecutions == null ? Map.of() : httpExecutions.activeJobIds(context, deliveryIds);
    }

    @Override public Long httpJobId(SecurityContext context,Long deliveryId) {
        return httpExecutions==null?null:httpExecutions.activeJobId(context,deliveryId);
    }
    @Override public MessageDelivery dispatchHttp(io.saasforge.notification.application.DispatchMessageDeliveryCommand command) {
        if (httpExecutions==null) throw new IllegalStateException("NOTIFICATION_HTTP_DISPATCH_UNAVAILABLE");
        return httpExecutions.dispatch(command);
    }

    @Override
    public void validateSelection(SecurityContext context, String mqBindingCode) {
        resolveMode(context, mqBindingCode);
    }

    private AsyncJobTriggerMode resolveMode(SecurityContext context, String mqBindingCode) {
        Objects.requireNonNull(context, "trusted scheduling context required");
        AsyncJobTriggerMode mode = Objects.requireNonNull(routing.resolve(context, mqBindingCode), "delivery mode required");
        SubmitAsyncJobCommand.validateTriggerReference(mode, mqBindingCode);
        AsyncJobTrigger.requireSupported(trigger, mode);
        return mode;

    }
    @Override public void schedule(SecurityContext context,MessageDelivery delivery) { schedule(context,delivery,null); }

    @Override public void schedule(SecurityContext context,MessageDelivery delivery,String mqBindingCode) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(delivery, "delivery must not be null");
        if (!context.tenantId().equals(delivery.tenantId())) {
            throw new IllegalArgumentException("notification delivery tenant must match its scheduling context");
        }
        if (delivery.channel()==io.saasforge.notification.domain.MessageChannel.HTTP_CALLBACK) {
            if (httpSubmissions==null) throw new IllegalStateException("NOTIFICATION_HTTP_DISPATCH_UNAVAILABLE");
            httpSubmissions.accept(context,delivery,mqBindingCode); return;
        }
        AsyncJobTriggerMode mode = resolveMode(context, mqBindingCode);
        var payload = new NotificationDeliveryJobPayload(delivery.id());
        asyncJobService.submit(new SubmitAsyncJobCommand(
                context.tenantId(),
                context.appId(),
                NotificationSendJobHandler.JOB_TYPE,
                BIZ_TYPE,
                delivery.id().toString(),
                payload.toMap(),
                3,
                payload.idempotencyKey(),
                mode,
                0,
                properties.getExecutionTimeout(),
                null,
                true
        ).withTriggerReference(mqBindingCode),io.saasforge.asynctask.core.AsyncJobRequester.fromSecurityContext(context),context);
    }
}
