package io.saasforge.credential.core.service;

import io.saasforge.credential.port.CredentialMaterialCodec;
import io.saasforge.credential.port.CredentialMaterialValidationPort;
import io.saasforge.credential.core.model.CredentialAction;
import io.saasforge.credential.core.model.CredentialActionType;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialPage;
import io.saasforge.credential.core.model.CredentialQuery;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialVersion;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.CredentialLifecyclePort;
import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Supplier;

public final class CredentialManagementService {
    static final CredentialLifecyclePort UNAVAILABLE_OAUTH_LIFECYCLE = new CredentialLifecyclePort() {
        @Override public void beforeRotate(CredentialRecord current, CredentialMaterial replacement) {
            if (current.kind() == CredentialKind.OAUTH2_CLIENT) {
                throw new CredentialException(ErrorType.CONFLICT, "OAUTH_STORAGE_UNAVAILABLE");
            }
        }

        @Override public void afterChange(CredentialRecord previous, CredentialRecord current, String executionReference) {
            if (current.kind() == CredentialKind.OAUTH2_CLIENT && current.status() == CredentialStatus.ACTIVE) {
                throw new CredentialException(ErrorType.CONFLICT, "OAUTH_STORAGE_UNAVAILABLE");
            }
        }
    };

    private final CredentialRepository repository;
    private final CredentialRecordPreparation preparation;
    private final CredentialUnitOfWork transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final CredentialLifecyclePort lifecycle;
    private final CredentialMaterialValidationPort validation;

    public CredentialManagementService(CredentialRepository repository, CredentialCipherPort cipher,
            CredentialMaterialCodec codec, CredentialUnitOfWork transactions, Supplier<Long> ids, Clock clock, CredentialMaterialValidationPort validation) {
        this(repository, cipher, codec, transactions, ids, clock, UNAVAILABLE_OAUTH_LIFECYCLE, validation);
    }

    public CredentialManagementService(CredentialRepository repository, CredentialCipherPort cipher,
            CredentialMaterialCodec codec, CredentialUnitOfWork transactions, Supplier<Long> ids, Clock clock,
            CredentialLifecyclePort lifecycle, CredentialMaterialValidationPort validation) {
        this.repository = Objects.requireNonNull(repository);
        this.preparation = new CredentialRecordPreparation(cipher, codec, validation, ids);
        this.transactions = Objects.requireNonNull(transactions);
        this.ids = Objects.requireNonNull(ids);
        this.clock = Objects.requireNonNull(clock);
        this.lifecycle = Objects.requireNonNull(lifecycle);
        this.validation = Objects.requireNonNull(validation);
    }

    public CredentialRecord create(SecurityContext context, CreateCredentialCommand command) {
        Objects.requireNonNull(command, "command");
        var actor = CredentialSecurity.recordMaintainer(context, command.scope(), "write");
        return createCurrent(command, actor, 1, CredentialActionType.CREATE);
    }

    /** Controlled offline import only; ordinary management APIs never expose this entry point. */
    public CredentialRecord importCurrent(SecurityContext context, CreateCredentialCommand command, long currentVersion) {
        Objects.requireNonNull(command);
        var actor = MetadataMaintenanceActor.fromSystemExecution(context);
        if (!command.scope().equals(new CredentialScope(context.appId(), context.tenantId()))) {
            throw new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_SCOPE_MISMATCH");
        }
        io.saasforge.credential.core.model.CredentialValues.positiveVersion(currentVersion);
        return createCurrent(command, actor, currentVersion, CredentialActionType.IMPORT);
    }

    private CredentialRecord createCurrent(CreateCredentialCommand command, MetadataMaintenanceActor actor,
            long currentVersion, CredentialActionType actionType) {
        var materialFacts = preparation.validateCreation(command);
        return transactions.required(() -> {
            if (repository.findByCode(command.scope(), command.code()).isPresent()) {
                throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_CODE_EXISTS");
            }
            var prepared = preparation.prepare(command, actor, currentVersion, actionType, materialFacts, clock.instant());
            repository.insert(prepared.record(), prepared.version(), prepared.secret(), prepared.action());
            return prepared.record();
        });
    }

