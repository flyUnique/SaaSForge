package io.saasforge.app.credential.fileparsing;

import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.fileparsing.core.delivery.FileParseDeliverySubscription;

public final class FileParseDeliveryCredentialPolicy {
    public static final String TYPE = "FILE_PARSE_DELIVERY_SUBSCRIPTION";
    public static final String PURPOSE = "FILE_PARSE_DELIVERY_HMAC";
    public static final CredentialAuthenticationScheme SCHEME = CredentialAuthenticationScheme.NATIVE_HMAC_SHA256;

    private FileParseDeliveryCredentialPolicy() { }

    public static CredentialScope scope(FileParseDeliverySubscription subscription) {
        return new CredentialScope(subscription.appId(), subscription.tenantId());
    }

    public static CredentialConsumerRef consumer(FileParseDeliverySubscription subscription) {
        return new CredentialConsumerRef(TYPE, subscription.id());
    }

    public static CredentialConsumerPolicy policy(FileParseDeliverySubscription.Definition definition, long version) {
        var target = definition.allowLoopbackHttp()
                ? new CredentialTarget(CredentialTarget.Kind.LOOPBACK_HTTP, definition.endpointDigest())
                : CredentialTarget.https(definition.endpoint());
        return new CredentialConsumerPolicy(target, version, definition.digest());
    }

    public static CredentialConsumerPolicy policy(FileParseDeliverySubscription subscription) {
        return policy(subscription.definition(), subscription.versionNo());
    }

    public static boolean owns(FileParseDeliverySubscription subscription, CredentialBinding binding) {
        var owner = scope(subscription);
        return binding.id().equals(subscription.bindingId()) && owner.equals(binding.scope())
                && owner.equals(binding.consumerScope()) && consumer(subscription).equals(binding.consumer())
                && PURPOSE.equals(binding.purpose()) && binding.scheme() == SCHEME && binding.fixedMaterialVersion() == null
                && policy(subscription).equals(binding.consumerPolicy());
    }
}
