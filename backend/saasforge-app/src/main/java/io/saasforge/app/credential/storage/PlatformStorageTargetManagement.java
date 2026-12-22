package io.saasforge.app.credential.storage;

import com.qcloud.cos.internal.BucketNameUtils;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.error.ErrorType;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.StorageWriteRepository;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import io.minio.BucketExistsArgs;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.Objects;

import static io.saasforge.app.credential.storage.StorageExecutionAuthority.denied;

@Service
final class PlatformStorageTargetManagement {
    static final String RECORD = "credential:platform-record";
    static final String BINDING = "credential:platform-binding";
    static final String MATERIAL_USE = "credential:platform-material:use";
    private static final CredentialScope GLOBAL = CredentialScope.global();

    enum Provider { MINIO, COS }
    enum UnbindBlock { CURRENT, ORIGINAL_INVENTORY }

    record StorageTargetBindingView(String id, String version, String credentialId, String materialVersion) {
        static StorageTargetBindingView from(CredentialBinding binding) {
            return new StorageTargetBindingView(binding.id().toString(), Long.toString(binding.versionNo()), binding.credentialId().toString(),
                    binding.fixedMaterialVersion().toString());
        }
    }
    record StorageTargetRevisionView(String revisionId, String provider, String bucket, String endpoint, String region,
            String boundedReadRegion, StorageTargetBindingView binding, boolean canBind, UnbindBlock unbindBlockedBy) { }
    record StorageTargetListView(String selectionVersion, String currentRevisionId, boolean canRegister, boolean canBind,
            List<StorageTargetRevisionView> revisions) { }
    record StorageTargetSelectionView(String selectionVersion, String currentRevisionId) { }

    private final JdbcPlatformStorageTargets registrations;
    private final StorageWriteRepository targets;
    private final CurrentCredentialUser users;
    private final ManagedStorageCredentials managed;
    private final CredentialRepository records;
    private final CredentialBindingRepository bindings;
    private final CredentialBindingService bindingService;
    private final CredentialUnitOfWork transactions;
    private final Clock clock;

    PlatformStorageTargetManagement(JdbcPlatformStorageTargets registrations, StorageWriteRepository targets,
            CurrentCredentialUser users, ManagedStorageCredentials managed, CredentialRepository records,
            CredentialBindingRepository bindings, CredentialBindingService bindingService, CredentialUnitOfWork transactions,
            Clock clock) {
        this.registrations = registrations;
        this.targets = targets;
        this.users = users;
        this.managed = managed;
        this.records = records;
        this.bindings = bindings;
        this.bindingService = bindingService;
        this.transactions = transactions;
        this.clock = clock;
    }

    StorageTargetListView list(SecurityContext supplied) {
        var current = reader(supplied);
        var selection = registrations.selection();
        return new StorageTargetListView(Long.toString(selection.version()), Objects.toString(selection.revisionId(), null),
                canWrite(current), canBind(current), registrations.revisions().stream().map(target -> view(target, selection)).toList());
    }

    StorageTargetRevisionView register(SecurityContext supplied, Provider provider, String bucket, String endpoint,
            String region, String boundedReadRegion) {
        var current = writer(supplied);
        var target = operatorTarget(provider, bucket, endpoint, region, boundedReadRegion);
        return transactions.required(() -> {
            var actor = writer(current);
            targets.registerTarget(target, new Execution(actor.tenantId(), actor.appId(), FileActorType.SYS_USER,
                    actor.actor().actorId(), actor.sessionId(), null));
            return view(target, registrations.selection());
        });
    }

    StorageTargetBindingView bind(SecurityContext supplied, Long revisionId, Long credentialId) {
        var current = bindingManager(supplied);
        requireSupported(findTarget(revisionId));
        return StorageTargetBindingView.from(managed.bind(current, revisionId, credentialId));
    }

    void unbind(SecurityContext supplied, Long revisionId, Long bindingId, long expectedBindingVersion) {
        var current = bindingManager(supplied);
        var target = findTarget(revisionId);
        var binding = managed.activeBinding(target).filter(value -> value.id().equals(bindingId))
                .orElseThrow(PlatformStorageTargetManagement::selectionConflict);
        bindingService.unbindScoped(current, GLOBAL, binding.id(), expectedBindingVersion);
    }

    StorageTargetSelectionView select(SecurityContext supplied, Long revisionId, Long bindingId, Long expectedCurrentRevisionId,
            long expectedSelectionVersion) {
        var current = bindingManager(writer(supplied));
        return transactions.required(() -> {
            var selection = registrations.lockSelection();
            if (selection.version() != expectedSelectionVersion || !Objects.equals(selection.revisionId(), expectedCurrentRevisionId))
                throw selectionConflict();
            var target = registrations.lockRevision(revisionId);
            requireSupported(target);
            var binding = managed.activeBinding(target).filter(value -> value.id().equals(bindingId))
                    .orElseThrow(PlatformStorageTargetManagement::selectionConflict);
            var actor = bindingManager(writer(current));
            requireUsableBinding(binding);
            if (revisionId.equals(selection.revisionId())) {
                if (!bindingId.equals(selection.bindingId())) throw selectionConflict();
                return selectionView(selection);
            }
            return selectionView(registrations.select(selection, revisionId, bindingId, actor));
        });
    }