    public CredentialRecord rotate(SecurityContext context, RotateCredentialCommand command) {
        var actor = CredentialSecurity.recordMaintainer(context, command.scope(), "rotate");
        return transactions.required(() -> {
            lifecycle.beforeLock(command.scope(), command.id());
            var current = locked(command.scope(), command.id(), command.expectedVersion());
            requireMutable(current);
            if (command.material().kind() != current.kind()) {
                throw new CredentialException(ErrorType.BAD_REQUEST, "CREDENTIAL_KIND_MISMATCH");
            }
            var materialFacts = validation.validate(command.material());
            if (current.cloudVendor() != materialFacts.cloudVendor()) {
                throw new CredentialException(ErrorType.BAD_REQUEST, "CREDENTIAL_CLOUD_VENDOR_MISMATCH");
            }
            lifecycle.beforeRotate(current, command.material(), materialFacts);
            var now = clock.instant();
            var updated = current.rotated(CredentialRecordPreparation.expiry(command.expiresAt(), materialFacts.expiresAt(), now), actor, now);
            var version = version(updated, actor, now, materialFacts);
            if (!repository.rotate(updated, current.versionNo(), version, preparation.seal(updated, version, command.material()),
                    action(updated, CredentialActionType.ROTATE, current.currentVersion(), updated.currentVersion(), actor, now))) {
                throw conflict();
            }
            lifecycle.afterChange(current, updated, "credential-rotation:" + version.id());
            return updated;
        });
    }

    public CredentialRecord rename(SecurityContext context, CredentialScope scope, Long id, long expectedVersion,
            String name) {
        var actor = CredentialSecurity.recordMaintainer(context, scope, "write");
        return transactions.required(() -> {
            var current = locked(scope, id, expectedVersion);
            requireMutable(current);
            if (current.name().equals(name)) return current;
            var now = clock.instant();
            var updated = current.rename(name, actor, now);
            if (!repository.update(updated, expectedVersion,
                    action(updated, CredentialActionType.RENAME, current.currentVersion(), current.currentVersion(), actor, now))) {
                throw conflict();
            }
            return updated;
        });
    }

    public CredentialRecord changeStatus(SecurityContext context, CredentialScope scope, Long id, long expectedVersion,
            CredentialStatus status) {
        Objects.requireNonNull(status, "status");
        var actor = CredentialSecurity.recordMaintainer(context, scope, status == CredentialStatus.REVOKED ? "revoke" : "disable");
        return transactions.required(() -> {
            lifecycle.beforeLock(scope, id);
            var current = locked(scope, id, expectedVersion);
            if (current.status() == status) return current;
            requireMutable(current);
            var now = clock.instant();
            var updated = current.withStatus(status, actor, now);
            var type = switch (status) {
                case ACTIVE -> CredentialActionType.ACTIVATE;
                case DISABLED -> CredentialActionType.DISABLE;
                case REVOKED -> CredentialActionType.REVOKE;
            };
            if (!repository.update(updated, expectedVersion,
                    action(updated, type, current.currentVersion(), current.currentVersion(), actor, now))) {
                throw conflict();
            }
            lifecycle.afterChange(current, updated, "credential-status:" + updated.id() + ":" + updated.versionNo());
            return updated;
        });
    }

    public CredentialRecord get(SecurityContext context, CredentialScope scope, Long id) {
        CredentialSecurity.recordMaintainer(context, scope, "read");
        return find(scope, id);
    }

    public CredentialPage page(SecurityContext context, CredentialQuery query) {
        CredentialSecurity.recordMaintainer(context, query.scope(), "read");
        return repository.page(query);
    }

    /** Existing tenant entry point. The caller verifies its current session and record read permission. */
    public CredentialRecord get(CredentialScope scope, Long id) {
        requireTenantRead(scope);
        return find(scope, id);
    }

    /** Existing tenant entry point. The caller verifies its current session and record read permission. */
    public CredentialPage page(CredentialQuery query) {
        requireTenantRead(query.scope());
        return repository.page(query);
    }

    private CredentialRecord find(CredentialScope scope, Long id) {
        return repository.find(scope, id).orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_NOT_FOUND"));
    }

    private static void requireTenantRead(CredentialScope scope) {
        if (scope.ownerScope() != MetadataScope.TENANT) {
            throw new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_MAINTAINER_REQUIRED");
        }
    }

    private CredentialRecord locked(CredentialScope scope, Long id, long expected) {
        if (expected < 0) throw new IllegalArgumentException("CREDENTIAL_CAS_INVALID");
        var record = repository.findForUpdate(scope, id)
                .orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_NOT_FOUND"));
        if (record.versionNo() != expected) throw conflict();
        return record;
    }

    private CredentialVersion version(CredentialRecord record, MetadataMaintenanceActor actor, Instant at, io.saasforge.credential.core.model.CredentialMaterialFacts materialFacts) {
        return new CredentialVersion(ids.get(), record.scope(), record.id(), record.currentVersion(), record.kind(),
                record.expiresAt(), actor, at, materialFacts);
    }

    private CredentialAction action(CredentialRecord record, CredentialActionType type, Long from, Long to,
            MetadataMaintenanceActor actor, Instant at) {
        return new CredentialAction(ids.get(), record.scope(), record.id(), type, from, to, actor, at);
    }

    private static void requireMutable(CredentialRecord record) {
        if (record.status() == CredentialStatus.REVOKED) {
            throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_REVOKED");
        }
    }

    private static CredentialException conflict() { return new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_CONFLICT"); }
}
