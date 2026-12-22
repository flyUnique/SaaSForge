package io.saasforge.notification.application.http;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.notification.application.NotificationSecretCodec;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageRequest;
import tools.jackson.databind.json.JsonMapper;

/** Ordinary wire digest, or an opaque AEAD-snapshot commitment for erasable low-entropy secrets. */
public final class NotificationHttpContentIdentity {
    private static final JsonMapper JSON=new JsonMapper();
    private NotificationHttpContentIdentity() { }

    public static String digest(MessageRequest request,MessageDelivery delivery,byte[] canonicalBody) {
        if (!NotificationSecretCodec.isSecret(delivery.channelPayloadSnapshot())) return Sha256Digests.bytes(canonicalBody);
        var encrypted=JSON.readTree(delivery.channelPayloadSnapshot()).path("notificationSecret");
        // Never persist a public plaintext hash of verification codes. JSONB field ordering is immaterial.
        return Sha256Digests.framed("notification-http-encrypted-envelope-v1",request.sourceAppId().toString(),delivery.tenantId().toString(),
                delivery.id().toString(),delivery.templateCode(),request.createdAt().toString(),delivery.contentFormat().name(),
                encrypted.path("expiresAt").asString(),encrypted.path("keyVersion").asString(),encrypted.path("nonce").asString(),encrypted.path("ciphertext").asString());
    }
}