    private void requireUsableBinding(CredentialBinding binding) {
        var root = records.findForUpdate(GLOBAL, binding.credentialId()).orElseThrow(PlatformStorageTargetManagement::selectionConflict);
        if (root.status() != CredentialStatus.ACTIVE || root.currentVersion() != binding.fixedMaterialVersion()
                || root.policyGeneration() != binding.policyGeneration()
                || root.expiresAt() != null && !root.expiresAt().isAfter(clock.instant())
                || bindings.findForUpdate(GLOBAL, binding.id()).filter(binding::equals).isEmpty())
            throw new CredentialException(ErrorType.CONFLICT, "FILE_STORAGE_BINDING_INACTIVE");
    }

    private Target findTarget(Long revisionId) {
        try {
            return targets.globalTarget(revisionId);
        } catch (IllegalStateException missing) {
            throw new CredentialException(ErrorType.NOT_FOUND, "FILE_STORAGE_TARGET_NOT_FOUND");
        }
    }

    private StorageTargetRevisionView view(Target target, JdbcPlatformStorageTargets.Selection selection) {
        var binding = managed.activeBinding(target).map(StorageTargetBindingView::from).orElse(null);
        UnbindBlock blocked = null;
        if (binding != null) {
            if (target.revisionId().equals(selection.revisionId())) blocked = UnbindBlock.CURRENT;
            else if (registrations.hasOpenInventory(target.revisionId())) blocked = UnbindBlock.ORIGINAL_INVENTORY;
        }
        return new StorageTargetRevisionView(target.revisionId().toString(), target.provider(), target.bucket(), target.endpoint(), target.region(),
                target.boundedReadRegion(), binding, binding == null && supportsBinding(target), blocked);
    }

    private boolean supportsBinding(Target target) {
        try {
            requireSupported(target);
            return !managed.bindingWasRegistered(target);
        } catch (CredentialException unsupported) {
            return false;
        }
    }

    private static Target operatorTarget(Provider provider, String bucket, String endpoint, String region, String boundedReadRegion) {
        final Target target;
        try {
            target = new Target(MybatisPlusIdGenerator.nextId(), provider.name(), bucket, endpoint, region, boundedReadRegion);
        } catch (IllegalArgumentException invalid) {
            throw invalidCoordinates();
        }
        requireSupported(target);
        return target;
    }

    static void requireSupported(Target target) {
        try {
            var uri = URI.create(target.endpoint());
            if (!(uri.getRawPath().isEmpty() || uri.getRawPath().equals("/")) || uri.getPort() == 0 || uri.getPort() > 65535
                    || uri.getHost().endsWith(".") || !target.region().matches("[a-z0-9-]{1,64}")) throw invalidCoordinates();
            if ("MINIO".equals(target.provider())) {
                if (target.boundedReadRegion() == null || !target.boundedReadRegion().matches("[a-z0-9-]{1,64}"))
                    throw invalidCoordinates();
                BucketExistsArgs.builder().bucket(target.bucket()).build();
            } else {
                BucketNameUtils.validateBucketName(target.bucket());
            }
            StorageCredentialPolicy.policy(target);
        } catch (IllegalArgumentException | CredentialException invalid) {
            throw invalidCoordinates();
        }
    }

    private static CredentialException invalidCoordinates() {
        return new CredentialException(ErrorType.BAD_REQUEST, "FILE_STORAGE_TARGET_COORDINATES_INVALID");
    }

    private SecurityContext reader(SecurityContext context) {
        var current = users.requireRecord(context, GLOBAL, "read");
        if (!current.hasDataScope(RECORD, DataScopeType.ALL)) throw denied();
        return current;
    }

    private SecurityContext writer(SecurityContext context) {
        var current = reader(context);
        if (!canWrite(current)) throw denied();
        return users.requireRecord(current, GLOBAL, "write");
    }

    private SecurityContext bindingManager(SecurityContext context) {
        var current = reader(context);
        if (!canBind(current)) throw denied();
        return managed.maintainer(current);
    }

    private static boolean canWrite(SecurityContext context) { return context.hasPermission(RECORD + ":write"); }

    private static boolean canBind(SecurityContext context) {
        return context.hasPermission(BINDING + ":write") && context.hasPermission(MATERIAL_USE)
                && context.hasDataScope(BINDING, DataScopeType.ALL);
    }

    private static StorageTargetSelectionView selectionView(JdbcPlatformStorageTargets.Selection selection) {
        return new StorageTargetSelectionView(Long.toString(selection.version()), selection.revisionId().toString());
    }

    private static CredentialException selectionConflict() {
        return new CredentialException(ErrorType.CONFLICT, "FILE_STORAGE_SELECTION_CONFLICT");
    }
}
