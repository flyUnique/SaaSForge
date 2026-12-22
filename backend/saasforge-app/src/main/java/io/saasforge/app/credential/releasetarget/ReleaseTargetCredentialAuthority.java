package io.saasforge.app.credential.releasetarget;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.app.credential.web.CredentialBindingReferenceReader;
import io.saasforge.authsession.application.RefreshSessionException;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.iam.application.IamAuthenticationException;
import io.saasforge.metadatarelease.adapter.http.HttpReleaseTransport;
import io.saasforge.metadatarelease.core.ReleasePromotionService.Publication;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import io.saasforge.metadatarelease.core.ReleaseTargetRejectedException;
import io.saasforge.metadatarelease.port.ReleaseTransportPort.Execution;
import io.saasforge.metadatarelease.port.ReleaseTransportPort.Operation;
import io.saasforge.metadatarelease.port.ReleaseTransportPort.ReceiptLookupRequired;
import io.saasforge.metadatarelease.port.ReleaseTransportPort.Request;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.Set;

import static io.saasforge.app.credential.releasetarget.ReleaseTargetCredentialSlots.PURPOSE;
import static io.saasforge.app.credential.releasetarget.ReleaseTargetCredentialSlots.TYPE;

@Component
public final class ReleaseTargetCredentialAuthority implements ScopedCredentialConsumerPort, CredentialBindingReferenceReader,
        HttpReleaseTransport.RequestAuthority {
    private static final String TARGET_RESOURCE = "metadata-release:target";
    private static final String BUNDLE_RESOURCE = "metadata-release:bundle";
    private static final Set<String> KNOWN_PRE_WRITE_REJECTIONS = Set.of(
            "METADATA_RELEASE_ORIGIN_DOMAIN_AMBIGUOUS", "METADATA_RELEASE_TARGET_APP_MISMATCH",
            "RELEASE_APP_SCOPE_MISMATCH", "RELEASE_BUNDLE_DIGEST_MISMATCH", "RELEASE_ARTIFACT_DIGEST_MISMATCH",
            "RELEASE_BUNDLE_SCHEMA_UNSUPPORTED", "METADATA_RELEASE_PERMISSION_DENIED", "METADATA_RELEASE_RECEIVER_AUTH_REQUIRED",
            "METADATA_RELEASE_RECEIVER_DESTINATION_MISMATCH");

    private final ReleaseTargetCredentialSlots slots;
    private final CurrentCredentialUser users;
    private final CredentialBindingRepository bindings;
    private final CredentialRepository records;
    private final ObjectProvider<CredentialAccessService> credentials;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    ReleaseTargetCredentialAuthority(ReleaseTargetCredentialSlots slots, CurrentCredentialUser users,
            CredentialBindingRepository bindings, CredentialRepository records,
            ObjectProvider<CredentialAccessService> credentials, JdbcTemplate jdbc, Clock clock) {
        this.slots = slots;
        this.users = users;
        this.bindings = bindings;
        this.records = records;
        this.credentials = credentials;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    private record Proof(Execution execution, Request request, Long slotId, Long dispatchId) implements CredentialExecution.AppProof {
        String reference() {
            String owner = execution instanceof Publication publication
                    ? "promotion:" + publication.promotion().id() : "candidate:" + slotId;
            return "metadata-release:" + owner + ":" + request.operation().name() + ":" + dispatchId;
        }
    }

    private record Promotion(Long slotId, Long installationId, boolean receiptOnly, String deliveryOutcome) { }

    @Override public String consumerType() { return TYPE; }

    SecurityContext requireWriter(SecurityContext original) {
        SecurityContext current = require(original, TARGET_RESOURCE, ReleasePromotionService.TARGET_WRITE,
                "credential:app-binding:write", "credential:app-material:use");
        if (!"ADMIN".equals(current.tenantContext().tenantType())) throw denied();
        return current;
    }

    void requirePublisher(SecurityContext original) {
        require(original, BUNDLE_RESOURCE, ReleasePromotionService.BUNDLE_PUSH);
    }

    private SecurityContext require(SecurityContext original, String resource, String... permissions) {
        try {
            var current = users.require(original, permissions);
            if (!original.appCode().equals(current.appCode()) || !original.hasDataScope(resource, DataScopeType.ALL)
                    || !current.hasDataScope(resource, DataScopeType.ALL)) throw denied();
            return current;
        } catch (RefreshSessionException | IamAuthenticationException invalid) {
            throw new CredentialException(ErrorType.UNAUTHORIZED, "METADATA_RELEASE_CREDENTIAL_SESSION_UNAVAILABLE");
        }
    }

    @Override
    public CredentialConsumerPolicy lockForBinding(SecurityContext context, BindCredentialCommand command) {
        requireWriter(context);
        var snapshot = slots.find(context.appId(), command.consumer().id(), false).orElseThrow(ReleaseTargetCredentialAuthority::denied);
        var slot = lockSlot(context.appId(), snapshot.target().id(), snapshot.id());
        requireCandidateOwner(context, slot);
        if (slot.bindingId() != null || !slot.credentialId().equals(command.credentialId())
                || !slot.scope().equals(command.scope()) || !slot.scope().equals(command.consumerScope())
                || !slot.consumer().equals(command.consumer()) || !PURPOSE.equals(command.purpose())
                || command.scheme() != CredentialAuthenticationScheme.API_KEY
                || !Objects.equals(command.fixedMaterialVersion(), "ACTIVATING".equals(slot.state()) ? slot.materialVersion() : null)) throw denied();
        requireCredentialDestination(slot);
        return slot.policy();
    }

    private void requireCredentialDestination(ReleaseTargetCredentialSlots.Slot slot) {
        records.findForUpdate(slot.scope(), slot.credentialId()).orElseThrow(ReleaseTargetCredentialAuthority::denied);
        slots.requireCredentialDestination(slot.target(), slot.credentialId());
    }

    @Override
    public void lockForUnbinding(SecurityContext context, CredentialBinding binding) {
        requireWriter(context);
        var snapshot = slots.find(context.appId(), binding.consumer().id(), false).orElseThrow(ReleaseTargetCredentialAuthority::denied);
        var slot = lockSlot(context.appId(), snapshot.target().id(), snapshot.id());
        if (!slot.matches(binding) || !binding.id().equals(slot.bindingId())
                || "ACTIVE".equals(slot.state()) || "IMPORTING".equals(slot.state())
                || "STAGED".equals(slot.state()) && clock.instant().isBefore(slot.expiresAt())
                || hasPendingPromotions(context.appId(), slot.id())) throw denied();
    }

    private ReleaseTargetCredentialSlots.Slot lockSlot(Long appId, Long targetId, Long slotId) {
        slots.current(appId, targetId, true);
        return slots.find(appId, slotId, true).filter(slot -> slot.target().id().equals(targetId))
                .orElseThrow(ReleaseTargetCredentialAuthority::denied);
    }

    boolean hasPendingPromotions(Long appId, Long slotId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from metadata_release_promotion where app_id=? and credential_slot_id=? and delivery_outcome is null)
                """, Boolean.class, appId, slotId));
    }

    @Override
    public boolean mayRead(SecurityContext context, CredentialScope scope, Long slotId) {
        return resourceReference(context, scope, slotId) != null;
    }

    @Override
    public ResourceReference resourceReference(SecurityContext context, CredentialScope scope, Long slotId) {
        if (!CredentialScope.app(context.appId()).equals(scope)) return null;
        try {
            require(context, TARGET_RESOURCE, ReleasePromotionService.TARGET_READ);
            return slots.find(context.appId(), slotId, false)
                    .filter(slot -> "ACTIVE".equals(slot.state()) || "HISTORICAL".equals(slot.state()))
                    .filter(slot -> slots.current(context.appId(), slot.target().id(), false)
                            .filter(current -> ReleaseTargetCredentialSlots.sameReceiver(current.target(), slot.target()))
                            .isPresent())
                    .map(slot -> new ResourceReference(slot.target().id(), slot.target().targetCode()))
                    .orElse(null);
        } catch (ApplicationException denied) {
            return null;
        }
    }

    public record TargetCredentialReference(String credentialId, String name, String materialVersion) { }

    public Map<Long, TargetCredentialReference> targetReferences(SecurityContext context, List<Long> targetIds) {
        if (targetIds.isEmpty()) return Map.of();
        try {
            require(context, TARGET_RESOURCE, ReleasePromotionService.TARGET_READ);
            users.requireRecord(context, CredentialScope.app(context.appId()), "read");
        } catch (ApplicationException | RefreshSessionException denied) {
            return Map.of();
        }
        return new NamedParameterJdbcTemplate(jdbc).query("""
                select t.id,c.id,c.credential_name,s.selected_material_version
                from metadata_release_target t join metadata_release_target_credential s on s.app_id=t.app_id
                    and s.target_id=t.id and s.id=t.credential_slot_id and s.security_revision=t.version_no and s.state='ACTIVE'
                    and s.target_code=t.target_code and s.target_environment_id=t.target_environment_id
                    and s.target_app_code=t.target_app_code and s.service_base_url=t.service_base_url
                join credential_binding b on b.id=s.binding_id and b.credential_id=s.selected_credential_id
                    and b.consumer_type=:type and b.consumer_id=s.id and b.consumer_app_id=t.app_id and b.consumer_owner_scope='APP'
                    and b.fixed_material_version=s.selected_material_version and b.app_id=t.app_id and b.owner_scope='APP'
                join credential c on c.id=b.credential_id and c.app_id=t.app_id and c.owner_scope='APP' and c.material_kind='API_KEY'
                where t.app_id=:appId and t.id in (:targetIds) and t.status='ACTIVE'
                """, Map.of("appId", context.appId(), "targetIds", targetIds, "type", TYPE),
                (row, index) -> Map.entry(row.getLong(1), new TargetCredentialReference(
                        row.getString(2), row.getString(3), row.getString(4))))
                .stream().collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    @Override
    public BoundedPinnedHttpTransport.Response send(Execution execution, Request request, Duration timeout,
            HttpReleaseTransport.AuthorizedSend send) {
        var access = execution.access();
        if (!access.appId().equals(execution.target().appId()) || !access.appCode().equals(execution.target().targetAppCode())
                || !request.matches(execution.target())) throw denied();
        var slot = selected(execution, request);
        var binding = bindings.find(slot.scope(), slot.bindingId()).filter(slot::matches)
                .orElseThrow(ReleaseTargetCredentialAuthority::denied);
        var proof = new Proof(execution, request, slot.id(), MybatisPlusIdGenerator.nextId());
        var source = new CredentialExecution.App(access.securityContext(), proof.reference(), proof);
        var use = new CredentialUseContext(slot.scope(), slot.scope(), slot.consumer(), PURPOSE, slot.policy(),
                clock.instant().plus(timeout), source, binding.bindingGeneration());
        try (var lease = credentials.getObject().openMaterial(use, binding.id(), (root, actual) -> {
            if (root.currentVersion() != slot.materialVersion()) throw denied();
        })) {
            if (!(lease.material() instanceof CredentialMaterial.ApiKey key)) throw denied();
            var permit = lease.permit();
            try {
                return send.send(key.key(), permit::consume, () -> Duration.between(clock.instant(), permit.expiresAt()));
            } catch (ReleaseTargetRejectedException rejected) {
                Object remoteCode = rejected.details().get("targetErrorCode");
                Object status = rejected.details().get("targetHttpStatus");
                if (request.operation() == Operation.PUSH && remoteCode instanceof String code
                        && KNOWN_PRE_WRITE_REJECTIONS.contains(code) && status instanceof Integer httpStatus
                        && httpStatus >= 400 && httpStatus < 500) {
                    jdbc.update("""
                            update metadata_release_credential_dispatch set rejected_at=clock_timestamp()
                            where app_id=? and id=? and operation='PUSH' and rejected_at is null
                            """, access.appId(), proof.dispatchId());
                }
                throw rejected;
            }
        }
    }

    private ReleaseTargetCredentialSlots.Slot selected(Execution execution, Request request) {
        Long appId = execution.access().appId();
        Long slotId;
        if (execution instanceof ManagedReleaseTargets.Candidate candidate && request.operation() == Operation.IDENTITY) {
            slotId = candidate.slotId();
        } else if (execution instanceof Publication publication && publication.permits(request)) {
            var promotion = promotion(publication, false);
            if (promotion.deliveryOutcome() != null) throw denied();
            if (request.operation() == Operation.PUSH && (promotion.receiptOnly() || promotion.installationId() != null)) {
                throw new ReceiptLookupRequired();
            }
            slotId = promotion.slotId();
            if (slotId == null) {
                slotId = slots.current(appId, publication.target().id(), false)
                        .filter(current -> current.target().equals(publication.target()))
                        .map(ReleaseTargetCredentialSlots.Current::slotId).orElseThrow(ReleaseTargetCredentialAuthority::denied);
            }
        } else throw denied();
        return slots.find(appId, slotId, false).filter(slot -> slot.bindingId() != null)
                .orElseThrow(ReleaseTargetCredentialAuthority::denied);
    }

    @Override
    public CredentialConsumerPolicy lockForAppUse(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        return lockForAppAdmission(context, binding, execution).policy();
    }

    @Override
    public AppAdmission lockForAppAdmission(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        if (!(execution.proof() instanceof Proof proof) || !execution.reference().equals(proof.reference())
                || !execution.securityContext().equals(proof.execution().access().securityContext()) || !PURPOSE.equals(context.purpose())) throw denied();
        var target = proof.execution().target();
        var current = slots.current(execution.sourceAppId(), target.id(), true).orElse(null);
        var slot = slots.find(execution.sourceAppId(), proof.slotId(), true).orElseThrow(ReleaseTargetCredentialAuthority::denied);
        if (!slot.matches(binding) || !binding.id().equals(slot.bindingId()) || !context.consumer().equals(slot.consumer())
                || !context.scope().equals(slot.scope()) || !context.consumerScope().equals(slot.scope())
                || !ReleaseTargetCredentialSlots.sameReceiver(slot.target(), target) || !proof.request().matches(target)) throw denied();

        if (proof.execution() instanceof ManagedReleaseTargets.Candidate candidate) {
            requireWriter(execution.securityContext());
            requireCandidateOwner(execution.securityContext(), slot);
            if (!"STAGED".equals(slot.state()) || !slot.id().equals(candidate.slotId()) || !slot.target().equals(target) || proof.request().operation() != Operation.IDENTITY
                    || (candidate.previous() == null ? current != null
                            : current == null || !current.target().equals(candidate.previous()))) throw denied();
            requireCredentialDestination(slot);
            return new AppAdmission(slot.policy(), earlier(slot.expiresAt(), context.deadline()));
        }
        if (!(proof.execution() instanceof Publication publication) || !publication.permits(proof.request())) throw denied();
        requirePublisher(execution.securityContext());
        var promotion = promotion(publication, true);
        if (promotion.deliveryOutcome() != null || current == null || !"ACTIVE".equals(current.target().status())
                || !ReleaseTargetCredentialSlots.sameReceiver(current.target(), target)) throw denied();
        if (promotion.slotId() == null) {
            if (!slot.id().equals(current.slotId()) || !target.equals(current.target())
                    || !slot.target().equals(target) || !"ACTIVE".equals(slot.state())) throw denied();
        } else if (!slot.id().equals(promotion.slotId()) || !Set.of("ACTIVE", "HISTORICAL").contains(slot.state())) throw denied();
        if (proof.request().operation() == Operation.ATTACHMENT && !Objects.equals(publication.installationId(), promotion.installationId())) {
            throw denied();
        }
        if (proof.request().operation() == Operation.PUSH && (promotion.receiptOnly() || promotion.installationId() != null)) {
            throw new ReceiptLookupRequired();
        }
        requireCredentialDestination(slot);
        return new AppAdmission(slot.policy(), context.deadline());
    }

    @Override
    public void confirmAppDispatch(CredentialUseContext context, CredentialBinding binding, CredentialExecution.App execution) {
        var proof = (Proof) execution.proof();
        var request = proof.request();
        var access = proof.execution().access();
        Long promotionId = proof.execution() instanceof Publication publication ? publication.promotion().id() : null;
        if (request.operation() == Operation.PUSH && jdbc.update("""
                update metadata_release_promotion set credential_slot_id=?
                where app_id=? and id=? and (credential_slot_id is null or credential_slot_id=?)
                    and target_installation_id is null and not legacy_receipt_only and delivery_outcome is null
                """, proof.slotId(), access.appId(), promotionId, proof.slotId()) != 1) throw new ReceiptLookupRequired();
        int inserted = jdbc.update("""
                insert into metadata_release_credential_dispatch
                    (id,app_id,operation_tenant_id,requested_by,target_id,slot_id,promotion_id,operation,endpoint,dispatched_at)
                values (?,?,?,?,?,?,?,?,?,clock_timestamp()) on conflict do nothing
                """, proof.dispatchId(), access.appId(), access.operationTenantId(), access.actor().id(), proof.execution().target().id(),
                proof.slotId(), promotionId, request.operation().name(), request.endpoint().toASCIIString());
        if (inserted != 1) {
            if (request.operation() == Operation.PUSH) throw new ReceiptLookupRequired();
            throw denied();
        }
    }

    private Promotion promotion(Publication publication, boolean lock) {
        var expected = publication.promotion();
        return jdbc.query("""
                select credential_slot_id,target_installation_id,legacy_receipt_only,delivery_outcome
                from metadata_release_promotion
                where app_id=? and id=? and target_id=? and bundle_id=? and idempotency_key=? and target_environment_id=?
                """ + (lock ? " for update" : ""), (row, index) -> new Promotion(row.getObject(1, Long.class),
                        row.getObject(2, Long.class), row.getBoolean(3), row.getString(4)),
                publication.access().appId(), expected.id(), publication.target().id(), expected.bundleId(),
                expected.idempotencyKey(), publication.target().targetEnvironmentId()).stream().findFirst()
                .orElseThrow(ReleaseTargetCredentialAuthority::denied);
    }

    private void requireCandidateOwner(SecurityContext context, ReleaseTargetCredentialSlots.Slot slot) {
        if (!Set.of("STAGED", "ACTIVATING").contains(slot.state()) || !Objects.equals(slot.actorId(), context.actor().actorId())
                || !Objects.equals(slot.sessionId(), context.sessionId())
                || !Objects.equals(slot.operationTenantId(), context.tenantId())
                || !clock.instant().isBefore(slot.expiresAt())) throw denied();
    }

    private static Instant earlier(Instant first, Instant second) { return first.isBefore(second) ? first : second; }

    static CredentialException denied() {
        return new CredentialException(ErrorType.FORBIDDEN, "METADATA_RELEASE_CREDENTIAL_ACCESS_DENIED");
    }
}
