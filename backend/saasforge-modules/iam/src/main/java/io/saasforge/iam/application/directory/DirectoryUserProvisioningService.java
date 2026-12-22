package io.saasforge.iam.application.directory;

import io.saasforge.iam.core.directory.DirectoryImportResult;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.core.directory.DirectorySyncExecution;
import io.saasforge.iam.core.directory.DirectoryUserSnapshot;
import io.saasforge.iam.core.directory.ExternalIdentityStateChanged;
import io.saasforge.iam.core.directory.IamExternalIdentity;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.IamUserVersionConflictException;
import io.saasforge.iam.port.directory.ExternalIdentityChangePublisher;
import io.saasforge.iam.port.directory.ExternalIdentityRepository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Objects;
import java.util.function.Supplier;

public class DirectoryUserProvisioningService {
    private final IamUserRepository users;
    private final ExternalIdentityRepository identities;
    private final ExternalIdentityChangePublisher publisher;
    private final Supplier<Long> ids;
    private final Clock clock;

    public DirectoryUserProvisioningService(IamUserRepository users, ExternalIdentityRepository identities,
            ExternalIdentityChangePublisher publisher, Supplier<Long> ids, Clock clock) {
        this.users = Objects.requireNonNull(users, "users");
        this.identities = Objects.requireNonNull(identities, "identities");
        this.publisher = Objects.requireNonNull(publisher, "publisher");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Transactional
    public DirectoryImportResult importUser(DirectorySourceKey key, DirectoryUserSnapshot snapshot, DirectorySyncExecution execution) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(execution, "execution");
        var existing = identities.findByKey(execution.operationTenantId(), key, snapshot.uuid()).orElse(null);
        var now = clock.instant();
        var actor = execution.actor();
        if (existing == null) {
            String username = "directory-" + Sha256Digests.framed(key.sourceCode(), key.enterpriseNamespace(), snapshot.uuid());
            if (conflicts(username, null) || conflicts(snapshot.mobile(), null) || conflicts(snapshot.email(), null)) {
                var candidate = IamExternalIdentity.observed(nextId(), execution.operationTenantId(), key, snapshot, null, execution.runId(), actor, now);
                identities.insert(candidate);
                return new DirectoryImportResult(candidate, DirectoryImportResult.Outcome.CONFLICT, "IAM_ACCOUNT_CONFLICT");
            }
            var user = new IamUser(nextId(), IamUserType.INTERNAL, username, snapshot.mobile(), snapshot.email(),
                    null, snapshot.displayName(), snapshot.departed() ? IamUserStatus.DISABLED : IamUserStatus.ACTIVE,
                    false, null, now, now, actor, actor, 0L);
            var identity = IamExternalIdentity.observed(nextId(), execution.operationTenantId(), key, snapshot, user.userId(), execution.runId(), actor, now);
            // Both inserts join this transaction; a uniqueness race must roll back the user too.
            users.insert(user);
            identities.insert(identity);
            return new DirectoryImportResult(identity, DirectoryImportResult.Outcome.CREATED, null);
        }
        var updatedIdentity = existing.synchronize(snapshot, execution.runId(), actor, now);
        boolean userChanged = false;
        boolean profileConflict = false;
        if (existing.userId() != null && existing.mode() == IamExternalIdentity.Mode.DIRECTORY_MANAGED) {
            var user = users.findById(existing.userId()).orElseThrow(() -> new IllegalStateException("Identity user is missing"));
            profileConflict = conflicts(snapshot.mobile(), user.userId()) || conflicts(snapshot.email(), user.userId());
            // An explicit departure is enforced even when contact updates conflict.
            var nextStatus = snapshot.departed() ? IamUserStatus.DISABLED : user.status();
            var updatedUser = profileConflict ? user.withStatus(nextStatus, actor, now)
                    : user.withProfileAndStatus(snapshot.mobile(), snapshot.email(), snapshot.displayName(), nextStatus, actor, now);
            if (updatedUser != user) {
                if (!users.update(updatedUser, user.versionNo())) {
                    throw new IamUserVersionConflictException();
                }
                userChanged = true;
            }
        }
        if (updatedIdentity != existing && !identities.update(updatedIdentity, existing.versionNo())) {
            throw new IamUserVersionConflictException();
        }
        if (existing.status() == IamExternalIdentity.Status.ACTIVE && updatedIdentity.status() == IamExternalIdentity.Status.INACTIVE) {
            publisher.publish(new ExternalIdentityStateChanged(existing.identityId(), key.sourceCode()), execution.eventContext());
        }
        var outcome = existing.userId() == null || profileConflict ? DirectoryImportResult.Outcome.CONFLICT
                : snapshot.departed() && (userChanged || updatedIdentity != existing) ? DirectoryImportResult.Outcome.DEPARTED
                : userChanged || updatedIdentity != existing ? DirectoryImportResult.Outcome.UPDATED : DirectoryImportResult.Outcome.UNCHANGED;
        return new DirectoryImportResult(updatedIdentity, outcome, outcome == DirectoryImportResult.Outcome.CONFLICT ? "IAM_ACCOUNT_CONFLICT" : null);
    }

    private boolean conflicts(String value, Long excludedUserId) {
        return value != null && users.findByAccount(value).filter(user -> !user.userId().equals(excludedUserId)).isPresent();
    }

    private Long nextId() {
        Long id = ids.get();
        if (id == null || id <= 0) {
            throw new IllegalStateException("Directory user IDs must be generated positive internal IDs");
        }
        return id;
    }
}
