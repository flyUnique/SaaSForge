package io.saasforge.app.credential.releasetarget;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.metadatarelease.config.MetadataReleaseProperties;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.metadatarelease.adapter.http.HttpReleaseTransport;
import io.saasforge.metadatarelease.core.ReleaseTargetIdentityConflictException;
import io.saasforge.metadatarelease.core.ReleasePromotionService.Publication;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository.TargetRecord;
import io.saasforge.metadatarelease.port.ReleaseTargetRegistrationPort;
import io.saasforge.metadatarelease.port.ReleaseTransportPort;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.stream.Stream;

import static io.saasforge.app.credential.releasetarget.ReleaseTargetCredentialAuthority.denied;
import static io.saasforge.app.credential.releasetarget.ReleaseTargetCredentialSlots.PURPOSE;

public final class ManagedReleaseTargets implements ReleaseTargetRegistrationPort {
    private static final Logger LOG = LoggerFactory.getLogger(ManagedReleaseTargets.class);
    private final ReleaseTargetCredentialSlots slots;
    private final ReleaseTargetCredentialAuthority authority;
    private final CredentialBindingService bindingService;
    private final CredentialBindingRepository bindings;
    private final CredentialRepository credentials;
    private final ReleaseTransportPort transport;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final MetadataReleaseProperties properties;
    private final Clock clock;

    public ManagedReleaseTargets(ReleaseTargetCredentialSlots slots, ReleaseTargetCredentialAuthority authority,
            CredentialBindingService bindingService, CredentialBindingRepository bindings, CredentialRepository credentials,
            ReleaseTransportPort transport, JdbcTemplate jdbc, PlatformTransactionManager manager,
            MetadataReleaseProperties properties, CredentialAdoptionReadiness readiness, Clock clock) {
        this.slots = slots;
        this.authority = authority;
        this.bindingService = bindingService;
        this.bindings = bindings;
        this.credentials = credentials;
        this.transport = transport;
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(manager);
        this.properties = properties;
        this.clock = clock;
        readiness.requireReady(ReleaseTargetCredentialSlots.TYPE, ReleaseTargetCredentialSlots.STAGE, false);
        if (slots.hasUnmanagedActiveTarget()) throw new IllegalStateException("METADATA_RELEASE_TARGET_CUTOVER_REQUIRED");
    }

    static final class Candidate implements ReleaseTransportPort.Execution {
        private final ReleaseAccess access;
        private final TargetRecord target;
        private final TargetRecord previous;
        private final Long slotId;

        private Candidate(ReleaseAccess access, TargetRecord target, TargetRecord previous, Long slotId) {
            this.access = access;
            this.target = target;
            this.previous = previous;
            this.slotId = slotId;
        }

        @Override public ReleaseAccess access() { return access; }
        @Override public TargetRecord target() { return target; }
        TargetRecord previous() { return previous; }
        Long slotId() { return slotId; }
    }

    @Override
    public TargetRecord create(ReleaseAccess access, String targetCode, String targetEnvironmentId, URI serviceBaseUri, Long credentialId) {
        var target = new TargetRecord(MybatisPlusIdGenerator.nextId(), access.appId(), text(targetCode, 128),
                text(targetEnvironmentId, 128), access.appCode(), URI.create(serviceBaseUri.toASCIIString()), "ACTIVE", 0);
        return verifyAndActivate(new Candidate(access, target, null, MybatisPlusIdGenerator.nextId()), credentialId);
    }

    @Override
    public TargetRecord replace(ReleaseAccess access, TargetRecord previous, Long credentialId) {
        if (!access.appId().equals(previous.appId()) || !access.appCode().equals(previous.targetAppCode())
                || !"ACTIVE".equals(previous.status())) throw denied();
        var target = new TargetRecord(previous.id(), previous.appId(), previous.targetCode(), previous.targetEnvironmentId(),
                previous.targetAppCode(), previous.serviceBaseUri(), "ACTIVE", Math.addExact(previous.versionNo(), 1));
        return verifyAndActivate(new Candidate(access, target, previous, MybatisPlusIdGenerator.nextId()), credentialId);
    }

