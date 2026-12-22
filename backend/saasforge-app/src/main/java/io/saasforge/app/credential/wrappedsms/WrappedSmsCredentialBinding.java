package io.saasforge.app.credential.wrappedsms;

import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.notification.adapter.channel.sms.aliyun.AliyunWrappedSmsProperties;
import io.saasforge.notification.port.sms.aliyun.AliyunWrappedSmsRoute;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class WrappedSmsCredentialBinding {

    public static final String TYPE = "NOTIFICATION_WRAPPED_SMS";
    public static final String PURPOSE = "SMS_WRAPPER_TOKEN";
    public static final CredentialAuthenticationScheme SCHEME = CredentialAuthenticationScheme.API_KEY;

    private final JdbcTemplate jdbc;

    public WrappedSmsCredentialBinding(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public static List<AliyunWrappedSmsRoute> routes(AliyunWrappedSmsProperties properties) {
        properties.validate();
        if (!properties.isEnabled()) return List.of();
        var result = new ArrayList<AliyunWrappedSmsRoute>();
        result.add(properties.route(false));
        if (properties.isGlobalEnabled()) result.add(properties.route(true));
        return List.copyOf(result);
    }

    public static CredentialScope scope(AliyunWrappedSmsRoute route) {
        return route.owner().scope() == MetadataScope.APP ? CredentialScope.app(route.owner().appId()) : CredentialScope.global();
    }

    public static CredentialConsumerRef consumer(AliyunWrappedSmsRoute route) {
        return new CredentialConsumerRef(TYPE, route.id());
    }

    public static CredentialConsumerPolicy policy(AliyunWrappedSmsRoute route) {
        return new CredentialConsumerPolicy(CredentialTarget.https(route.endpoint()), route.revision(), route.policyDigest());
    }

    public static boolean matches(AliyunWrappedSmsRoute route, CredentialBinding binding) {
        return scope(route).equals(binding.scope()) && scope(route).equals(binding.consumerScope())
                && consumer(route).equals(binding.consumer()) && PURPOSE.equals(binding.purpose())
                && SCHEME == binding.scheme() && policy(route).equals(binding.consumerPolicy())
                && binding.fixedMaterialVersion() == null;
    }

    void lock(CredentialScope owner, Long providerId) {
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rows -> { },
                "wrapped-sms:" + owner.ownerScope() + ":" + owner.appId() + ":" + providerId);
    }

    public Optional<Long> find(AliyunWrappedSmsRoute route) {
        var owner = scope(route);
        return jdbc.query("""
                select binding_id from notification_wrapped_sms_credential_binding
                where provider_id=? and policy_revision=? and owner_scope=?
                    and app_id is not distinct from cast(? as bigint) and policy_digest=?
                """, (row, index) -> row.getLong(1), route.id(), route.revision(), owner.ownerScope().name(),
                owner.appId(), route.policyDigest()).stream().findFirst();
    }

    boolean occupied(AliyunWrappedSmsRoute route) {
        var owner = scope(route);
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from notification_wrapped_sms_credential_binding
                where provider_id=? and policy_revision=? and owner_scope=? and app_id is not distinct from cast(? as bigint))
                """, Boolean.class, route.id(), route.revision(), owner.ownerScope().name(), owner.appId()));
    }

    public void insert(AliyunWrappedSmsRoute route, CredentialBinding binding) {
        var owner = scope(route);
        jdbc.update("""
                insert into notification_wrapped_sms_credential_binding
                    (provider_id,policy_revision,owner_scope,app_id,policy_digest,binding_id) values (?,?,?,?,?,?)
                """, route.id(), route.revision(), owner.ownerScope().name(), owner.appId(), route.policyDigest(), binding.id());
    }

    public boolean remove(CredentialBinding binding) {
        var owner = binding.consumerScope();
        return jdbc.update("""
                delete from notification_wrapped_sms_credential_binding where provider_id=? and policy_revision=?
                    and owner_scope=? and app_id is not distinct from cast(? as bigint) and policy_digest=? and binding_id=?
                """, binding.consumer().id(), binding.consumerPolicy().revision(), owner.ownerScope().name(),
                owner.appId(), binding.consumerPolicy().securityConfigurationDigest(), binding.id()) == 1;
    }
}
