package io.saasforge.app.credential.tencentsms;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsMessageChannelPort;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.Target;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Immutable non-secret configuration for a registered GLOBAL Tencent SendSms route. */
public record TencentSmsRegistration(Long id, long revision, Target target, Set<String> templateIds) {
    public static final String TYPE = "NOTIFICATION_TENCENT_SMS";
    public static final String PURPOSE = "TENCENT_SMS_SEND";
    public static final CredentialAuthenticationScheme SCHEME = CredentialAuthenticationScheme.TENCENT_ACCESS_KEY;

    public TencentSmsRegistration {
        if (id == null || id <= 0 || revision <= 0) throw new IllegalArgumentException("TENCENT_SMS_REGISTRATION_INVALID");
        Objects.requireNonNull(target);
        templateIds = Set.copyOf(templateIds);
        if (target.sdkAppId().length() > 128 || target.sign() != null && target.sign().length() > 256
                || target.senderId() != null && target.senderId().length() > 128) {
            throw new IllegalArgumentException("TENCENT_SMS_REGISTRATION_INVALID");
        }
        if (templateIds.isEmpty() || templateIds.stream().anyMatch(idValue -> idValue.isBlank() || idValue.length() > 128)) {
            throw new IllegalArgumentException("TENCENT_SMS_TEMPLATE_REGISTRATION_REQUIRED");
        }
    }

    public CredentialConsumerRef consumer() {
        return new CredentialConsumerRef(TYPE, id);
    }

    public boolean matchesBinding(CredentialBinding binding) {
        var owner = CredentialScope.global();
        return owner.equals(binding.scope()) && owner.equals(binding.consumerScope())
                && consumer().equals(binding.consumer()) && PURPOSE.equals(binding.purpose())
                && SCHEME == binding.scheme() && policy().equals(binding.consumerPolicy()) && binding.fixedMaterialVersion() == null;
    }

    public CredentialConsumerPolicy policy() {
        var targetIdentity = CredentialTarget.nativeProvider(SCHEME, "TENCENT_SMS", "2021-01-11", List.of(target.origin()));
        var configuration = new ArrayList<>(List.of(TencentCloudSmsMessageChannelPort.PROVIDER_ROUTE,
                targetIdentity.identity(), target.providerCode(), target.region(), target.sdkAppId()));
        configuration.add(Boolean.toString(target.sign() != null));
        configuration.add(Objects.toString(target.sign(), ""));
        configuration.add(Boolean.toString(target.senderId() != null));
        configuration.add(Objects.toString(target.senderId(), ""));
        configuration.addAll(templateIds.stream().sorted().toList());
        return new CredentialConsumerPolicy(targetIdentity, revision, Sha256Digests.framed(configuration.toArray(String[]::new)));
    }
}
