package io.saasforge.notification.application;

import io.saasforge.notification.adapter.persistence.mybatis.MessageRequestMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageDeliveryMapper;
import io.saasforge.notification.adapter.persistence.mybatis.InboxMessageMapper;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Supplier;

/** Upgrade-only credential normalization before application readiness; it never invents an actor. */
public final class NotificationSecretStartupNormalizer implements ApplicationRunner {
    private final MessageRequestMapper requests;
    private final MessageDeliveryMapper deliveries;
    private final InboxMessageMapper inbox;
    private final Supplier<NotificationSecretCodec> codec;
    private final TransactionTemplate transactions;
    private final Clock clock;
    public NotificationSecretStartupNormalizer(MessageRequestMapper requests, MessageDeliveryMapper deliveries,
            InboxMessageMapper inbox, Supplier<NotificationSecretCodec> codec, TransactionTemplate transactions, Clock clock) {
        this.requests=requests; this.deliveries=deliveries; this.inbox=inbox; this.codec=codec; this.transactions=transactions; this.clock=clock;
    }
    @Override public void run(ApplicationArguments args) {
        while (Boolean.TRUE.equals(transactions.execute(status -> normalizeBatch()))) { }
    }
    public boolean normalizeBatch() {
        var batch=requests.lockLegacySecretRequests(100);
        for (var request : batch) {
            if (request.tenantId()==null || request.sourceAppId()==null || request.expiresAt()==null) {
                throw new IllegalStateException("legacy notification secret requires trusted persisted scope and expiry");
            }
            var ids=List.of(request.id());
            if (!clock.instant().isBefore(request.expiresAt())) {
                deliveries.expireSecretDeliveries(request.tenantId(), request.sourceAppId(), ids);
                inbox.redactContentByRequestIds(request.tenantId(), request.sourceAppId(), ids);
                requests.clearExpiredSecrets(request.tenantId(), request.sourceAppId(), clock.instant(), ids);
                continue;
            }
            NotificationSecretCodec cipher=codec.get();
            if (cipher==null) { throw new IllegalStateException("legacy notification secret requires configured verification code secret"); }
            var json=new JsonMapper();
            var clear=json.readTree(request.variableSnapshot()).deepCopy();
            ((tools.jackson.databind.node.ObjectNode) clear).remove("__notificationSecretExpiresAt");
            for (var delivery : deliveries.lockLegacySecretDeliveries(request.tenantId(), request.sourceAppId(), request.id())) {
                boolean active=List.of("PENDING","SENDING","RETRYING").contains(delivery.status());
                String protectedPayload=NotificationSecretCodec.ERASED;
                if (active) {
                    var content=new LinkedHashMap<String,Object>(); content.put("subject",delivery.subject());
                    content.put("body",delivery.body()); content.put("payload",delivery.payload());
                    protectedPayload=cipher.seal(request.tenantId(),request.sourceAppId(),delivery.id(),request.expiresAt(),json.writeValueAsString(content));
                }
                deliveries.sealLegacySecretDelivery(request.tenantId(),request.sourceAppId(),delivery.id(),protectedPayload);
            }
            inbox.redactContentByRequestIds(request.tenantId(),request.sourceAppId(),ids);
            requests.sealLegacySecretRequest(request.tenantId(),request.sourceAppId(),request.id(),
                    cipher.seal(request.tenantId(),request.sourceAppId(),request.id(),request.expiresAt(),json.writeValueAsString(clear)));
        }
        return batch.size()==100;
    }
}
