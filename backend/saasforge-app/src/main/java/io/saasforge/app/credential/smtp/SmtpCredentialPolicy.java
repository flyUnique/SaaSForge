package io.saasforge.app.credential.smtp;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.notification.adapter.channel.email.SmtpConnection;

public final class SmtpCredentialPolicy {
    public static final String TYPE = "NOTIFICATION_SMTP";
    public static final String PURPOSE = "SMTP_AUTH";
    public static final CredentialAuthenticationScheme SCHEME = CredentialAuthenticationScheme.USERNAME_PASSWORD;

    private SmtpCredentialPolicy() { }

    public static CredentialScope scope(SmtpConnection connection) {
        return new CredentialScope(connection.owner().scope(), connection.owner().appId(), null);
    }

    public static CredentialConsumerRef consumer(SmtpConnection connection) {
        return new CredentialConsumerRef(TYPE, connection.id());
    }

    public static CredentialConsumerPolicy policy(SmtpConnection connection) {
        var owner = scope(connection);
        String target = Sha256Digests.framed("SMTP", owner.ownerScope().name(), String.valueOf(owner.appId()),
                connection.id().toString(), connection.providerCode(), connection.host(), Integer.toString(connection.port()));
        String configuration = Sha256Digests.framed(target, "USERNAME_PASSWORD", connection.tls().name(),
                "PKIX_HOSTNAME_VERIFIED_WHEN_TLS", Long.toString(connection.revision()));
        return new CredentialConsumerPolicy(new CredentialTarget(CredentialTarget.Kind.NATIVE_PROVIDER, target),
                connection.revision(), configuration);
    }

    public static boolean matches(SmtpConnection connection, CredentialBinding binding) {
        return scope(connection).equals(binding.scope()) && scope(connection).equals(binding.consumerScope())
                && consumer(connection).equals(binding.consumer()) && PURPOSE.equals(binding.purpose())
                && SCHEME == binding.scheme() && policy(connection).equals(binding.consumerPolicy())
                && binding.fixedMaterialVersion() != null;
    }
}
