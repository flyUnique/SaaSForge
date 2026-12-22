package io.saasforge.iam.application;

import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.IamUserVersionConflictException;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

final class IamUserMaintenanceSupport {
    private IamUserMaintenanceSupport() {
    }

    static MetadataMaintenanceActor actor(SecurityContext context) {
        return context.actor().actorType() == PrincipalType.SYSTEM
                ? MetadataMaintenanceActor.fromSystemExecution(context) : MetadataMaintenanceActor.from(context);
    }

    static void update(IamUserRepository repository, IamUser previous, IamUser next) {
        if (!repository.update(next, previous.versionNo())) {
            throw new IamUserVersionConflictException();
        }
    }
}
