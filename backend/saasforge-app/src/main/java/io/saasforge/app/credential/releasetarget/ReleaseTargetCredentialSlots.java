package io.saasforge.app.credential.releasetarget;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.error.ErrorType;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository.TargetRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;

@Component
public final class ReleaseTargetCredentialSlots {
    public static final String TYPE = "METADATA_RELEASE_TARGET";
    public static final String PURPOSE = "RECEIVER_API_KEY";
    public static final String STAGE = "20261109233429";

    private static final String SLOT_FIELDS = """
            id,app_id,target_id,target_code,target_environment_id,target_app_code,service_base_url,security_revision,
            binding_id,selected_credential_id,selected_material_version,state,actor_id,operation_tenant_id,session_id,expires_at
            """;
    private static final RowMapper<Slot> SLOT_ROW = (row, index) -> {
        Timestamp expires = row.getTimestamp("expires_at");
        return new Slot(row.getLong("id"), target(row, "target_id", "security_revision", "ACTIVE"),
                row.getObject("binding_id", Long.class), row.getObject("selected_credential_id", Long.class),
                row.getObject("selected_material_version", Long.class), row.getString("state"), row.getObject("actor_id", Long.class), row.getObject("operation_tenant_id", Long.class),
                row.getObject("session_id", Long.class), expires == null ? null : expires.toInstant());
    };
    private final JdbcTemplate jdbc;

    public ReleaseTargetCredentialSlots(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    record Slot(Long id, TargetRecord target, Long bindingId, Long credentialId, Long materialVersion, String state, Long actorId,
            Long operationTenantId, Long sessionId, Instant expiresAt) {
        CredentialScope scope() { return CredentialScope.app(target.appId()); }
        CredentialConsumerRef consumer() { return new CredentialConsumerRef(TYPE, id); }
        CredentialConsumerPolicy policy() { return ReleaseTargetCredentialSlots.policy(target); }

        boolean matches(CredentialBinding binding) {
            return scope().equals(binding.scope()) && scope().equals(binding.consumerScope())
                    && consumer().equals(binding.consumer()) && policy().equals(binding.consumerPolicy())
                    && PURPOSE.equals(binding.purpose()) && binding.scheme() == CredentialAuthenticationScheme.API_KEY
                    && ("STAGED".equals(state) || "FAILED".equals(state) ? binding.fixedMaterialVersion() == null
                            : materialVersion.equals(binding.fixedMaterialVersion()))
                    && credentialId.equals(binding.credentialId());
        }
    }

    record Current(TargetRecord target, Long slotId) { }

    public static CredentialConsumerPolicy policy(TargetRecord target) {
        String digest = Sha256Digests.framed(TYPE, target.appId().toString(), target.id().toString(),
                target.targetCode(), target.targetEnvironmentId(), target.targetAppCode(),
                target.serviceBaseUri().toASCIIString(), Long.toString(target.versionNo()), "X-Api-Key");
        var uri = target.serviceBaseUri();
        var destination = "https".equalsIgnoreCase(uri.getScheme()) ? CredentialTarget.https(uri)
                : new CredentialTarget(CredentialTarget.Kind.LOOPBACK_HTTP, Sha256Digests.framed(uri.toASCIIString()));
        return new CredentialConsumerPolicy(destination, target.versionNo(), digest);
    }

    public static boolean sameReceiver(TargetRecord first, TargetRecord second) {
        return first.id().equals(second.id()) && first.appId().equals(second.appId())
                && first.targetCode().equals(second.targetCode())
                && first.targetEnvironmentId().equals(second.targetEnvironmentId())
                && first.targetAppCode().equals(second.targetAppCode())
                && first.serviceBaseUri().equals(second.serviceBaseUri());
    }

    private record Destination(String origin, String environment, String app) {
        static Destination of(TargetRecord target) {
            return new Destination(originOf(target.serviceBaseUri()), target.targetEnvironmentId(), target.targetAppCode());
        }

        private static String originOf(URI uri) {
            if ("https".equalsIgnoreCase(uri.getScheme())) return HttpsOrigins.canonical(uri);
            return "http://" + uri.getHost().toLowerCase(Locale.ROOT) + ":" + (uri.getPort() == -1 ? 80 : uri.getPort());
        }
    }

    private record DestinationClaim(Destination destination, boolean durable) { }

    /** The caller holds the exact APP credential root lock, or is inserting that root in the offline import transaction. */
    public void requireCredentialDestination(TargetRecord target, Long credentialId) {
        var expected = Destination.of(target);
        var claims = jdbc.query("""
                select distinct service_base_url,target_environment_id,target_app_code,durable
                from (
                    select s.service_base_url,s.target_environment_id,s.target_app_code,s.state,s.expires_at,
                        case when s.state in ('IMPORTING','ACTIVE','HISTORICAL') then true else exists (
                            select 1 from metadata_release_credential_dispatch d
                            where d.app_id=s.app_id and d.target_id=s.target_id and d.slot_id=s.id
                        ) end as durable
                    from metadata_release_target_credential s
                    where s.app_id=? and s.selected_credential_id=?
                ) claim
                where durable or (state='STAGED' and expires_at>statement_timestamp())
                """, (row, index) -> new DestinationClaim(new Destination(Destination.originOf(URI.create(row.getString(1))),
                        row.getString(2), row.getString(3)), row.getBoolean(4)), target.appId(), credentialId);
        boolean hasDurableClaim = claims.stream().anyMatch(DestinationClaim::durable);
        if (claims.stream().filter(claim -> !hasDurableClaim || claim.durable())
                .anyMatch(claim -> !expected.equals(claim.destination()))) {
            throw new CredentialException(ErrorType.FORBIDDEN, "METADATA_RELEASE_CREDENTIAL_DESTINATION_MISMATCH");
        }
    }

    Optional<Current> current(Long appId, Long targetId, boolean lock) {
        String query = """
                select id,app_id,target_code,target_environment_id,target_app_code,service_base_url,version_no,status,credential_slot_id
                from metadata_release_target where app_id=? and id=?
                """;
        return jdbc.query(query + (lock ? " for update" : ""),
                (row, index) -> new Current(target(row, "id", "version_no", row.getString("status")),
                        row.getObject("credential_slot_id", Long.class)), appId, targetId).stream().findFirst();
    }

    Optional<Slot> find(Long appId, Long slotId, boolean lock) {
        return jdbc.query("select " + SLOT_FIELDS + " from metadata_release_target_credential where app_id=? and id=?"
                + (lock ? " for update" : ""), SLOT_ROW, appId, slotId).stream().findFirst();
    }

    private static TargetRecord target(java.sql.ResultSet row, String idField, String revisionField, String status)
            throws java.sql.SQLException {
        return new TargetRecord(row.getLong(idField), row.getLong("app_id"), row.getString("target_code"),
                row.getString("target_environment_id"), row.getString("target_app_code"),
                URI.create(row.getString("service_base_url")), status, row.getLong(revisionField));
    }

    boolean hasUnmanagedActiveTarget() {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from metadata_release_target where status='ACTIVE' and credential_slot_id is null)
                """, Boolean.class));
    }
}
