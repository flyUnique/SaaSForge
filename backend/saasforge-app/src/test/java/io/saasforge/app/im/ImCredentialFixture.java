package io.saasforge.app.im;

import io.saasforge.app.im.channel.ImSignedChannelKeys;
import io.saasforge.app.im.web.ImRequests;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImExternalBinding;
import io.saasforge.im.port.ImDeliveryPort;
import io.saasforge.im.port.ImVerifiedChannelProof;
import io.saasforge.security.SecurityContext;
import org.springframework.context.ApplicationContext;

import java.time.Clock;
import java.time.Instant;
import io.saasforge.app.im.channel.ImHttpReceipt;
import io.saasforge.app.im.channel.ImSignedProtocol;
import java.util.Arrays;
import java.util.UUID;
import java.util.function.Consumer;

final class ImCredentialFixture {
    static final String KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
    static final String URL = "https://93.184.216.34/delivery";

    private ImCredentialFixture() { }

    static ImRequests.CreateChannel signed(ApplicationContext beans, SecurityContext manager, Long definition) {
        var ingress = create(beans, manager, KEY);
        var outbound = create(beans, manager, KEY);
        return new ImRequests.CreateChannel(ImChannelType.SIGNED_HTTP, definition.toString(), "main",
                ingress, URL, true, outbound);
    }

    static String create(ApplicationContext beans, SecurityContext manager, String key) {
        var owner = new CredentialScope(manager.appId(), manager.tenantId());
        return beans.getBean(CredentialManagementService.class).create(manager, new CreateCredentialCommand(owner,
                "im-fixture-" + UUID.randomUUID(), "IM fixture", new CredentialMaterial.SigningKey(
                        CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256, key), null)).id().toString();
    }

    static ImSignedChannelKeys keys(byte[] material) {
        return new ImSignedChannelKeys() {
            @Override public ImVerifiedChannelProof verify(ImChannel channel, SecurityContext requester, ImSignedProtocol.VerificationWindow window,
                    Consumer<byte[]> verifier) {
                byte[] temporary = material.clone();
                try { verifier.accept(temporary); }
                finally { Arrays.fill(temporary, (byte) 0); }
                return (context, locked) -> { };
            }

            @Override public ImDeliveryPort.Result send(ImDeliveryPort.Delivery delivery, ImExternalBinding recipient,
                    byte[] body, SignedTransport transport) {
                var protocol = new ImSignedProtocol(Clock.systemUTC());
                var receipt = new ImHttpReceipt(protocol, new tools.jackson.databind.json.JsonMapper());
                String time = Long.toString(Instant.now().getEpochSecond());
                String channel = delivery.channel().publicKey();
                String signature = protocol.sign(material, "delivery", "POST", channel, time, body);
                return receipt.interpret(material, channel, delivery.deliveryKey(), transport.post(time, signature, delivery.claim().until()));
            }
        };
    }
}