    private TargetRecord verifyAndActivate(Candidate candidate, Long credentialId) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("RELEASE_PROMOTION_EXTERNAL_IO_IN_TRANSACTION");
        }
        HttpReleaseTransport.validateBaseUri(candidate.target().serviceBaseUri(), properties.isAllowLoopbackHttp());
        authority.requireWriter(candidate.access().securityContext());
        retryUnusedSlots(candidate.target().appId());
        transactions.executeWithoutResult(status -> stage(candidate, credentialId));
        try {
            var identity = transport.identify(candidate);
            if (!candidate.target().targetAppCode().equals(identity.targetAppCode())) {
                throw ReleaseTargetIdentityConflictException.appMismatch();
            }
            if (!candidate.target().targetEnvironmentId().equals(identity.targetEnvironmentId())) {
                throw ReleaseTargetIdentityConflictException.environmentMismatch();
            }
            transactions.executeWithoutResult(status -> activate(candidate));
        } catch (RuntimeException failure) {
            try {
                retireUnused(candidate.target().appId(), candidate.target().id(), candidate.slotId(), true);
            } catch (RuntimeException cleanup) {
                // An uncommitted candidate expires even if its cleanup transaction cannot run.
                failure.addSuppressed(new IllegalStateException("METADATA_RELEASE_CANDIDATE_CLEANUP_UNAVAILABLE"));
            }
            throw failure;
        }
        return candidate.target();
    }

    @Override
    public void requireLocalReplay(Publication publication) {
        authority.requirePublisher(publication.access().securityContext());
    }

    @Override
    public void retireDrained(Publication publication) {
        try {
            jdbc.query("""
                    select credential_slot_id from metadata_release_promotion
                    where app_id=? and id=? and target_id=? and bundle_id=? and idempotency_key=?
                      and delivery_outcome is not null and credential_slot_id is not null
                    """, (row, index) -> row.getLong(1), publication.access().appId(), publication.promotion().id(),
                    publication.target().id(), publication.promotion().bundleId(), publication.promotion().idempotencyKey())
                    .forEach(slotId -> retireUnused(publication.access().appId(), publication.target().id(), slotId, false));
        } catch (RuntimeException cleanup) {
            LOG.warn("METADATA_RELEASE_HISTORICAL_BINDING_CLEANUP_UNAVAILABLE promotionId={}", publication.promotion().id());
        }
    }

    private record CandidateKey(Long targetId, Long slotId, boolean expired) { }

    private void retryUnusedSlots(Long appId) {
        var unused = jdbc.query("""
                select s.target_id,s.id,s.state='STAGED' as expired
                from metadata_release_target_credential s
                join credential_binding b on b.id=s.binding_id and b.app_id=s.app_id and b.status='ACTIVE'
                where s.app_id=? and ((s.state='STAGED' and s.expires_at<=?) or
                    (s.state='HISTORICAL' and not exists(select 1 from metadata_release_promotion p
                        where p.app_id=s.app_id and p.credential_slot_id=s.id and p.delivery_outcome is null)))
                order by s.created_at,s.id limit 32
                """, (row, index) -> new CandidateKey(row.getLong(1), row.getLong(2), row.getBoolean(3)),
                appId, Timestamp.from(clock.instant()));
        for (var slot : unused) {
            try {
                retireUnused(appId, slot.targetId(), slot.slotId(), slot.expired());
            } catch (RuntimeException cleanup) {
                LOG.warn("METADATA_RELEASE_UNUSED_BINDING_CLEANUP_UNAVAILABLE slotId={}", slot.slotId());
            }
        }
    }

    private void stage(Candidate candidate, Long credentialId) {
        var user = authority.requireWriter(candidate.access().securityContext());
        var target = candidate.target();
        if (candidate.previous() != null) {
            requirePrevious(candidate);
        } else if (Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from metadata_release_target where app_id=? and target_code=?)
                """, Boolean.class, target.appId(), target.targetCode()))) {
            throw duplicate();
        }

        var scope = CredentialScope.app(target.appId());
        var root = credentials.findForUpdate(scope, credentialId).filter(value -> value.kind() == CredentialKind.API_KEY)
                .orElseThrow(ReleaseTargetCredentialAuthority::denied);
        slots.requireCredentialDestination(target, credentialId);
        var now = clock.instant();
        var expiry = now.plus(Duration.ofMinutes(2));
        jdbc.update("""
                insert into metadata_release_target_credential
                    (id,app_id,target_id,target_code,target_environment_id,target_app_code,service_base_url,security_revision,
                     selected_credential_id,selected_material_version,state,actor_id,operation_tenant_id,session_id,created_at,expires_at)
                values (?,?,?,?,?,?,?,?,?,?,'STAGED',?,?,?,?,?)
                """, candidate.slotId(), target.appId(), target.id(), target.targetCode(), target.targetEnvironmentId(),
                target.targetAppCode(), target.serviceBaseUri().toASCIIString(), target.versionNo(), credentialId, root.currentVersion(),
                user.actor().actorId(), user.tenantId(), user.sessionId(), Timestamp.from(now), Timestamp.from(expiry));

        var slot = slots.find(target.appId(), candidate.slotId(), false).orElseThrow();
        var binding = bind(user, slot, null);
        attach(slot, binding, "STAGED");
    }

    private CredentialBinding bind(SecurityContext user, ReleaseTargetCredentialSlots.Slot slot,
            Long fixedVersion) {
        return bindingService.bindScoped(user, new BindCredentialCommand(slot.scope(), slot.credentialId(), slot.scope(),
                slot.consumer(), PURPOSE, slot.policy(), CredentialAuthenticationScheme.API_KEY, fixedVersion));
    }

    private void attach(ReleaseTargetCredentialSlots.Slot slot, CredentialBinding binding, String state) {
        if (jdbc.update("""
                update metadata_release_target_credential set binding_id=?
                where app_id=? and id=? and state=? and binding_id is null
                """, binding.id(), slot.target().appId(), slot.id(), state) != 1) throw denied();
    }

    private void activate(Candidate candidate) {
        var user = authority.requireWriter(candidate.access().securityContext());
        var target = candidate.target();
        var previous = candidate.previous() == null ? null : requirePrevious(candidate);
        var slot = slots.find(target.appId(), candidate.slotId(), true)
                .filter(value -> value.target().equals(target) && "STAGED".equals(value.state())
                        && clock.instant().isBefore(value.expiresAt())
                        && user.sessionId().equals(value.sessionId()))
                .orElseThrow(ReleaseTargetCredentialAuthority::denied);
        var drained = previous == null || authority.hasPendingPromotions(target.appId(), previous.slotId()) ? null
                : slots.find(target.appId(), previous.slotId(), true).orElseThrow(ManagedReleaseTargets::stale);
        var roots = Stream.of(slot.credentialId(), drained == null ? slot.credentialId() : drained.credentialId())
                .distinct().sorted().map(id -> credentials.findForUpdate(slot.scope(), id)
                        .orElseThrow(ReleaseTargetCredentialAuthority::denied)).toList();
        CredentialRecord root = roots.stream().filter(value -> value.id().equals(slot.credentialId())).findFirst().orElseThrow();
        slots.requireCredentialDestination(target, slot.credentialId());
        var binding = bindings.findForUpdate(slot.scope(), slot.bindingId())
                .filter(slot::matches).filter(value -> value.status() == CredentialBinding.Status.ACTIVE)
                .orElseThrow(ReleaseTargetCredentialAuthority::denied);
        if (root.status() != CredentialStatus.ACTIVE || root.kind() != CredentialKind.API_KEY
                || root.policyGeneration() != binding.policyGeneration()
                || root.currentVersion() != slot.materialVersion()
                || root.expiresAt() != null && !clock.instant().isBefore(root.expiresAt())) throw denied();
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from metadata_release_credential_dispatch
                    where app_id=? and slot_id=? and target_id=? and requested_by=? and operation_tenant_id=?
                        and operation='IDENTITY' and promotion_id is null and endpoint=?)
                """, Boolean.class, target.appId(), slot.id(), target.id(), user.actor().actorId(), user.tenantId(),
                ReleaseTransportPort.Request.identity(target).endpoint().toASCIIString()))) throw denied();

        if (!bindings.unbind(binding.unbind(MetadataMaintenanceActor.from(user), clock.instant()), binding.versionNo())
                || jdbc.update("""
                    update metadata_release_target_credential set state='ACTIVATING',binding_id=null
                    where app_id=? and id=? and state='STAGED' and binding_id=?
                    """, target.appId(), slot.id(), binding.id()) != 1) throw denied();
        var fixed = bind(user, slot, slot.materialVersion());
        attach(slot, fixed, "ACTIVATING");

        if (previous == null) {
            if (jdbc.update("""
                    insert into metadata_release_target
                        (id,app_id,target_code,target_environment_id,target_app_code,service_base_url,credential_slot_id,status,
                        created_by_type,created_by_id,created_at,updated_by_type,updated_by_id,updated_at,version_no)
                    values (?,?,?,?,?,?,?,'ACTIVE','SYS_USER',?,clock_timestamp(),'SYS_USER',?,clock_timestamp(),0)
                    on conflict on constraint uk_metadata_target_code do nothing
                    """, target.id(), target.appId(), target.targetCode(), target.targetEnvironmentId(), target.targetAppCode(),
                    target.serviceBaseUri().toASCIIString(), slot.id(), user.actor().actorId(), user.actor().actorId()) != 1) throw duplicate();
        } else {
            if (jdbc.update("""
                    update metadata_release_target set credential_slot_id=?,version_no=?,updated_by_type='SYS_USER',
                        updated_by_id=?,updated_execution_reference=null,updated_at=clock_timestamp()
                    where app_id=? and id=? and version_no=? and status='ACTIVE' and credential_slot_id=?
                    """, slot.id(), target.versionNo(), user.actor().actorId(), target.appId(), target.id(),
                    previous.target().versionNo(), previous.slotId()) != 1) throw stale();
            if (jdbc.update("""
                    update metadata_release_target_credential set state='HISTORICAL'
                    where app_id=? and target_id=? and id=? and state='ACTIVE'
                    """, target.appId(), target.id(), previous.slotId()) != 1) throw stale();
        }
        if (jdbc.update("""
                update metadata_release_target_credential set state='ACTIVE'
                where app_id=? and id=? and state='ACTIVATING'
                """, target.appId(), slot.id()) != 1) throw denied();
        if (drained != null) unbindRetired(drained);
    }

    private ReleaseTargetCredentialSlots.Current requirePrevious(Candidate candidate) {
        return slots.current(candidate.target().appId(), candidate.target().id(), true)
                .filter(value -> value.slotId() != null && value.target().equals(candidate.previous()))
                .orElseThrow(ManagedReleaseTargets::stale);
    }

    private void retireUnused(Long appId, Long targetId, Long slotId, boolean failedCandidate) {
        transactions.executeWithoutResult(status -> {
            slots.current(appId, targetId, true);
            var slot = slots.find(appId, slotId, true).orElseThrow();
            if (!slot.target().id().equals(targetId)) throw denied();
            if (failedCandidate) {
                if (!"STAGED".equals(slot.state())) return;
                jdbc.update("update metadata_release_target_credential set state='FAILED' where app_id=? and id=?", appId, slotId);
            } else if (!"HISTORICAL".equals(slot.state()) || authority.hasPendingPromotions(appId, slotId)) {
                return;
            }
            unbindRetired(slot);
        });
    }

    private void unbindRetired(ReleaseTargetCredentialSlots.Slot slot) {
        if (slot.bindingId() == null) return;
        credentials.findForUpdate(slot.scope(), slot.credentialId()).orElseThrow();
        var binding = bindings.findForUpdate(slot.scope(), slot.bindingId()).filter(slot::matches).orElseThrow();
        if (binding.status() == CredentialBinding.Status.ACTIVE && !bindings.unbind(binding.unbind(
                MetadataMaintenanceActor.system("metadata-release-target:retire:" + slot.id()), clock.instant()), binding.versionNo())) {
            throw denied();
        }
    }

    private static String text(String value, int max) {
        if (value == null || value.isBlank() || !value.equals(value.trim()) || value.length() > max
                || value.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("METADATA_RELEASE_TARGET_INVALID");
        return value;
    }

    private static ApplicationException stale() {
        return new ApplicationException(ErrorType.CONFLICT, "METADATA_RELEASE_TARGET_VERSION_CONFLICT", "目标配置已变更，请刷新后重试");
    }

    private static ApplicationException duplicate() {
        return new ApplicationException(ErrorType.CONFLICT, "METADATA_RELEASE_TARGET_CODE_EXISTS", "目标代码已存在，请使用其他代码或管理已有目标");
    }
}
