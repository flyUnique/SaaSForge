package io.saasforge.app.credential.im;

import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImScope;

import java.net.URI;
import java.util.List;

public final class ImChannelCredentialPolicy {
    public static final String TYPE = "IM_SIGNED_HTTP_CHANNEL";
    public static final String INGRESS = "IM_INGRESS";
    public static final String OUTBOUND = "IM_OUTBOUND";
    public static final CredentialAuthenticationScheme SCHEME = CredentialAuthenticationScheme.NATIVE_HMAC_SHA256;

    private ImChannelCredentialPolicy() { }

    public static boolean purposeAllowed(String purpose) {
        return INGRESS.equals(purpose) || OUTBOUND.equals(purpose);
    }

    public static boolean keyLengthAllowed(Integer bytes) { return bytes != null && bytes >= 32 && bytes <= 64; }

    public static ImScope imScope(ImChannel channel) { return new ImScope(channel.tenantId(), channel.sourceAppId()); }

    public static CredentialScope scope(ImChannel channel) { return new CredentialScope(channel.sourceAppId(), channel.tenantId()); }

    public static CredentialConsumerRef consumer(ImChannel channel) { return new CredentialConsumerRef(TYPE, channel.id()); }

    public static CredentialConsumerPolicy policy(ImChannel channel, String purpose) {
        URI destination = URI.create(channel.destination());
        // The channel route, public key and destination are immutable. Channel CAS and slot generations
        // separately fence enabled state and any credential replacement.
        var digest = AgentCanonicalJson.sha256Value(List.of("IM-HTTP/1", channel.publicKey(), destination.toASCIIString(),
                channel.definitionId(), channel.alias(), channel.receiverDedupe(), purpose));
        return new CredentialConsumerPolicy(CredentialTarget.https(destination), 0, digest);
    }

    public static boolean owns(ImChannel channel, String purpose, CredentialBinding binding) {
        return scope(channel).equals(binding.scope()) && scope(channel).equals(binding.consumerScope())
                && consumer(channel).equals(binding.consumer()) && purpose.equals(binding.purpose()) && SCHEME == binding.scheme()
                && binding.fixedMaterialVersion() == null && policy(channel, purpose).equals(binding.consumerPolicy());
    }
}
