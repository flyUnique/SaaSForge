package io.saasforge.app.im.channel;

import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;
import io.saasforge.security.SecurityContext;
import io.saasforge.im.port.ImVerifiedBindingProof;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Objects;
import java.util.List;

public final class SignedImBindingProofVerifier implements ImBindingProofVerifier {
    private final ImSignedChannelKeys keys;
    private final ImSignedProtocol protocol;
    public SignedImBindingProofVerifier(ImSignedChannelKeys keys, ImSignedProtocol protocol) {
        this.keys = Objects.requireNonNull(keys); this.protocol = Objects.requireNonNull(protocol);
    }
    @Override public ImVerifiedBindingProof verify(SecurityContext context, ImChannel channel, String externalSubject, String proof) {
        ImActor actor = ImActor.from(context);
        ImRules.require(actor.scope().equals(new ImScope(channel.tenantId(), channel.sourceAppId()))
                && channel.type() == ImChannelType.SIGNED_HTTP && channel.status() == ImChannelStatus.ACTIVE, "IM_BINDING_DENIED");
        ImRules.require(proof != null && proof.matches("[0-9]{1,12}:[0-9a-f]{64}"), "IM_BINDING_PROOF_INVALID");
        String[] parts = proof.split(":", 2);
        byte[] body = claim(context, externalSubject);
        var window = protocol.verificationWindow(parts[0], body, parts[1]);
        var verified = keys.verify(channel, context, window, key ->
                protocol.verify(key, "binding", "POST", channel.publicKey(), parts[0], body, parts[1]));
        return new ImVerifiedBindingProof(AgentCanonicalJson.sha256Value(List.of(channel.publicKey(), parts[0], parts[1])), verified);
    }
    public static byte[] claim(SecurityContext context, String subject) {
        ImActor actor = ImActor.from(context); ImRules.text(subject, 256);
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(subject.getBytes(StandardCharsets.UTF_8));
        return ("subject=" + encoded + "\napp=" + actor.scope().sourceAppId() + "\ntenant=" + actor.scope().tenantId()
                + "\nprincipal=" + actor.principalId()).getBytes(StandardCharsets.UTF_8);
    }
}
