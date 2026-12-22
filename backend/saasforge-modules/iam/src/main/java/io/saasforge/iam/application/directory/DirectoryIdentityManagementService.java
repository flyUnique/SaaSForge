package io.saasforge.iam.application.directory;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.event.model.EventContext;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.core.directory.ExternalIdentityStateChanged;
import io.saasforge.iam.core.directory.IamExternalIdentity;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.IamUserVersionConflictException;
import io.saasforge.iam.port.directory.ExternalIdentityChangePublisher;
import io.saasforge.iam.port.directory.ExternalIdentityRepository;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;

public class DirectoryIdentityManagementService {
    private final IamUserRepository users;
    private final ExternalIdentityRepository identities;
    private final ExternalIdentityChangePublisher publisher;
    private final DirectoryManagementAuthorization authorization;
    private final Clock clock;

    public DirectoryIdentityManagementService(IamUserRepository users, ExternalIdentityRepository identities,
            ExternalIdentityChangePublisher publisher, DirectoryManagementAuthorization authorization,
            Clock clock) {
        this.users = java.util.Objects.requireNonNull(users);
        this.identities = java.util.Objects.requireNonNull(identities);
        this.publisher = java.util.Objects.requireNonNull(publisher);
        this.authorization = java.util.Objects.requireNonNull(authorization);
        this.clock = java.util.Objects.requireNonNull(clock);
    }

    @Transactional
    public IamExternalIdentity bind(SecurityContext context, DirectorySourceKey key, String uuid, Long localUserId) {
        var source = authorization.require(context, key.sourceCode(), "bind");
        if (!source.key().equals(key)) {
            throw new IllegalArgumentException("Directory namespace must match registered configuration");
        }
        var identity = identities.findByKey(context.tenantId(), key, uuid).orElseThrow(DirectoryIdentityManagementService::notFound);
        var user = users.findById(localUserId).orElseThrow(DirectoryIdentityManagementService::notFound);
        if (user.userType() != IamUserType.INTERNAL || user.status() != IamUserStatus.ACTIVE) {
            throw new ApplicationException(ErrorType.CONFLICT, "DIRECTORY_BINDING_USER_INVALID", "Choose an active internal user");
        }
        var now = clock.instant();
        var bound = identity.bind(user.userId(), MetadataMaintenanceActor.from(context), now);
        if (!identities.update(bound, identity.versionNo())) {
            throw new IamUserVersionConflictException();
        }
        return bound;
    }

    @Transactional
    public void unbind(SecurityContext context, Long identityId) {
        authorization.requireControlPlane(context, "unbind");
        var identity = identities.findById(context.tenantId(), identityId).orElseThrow(DirectoryIdentityManagementService::notFound);
        var source = authorization.require(context, identity.sourceKey().sourceCode(), "unbind");
        if (!source.key().equals(identity.sourceKey())) {
            throw new IllegalArgumentException("Directory namespace must match registered configuration");
        }
        var now = clock.instant();
        var unbound = identity.unbind(context.actor().actorId(), MetadataMaintenanceActor.from(context), now);
        if (unbound == identity) {
            return;
        }
        if (!identities.update(unbound, identity.versionNo())) {
            throw new IamUserVersionConflictException();
        }
        publisher.publish(new ExternalIdentityStateChanged(identityId, identity.sourceKey().sourceCode()),
                new EventContext(context.actorEventAttributes()));
    }

    private static ApplicationException notFound() {
        return new ApplicationException(ErrorType.NOT_FOUND, "DIRECTORY_IDENTITY_NOT_FOUND", "Directory identity or local user is unavailable");
    }
}
