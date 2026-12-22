package io.saasforge.app.credential.im;

import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImDelivery;
import io.saasforge.im.port.ImDeliveryPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Optional;

import static io.saasforge.app.credential.im.ImChannelCredentialAuthority.denied;

/** Joins the delivery owner's conversation transaction, including during permit dispatch. */
public record ImOutboundClaimStore(JdbcTemplate jdbc) {
    record Pin(long channelVersion, Long bindingId, long generation, long materialVersion) {
        boolean matches(ImChannel channel, CredentialBinding binding, CredentialRecord root) {
            return matchesBinding(channel, binding) && root.currentVersion() == materialVersion;
        }

        boolean matchesBinding(ImChannel channel, CredentialBinding binding) {
            return channel.version() == channelVersion && binding.id().equals(bindingId)
                    && binding.bindingGeneration() == generation;
        }
    }

    void pin(ImChannel channel, ImDelivery claim, CredentialBinding binding, CredentialRecord root) {
        if (jdbc.update("""
                update im_delivery set signing_channel_version=?, signing_binding_id=?, signing_binding_generation=?,
                    signing_material_version=?
                where tenant_id=? and source_app_id=? and id=? and version=? and claim_token=? and attempts=? and state='CLAIMED'
                """, root == null ? null : channel.version(), root == null ? null : binding.id(),
                root == null ? null : binding.bindingGeneration(), root == null ? null : root.currentVersion(),
                claim.tenantId(), claim.sourceAppId(), claim.id(), claim.version(), claim.claimToken(), claim.attempts()) != 1) throw denied();
    }

    Optional<Pin> current(ImDeliveryPort.Delivery delivery) {
        var claim = delivery.claim();
        return jdbc.query("""
                select signing_channel_version, signing_binding_id, signing_binding_generation, signing_material_version
                from im_delivery where tenant_id=? and source_app_id=? and id=? and version=? and claim_token=?
                    and attempts=? and state='CLAIMED' and signing_binding_id is not null
                    and (signing_dispatched_attempt is null or signing_dispatched_attempt < attempts)
                """, (row, index) -> new Pin(row.getLong(1), row.getLong(2), row.getLong(3), row.getLong(4)),
                delivery.scope().tenantId(), delivery.scope().sourceAppId(), claim.id(), claim.version(), claim.token(), claim.attempt())
                .stream().findFirst();
    }

    void markDispatched(ImDeliveryPort.Delivery delivery) {
        var claim = delivery.claim();
        if (jdbc.update("""
                update im_delivery set signing_dispatched_attempt=attempts
                where tenant_id=? and source_app_id=? and id=? and version=? and claim_token=? and attempts=? and state='CLAIMED'
                    and (signing_dispatched_attempt is null or signing_dispatched_attempt < attempts)
                """, delivery.scope().tenantId(), delivery.scope().sourceAppId(), claim.id(), claim.version(),
                claim.token(), claim.attempt()) != 1) throw denied();
    }
}
