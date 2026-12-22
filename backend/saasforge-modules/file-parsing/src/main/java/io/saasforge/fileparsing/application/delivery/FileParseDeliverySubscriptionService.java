package io.saasforge.fileparsing.application.delivery;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.fileparsing.core.delivery.FileParseDeliverySubscription;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.function.Supplier;

public class FileParseDeliverySubscriptionService {
    private final FileParseDeliverySubscriptionRepository subscriptions;
    private final FileParseDeliveryManagementAccess access;
    private final Supplier<Long> ids;
    private final Clock clock;

    public FileParseDeliverySubscriptionService(FileParseDeliverySubscriptionRepository subscriptions,
            FileParseDeliveryManagementAccess access, Supplier<Long> ids, Clock clock) {
        this.subscriptions = subscriptions;
        this.access = access;
        this.ids = ids;
        this.clock = clock;
    }

    public record Configuration(FileParseDeliverySubscription subscription, Long credentialId) { }

    public record Page(List<Configuration> items, long total) { }

    @Transactional(readOnly = true)
    public Page page(SecurityContext original, long offset, int limit) {
        var context = access.require(original, FileParseDeliveryManagementAccess.READ);
        var page = subscriptions.page(context.appId(), context.tenantId(), offset, limit);
        return new Page(page.items().stream().map(subscription -> view(context, subscription)).toList(), page.total());
    }

    @Transactional
    public Configuration create(SecurityContext original, String code, FileParseDeliverySubscription.Definition definition,
            Long credentialId) {
        var context = access.require(original, FileParseDeliveryManagementAccess.WRITE);
        requireBinding(definition, credentialId);
        var subscription = new FileParseDeliverySubscription(ids.get(), context.appId(), context.tenantId(), code,
                definition, 0, null);
        access.requireTargetAllowed(subscription);
        if (!subscriptions.insert(subscription, MetadataMaintenanceActor.from(context), clock.instant())) throw conflict();
        return view(context, bind(context, subscription, credentialId));
    }

    @Transactional
    public Configuration update(SecurityContext original, Long id, long expectedVersion,
            FileParseDeliverySubscription.Definition definition, Long credentialId) {
        var context = access.require(original, FileParseDeliveryManagementAccess.WRITE);
        requireBinding(definition, credentialId);
        var current = subscriptions.lock(context.appId(), context.tenantId(), id).orElseThrow(() ->
                new ApplicationException(ErrorType.NOT_FOUND, "FILE_PARSE_DELIVERY_SUBSCRIPTION_NOT_FOUND",
                        "FILE_PARSE_DELIVERY_SUBSCRIPTION_NOT_FOUND"));
        if (current.versionNo() != expectedVersion) throw conflict();
        var next = new FileParseDeliverySubscription(current.id(), current.appId(), current.tenantId(), current.code(),
                definition, Math.addExact(current.versionNo(), 1), null, current.importedLoopbackEndpointDigest());
        access.requireTargetAllowed(next);
        if (current.definition().equals(definition) && access.matchesCredential(current, credentialId)) {
            return view(context, current);
        }
        if (current.bindingId() != null) access.unbind(context, current, credentialId);
        if (!subscriptions.replace(next, expectedVersion, MetadataMaintenanceActor.from(context), clock.instant())) throw conflict();
        return view(context, bind(context, next, credentialId));
    }

    private FileParseDeliverySubscription bind(SecurityContext context, FileParseDeliverySubscription subscription,
            Long credentialId) {
        if (credentialId == null) return subscription;
        var binding = access.bind(context, subscription, credentialId);
        if (!subscriptions.changeBinding(subscription, null, binding)) throw conflict();
        return new FileParseDeliverySubscription(subscription.id(), subscription.appId(), subscription.tenantId(),
                subscription.code(), subscription.definition(), subscription.versionNo(), binding, subscription.importedLoopbackEndpointDigest());
    }

    private Configuration view(SecurityContext context, FileParseDeliverySubscription subscription) {
        return new Configuration(subscription, access.visibleCredential(context, subscription));
    }

    private static void requireBinding(FileParseDeliverySubscription.Definition definition, Long credentialId) {
        if (definition.active() && credentialId == null || credentialId != null && credentialId <= 0) {
            throw new IllegalArgumentException("FILE_PARSE_DELIVERY_CREDENTIAL_REQUIRED");
        }
    }

    private static ApplicationException conflict() {
        return new ApplicationException(ErrorType.CONFLICT, "FILE_PARSE_DELIVERY_SUBSCRIPTION_CONFLICT",
                "FILE_PARSE_DELIVERY_SUBSCRIPTION_CONFLICT");
    }
}
