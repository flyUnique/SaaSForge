package io.saasforge.app.credential.storage;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.StorageWriteRepository;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantIds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static io.saasforge.app.credential.storage.StorageCredentialPolicy.BOOTSTRAP;
import static io.saasforge.app.credential.storage.StorageExecutionAuthority.denied;

final class PlatformStorageBucketBootstrap implements ScopedCredentialConsumerPort, AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(PlatformStorageBucketBootstrap.class);
    private static final Duration MAX_EXECUTION = Duration.ofSeconds(20);
    private static final CredentialScope GLOBAL = CredentialScope.global();
    private static final CredentialAuthenticationScheme SCHEME = CredentialAuthenticationScheme.AWS_SIGV4;

    enum Result { CREATED, ALREADY_EXISTS }

    record Command(Long revisionId, long selectionVersion, Long bindingId) { }

    private record Proof(JdbcPlatformStorageTargets.Selection selection, Target target, CredentialBinding binding,
            Long tenantId, String reference, MinioBucketBootstrapTransport.Invocation invocation) implements CredentialExecution.PlatformProof { }

    private final JdbcPlatformStorageTargets registrations;
    private final StorageWriteRepository targets;
    private final CredentialRepository records;
    private final CredentialBindingRepository bindings;
    private final ManagedStorageCredentials objects;
    private final CurrentCredentialUser users;
    private final ObjectProvider<CredentialAccessService> access;
    private final ObjectProvider<CredentialBindingService> bindingService;
    private final CredentialUnitOfWork transactions;
    private final JdbcTemplate jdbc;
    private final MinioBucketBootstrapTransport transport;

    PlatformStorageBucketBootstrap(JdbcPlatformStorageTargets registrations, StorageWriteRepository targets,
            CredentialRepository records, CredentialBindingRepository bindings, ManagedStorageCredentials objects,
            CurrentCredentialUser users, ObjectProvider<CredentialAccessService> access,
            ObjectProvider<CredentialBindingService> bindingService, CredentialUnitOfWork transactions, JdbcTemplate jdbc, Clock clock) {
        this.registrations = registrations;
        this.targets = targets;
        this.records = records;
        this.bindings = bindings;
        this.objects = objects;
        this.users = users;
        this.access = access;
        this.bindingService = bindingService;
        this.transactions = transactions;
        this.jdbc = jdbc;
        this.transport = new MinioBucketBootstrapTransport(clock);
    }

    @Override public String consumerType() { return BOOTSTRAP; }

    CredentialBinding bind(SecurityContext supplied, Long revisionId, Long credentialId) {
        var manager = requireManager(supplied);
        var target = requireMinio(target(revisionId));
        var root = records.find(GLOBAL, credentialId).orElseThrow(StorageExecutionAuthority::denied);
        return bindingService.getObject().bindScoped(manager, new BindCredentialCommand(GLOBAL, credentialId,
                GLOBAL, consumer(target), BOOTSTRAP, policy(target), SCHEME, root.currentVersion()));
    }

    void unbind(SecurityContext supplied, Long revisionId, Long bindingId, long expectedVersion) {
        var manager = requireManager(supplied);
        var target = requireMinio(target(revisionId));
        if (bindings.find(GLOBAL, bindingId).filter(binding -> matches(target, binding)).isEmpty()) throw denied();
        bindingService.getObject().unbindScoped(manager, GLOBAL, bindingId, expectedVersion);
    }

    /** Internal activation entry point. One actual invocation owns both short-lived dispatch permits. */
    Result initialize(Command command) {
        return initialize(command, MAX_EXECUTION);
    }

    Result initialize(Command command, Duration budget) {
        if (budget.isZero() || budget.isNegative() || budget.compareTo(MAX_EXECUTION) > 0) {
            throw new IllegalArgumentException("Invalid bucket bootstrap execution budget");
        }
        transactions.requireNoTransaction();
        var invocation = transport.invocation(budget);
        var selection = registrations.selection();
        if (selection.revisionId() == null || !selection.revisionId().equals(command.revisionId())
                || selection.version() != command.selectionVersion()) throw denied();
        var target = requireMinio(target(command.revisionId()));
        var binding = activeBinding(target);
        if (!binding.id().equals(command.bindingId())) throw denied();

        var proof = new Proof(selection, target, binding, TenantIds.DEFAULT_PLATFORM_TENANT_ID,
                "file-storage-bootstrap:" + target.revisionId() + ":" + MybatisPlusIdGenerator.nextId(),
                invocation);
        var execution = new CredentialExecution.Platform(proof.tenantId(), proof.reference(), proof);
        var use = new CredentialUseContext(GLOBAL, GLOBAL, consumer(target), BOOTSTRAP, policy(target),
                invocation.wallDeadline(), execution, binding.bindingGeneration());
        try {
            Result result;
            if (dispatch(use, proof, MinioBucketBootstrapTransport.Action.EXISTS)) {
                result = Result.ALREADY_EXISTS;
            } else {
                dispatch(use, proof, MinioBucketBootstrapTransport.Action.CREATE);
                result = Result.CREATED;
            }
            log.info("platformStorageBucketBootstrapCompleted revisionId={} executionReference={} result={}",
                    target.revisionId(), execution.reference(), result);
            return result;
        } catch (CredentialException | DataAccessException rejected) {
            log.warn("platformStorageBucketBootstrapRejectedBeforeDispatch revisionId={} executionReference={}", target.revisionId(), execution.reference());
            throw rejected;
        } catch (RuntimeException failed) {
            log.warn("platformStorageBucketBootstrapUnconfirmed revisionId={} executionReference={}", target.revisionId(), execution.reference());
            throw failed;
        }
    }

    private boolean dispatch(CredentialUseContext use, Proof proof, MinioBucketBootstrapTransport.Action action) {
        proof.invocation().remainingNanos();
        try (var lease = access.getObject().openMaterial(use, proof.binding().id(),
                (root, binding) -> proof.invocation().remainingNanos())) {
            if (!(lease.material() instanceof CredentialMaterial.AwsAccessKey aws)) throw denied();
            return proof.invocation().execute(proof.target(), action, aws, lease.permit());
        }
    }

    @Override public CredentialConsumerPolicy lockForBinding(SecurityContext supplied, BindCredentialCommand command) {
        requireManager(supplied);
        registrations.lockSelection();
        var target = requireMinio(registrations.lockRevision(command.consumer().id()));
        var policy = policy(target);
        if (!GLOBAL.equals(command.scope()) || !GLOBAL.equals(command.consumerScope())
                || !consumer(target).equals(command.consumer()) || !BOOTSTRAP.equals(command.purpose())
                || command.scheme() != SCHEME || command.fixedMaterialVersion() == null
                || bindings.lastGeneration(GLOBAL, consumer(target), BOOTSTRAP, policy.target()) != 0) throw denied();
        return policy;
    }

    @Override public void lockForUnbinding(SecurityContext supplied, CredentialBinding binding) {
        requireManager(supplied);
        registrations.lockSelection();
        var target = requireMinio(registrations.lockRevision(binding.consumer().id()));
        if (!matches(target, binding)) throw denied();
    }

    @Override public CredentialConsumerPolicy lockForAppUse(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        throw denied();
    }

    @Override public CredentialConsumerPolicy lockForPlatformUse(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.Platform execution) {
        if (!(execution.proof() instanceof Proof proof) || !proof.tenantId().equals(execution.tenantId())
                || !proof.reference().equals(execution.reference()) || !proof.invocation().wallDeadline().equals(context.deadline())
                || !proof.binding().equals(binding)) throw denied();

        // Serialize tenant and owner changes before the vault locks its credential root and binding rows.
        boundLockWait(proof.invocation());
        if (jdbc.queryForList("select id from sys_tenant where id=? and tenant_type='ADMIN' and status='ACTIVE' for update",
                Long.class, proof.tenantId()).size() != 1) throw denied();
        if (!registrations.lockSelection().equals(proof.selection())
                || !registrations.lockRevision(proof.target().revisionId()).equals(proof.target())
                || !activeBinding(proof.target()).equals(binding)) throw denied();
        boundLockWait(proof.invocation());
        return policy(proof.target());
    }

    /** Local to the vault transaction and preserves any stricter configured PostgreSQL lock timeout. */
    private void boundLockWait(MinioBucketBootstrapTransport.Invocation invocation) {
        long millis = Math.max(1, TimeUnit.NANOSECONDS.toMillis(invocation.remainingNanos()));
        jdbc.queryForObject("""
                select set_config('lock_timeout',
                    (case when setting::bigint = 0 then ? else least(setting::bigint, ?) end)::text || 'ms', true)
                from pg_settings where name = 'lock_timeout'
                """, String.class, millis, millis);
    }

    private SecurityContext requireManager(SecurityContext supplied) {
        var manager = objects.maintainer(users.requireRecord(supplied, GLOBAL, "read"));
        if (!TenantIds.DEFAULT_PLATFORM_TENANT_ID.equals(manager.tenantId())
                || !manager.hasDataScope(PlatformStorageTargetManagement.RECORD, DataScopeType.ALL)
                || !manager.hasDataScope(PlatformStorageTargetManagement.BINDING, DataScopeType.ALL)) throw denied();
        return manager;
    }

    private Target target(Long revisionId) {
        try {
            return targets.globalTarget(revisionId);
        } catch (IllegalStateException missing) {
            throw denied();
        }
    }

    private static Target requireMinio(Target target) {
        if (!"MINIO".equals(target.provider())) throw denied();
        PlatformStorageTargetManagement.requireSupported(target);
        return target;
    }

    private CredentialBinding activeBinding(Target target) {
        return bindings.findActiveConsumer(GLOBAL, consumer(target), BOOTSTRAP)
                .filter(binding -> matches(target, binding)).orElseThrow(StorageExecutionAuthority::denied);
    }

    private static boolean matches(Target target, CredentialBinding binding) {
        return GLOBAL.equals(binding.scope()) && GLOBAL.equals(binding.consumerScope()) && consumer(target).equals(binding.consumer())
                && BOOTSTRAP.equals(binding.purpose()) && binding.scheme() == SCHEME && binding.fixedMaterialVersion() != null
                && policy(target).equals(binding.consumerPolicy());
    }

    private static CredentialConsumerRef consumer(Target target) {
        return new CredentialConsumerRef(BOOTSTRAP, target.revisionId());
    }

    private static CredentialConsumerPolicy policy(Target target) {
        var coordinates = StorageCredentialPolicy.policy(target);
        return new CredentialConsumerPolicy(coordinates.target(), coordinates.revision(),
                Sha256Digests.framed(BOOTSTRAP, coordinates.securityConfigurationDigest()));
    }

    @Override public void close() { transport.close(); }
}
