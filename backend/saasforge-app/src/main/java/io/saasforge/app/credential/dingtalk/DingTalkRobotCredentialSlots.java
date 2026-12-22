package io.saasforge.app.credential.dingtalk;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.notification.adapter.channel.dingtalk.DingTalkRobotTarget;
import io.saasforge.notification.domain.MessageChannelAccount;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

public final class DingTalkRobotCredentialSlots {
    public static final String TYPE = "NOTIFICATION_DINGTALK_ROBOT";

    public enum Slot {
        TOKEN("DINGTALK_ROBOT_ACCESS_TOKEN", CredentialAuthenticationScheme.API_KEY, "token_binding_id"),
        SIGNING("DINGTALK_ROBOT_HMAC", CredentialAuthenticationScheme.NATIVE_HMAC_SHA256, "signing_binding_id");

        public final String purpose;
        public final CredentialAuthenticationScheme scheme;
        private final String column;

        Slot(String purpose, CredentialAuthenticationScheme scheme, String column) {
            this.purpose = purpose;
            this.scheme = scheme;
            this.column = column;
        }

        static Slot forPurpose(String purpose) {
            for (var slot : values()) if (slot.purpose.equals(purpose)) return slot;
            throw DingTalkRobotCredentialAuthority.denied();
        }
    }

    public record Route(CredentialScope owner, Long accountId, URI endpoint, long revision, Long tokenId, Long signingId) {
        public Route {
            if (revision < 1 || !DingTalkRobotTarget.publicEndpoint(endpoint.toString()).equals(endpoint)) {
                throw new IllegalArgumentException("DINGTALK_ROBOT_TARGET_INVALID");
            }
        }

        public Long bindingId(Slot slot) { return slot == Slot.TOKEN ? tokenId : signingId; }

        public CredentialConsumerRef consumer() { return new CredentialConsumerRef(TYPE, accountId); }

        public CredentialConsumerPolicy policy(Slot slot) {
            return new CredentialConsumerPolicy(CredentialTarget.https(URI.create(HttpsOrigins.canonical(endpoint))),
                    revision, digest(slot.purpose + "\\n" + endpoint.toASCIIString()));
        }

        public boolean matches(Slot slot, CredentialBinding binding) {
            return owner.equals(binding.scope()) && owner.equals(binding.consumerScope()) && consumer().equals(binding.consumer())
                    && slot.purpose.equals(binding.purpose()) && slot.scheme == binding.scheme()
                    && policy(slot).equals(binding.consumerPolicy()) && binding.fixedMaterialVersion() == null;
        }
    }

    private final JdbcTemplate jdbc;

    public DingTalkRobotCredentialSlots(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public static CredentialScope owner(MessageChannelAccount account) { return new CredentialScope(account.appId(), account.tenantId()); }

    public Optional<Route> find(CredentialScope owner, Long accountId) {
        return jdbc.query("""
                select public_endpoint,policy_revision,token_binding_id,signing_binding_id
                from notification_dingtalk_robot_credential where app_id=? and tenant_id=? and account_id=?
                """, (rs, index) -> new Route(owner, accountId, URI.create(rs.getString(1)), rs.getLong(2),
                rs.getObject(3, Long.class), rs.getObject(4, Long.class)), owner.appId(), owner.tenantId(), accountId)
                .stream().findFirst();
    }

    public void stage(Route route) {
        jdbc.update("""
                insert into notification_dingtalk_robot_credential(app_id,tenant_id,account_id,public_endpoint,policy_revision)
                values (?,?,?,?,?)
                on conflict (app_id,tenant_id,account_id) do update set
                    public_endpoint=excluded.public_endpoint, policy_revision=excluded.policy_revision
                """, route.owner().appId(), route.owner().tenantId(), route.accountId(), route.endpoint().toASCIIString(), route.revision());
    }

    public void recordLegacyNativeReference(Route route, long accountVersion, String digest) {
        if (jdbc.update("""
                update notification_dingtalk_robot_credential set legacy_native_version=?, legacy_native_digest=?
                where app_id=? and tenant_id=? and account_id=? and policy_revision=1
                    and legacy_native_version is null and legacy_native_digest is null
                """, route.accountId() + ":" + accountVersion, digest, route.owner().appId(),
                route.owner().tenantId(), route.accountId()) != 1) throw DingTalkRobotCredentialAuthority.denied();
    }

    io.saasforge.notification.port.DingTalkRobotCredentialPort.NativePolicy nativePolicy(Route route) {
        return jdbc.query("""
                select legacy_native_version,legacy_native_digest from notification_dingtalk_robot_credential
                where app_id=? and tenant_id=? and account_id=? and policy_revision=?
                """, (rs, index) -> new io.saasforge.notification.port.DingTalkRobotCredentialPort.NativePolicy(route.revision(),
                route.revision() == 1 ? rs.getString(1) : null, route.revision() == 1 ? rs.getString(2) : null),
                route.owner().appId(), route.owner().tenantId(), route.accountId(), route.revision())
                .stream().findFirst().orElse(null);
    }

    public boolean attach(Route route, Slot slot, Long bindingId) {
        return jdbc.update("update notification_dingtalk_robot_credential set " + slot.column + "=?"
                + " where app_id=? and tenant_id=? and account_id=? and policy_revision=? and " + slot.column + " is null",
                bindingId, route.owner().appId(), route.owner().tenantId(), route.accountId(), route.revision()) == 1;
    }

    public boolean detach(CredentialScope owner, Long accountId, Slot slot, Long bindingId) {
        return jdbc.update("update notification_dingtalk_robot_credential set " + slot.column + "=null"
                + " where app_id=? and tenant_id=? and account_id=? and " + slot.column + "=?",
                owner.appId(), owner.tenantId(), accountId, bindingId) == 1;
    }

    public static String digest(String value) {
        try {
            return Sha256Digests.bytes(value.getBytes(StandardCharsets.UTF_8));
        } catch (IllegalStateException unavailable) {
            throw new IllegalStateException("DINGTALK_POLICY_DIGEST_UNAVAILABLE");
        }
    }
}
