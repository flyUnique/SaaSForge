package io.saasforge.app.fileparsing.security;

import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public final class RequestedByFileParseAiExecutionContextResolver implements FileParseAiExecutionContextResolver {

    private final FileParseRequestRepository requestRepository;
    private final AppContextResolver appContextResolver;
    private final IamAuthenticationService iamAuthenticationService;

    public RequestedByFileParseAiExecutionContextResolver(
            FileParseRequestRepository requestRepository,
            AppContextResolver appContextResolver,
            IamAuthenticationService iamAuthenticationService
    ) {
        this.requestRepository = Objects.requireNonNull(requestRepository, "requestRepository must not be null");
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver must not be null");
        this.iamAuthenticationService = Objects.requireNonNull(
                iamAuthenticationService,
                "iamAuthenticationService must not be null"
        );
    }

    @Override
    public SecurityContext resolve(FileParseProcessorContext context) {
        Objects.requireNonNull(context, "context must not be null");
        FileParseRequestSnapshot snapshot = requestRepository.findSnapshotById(
                        context.tenantId(),
                        context.sourceAppId(),
                        context.requestId()
                )
                .orElseThrow(() -> new IllegalStateException("file parse request is unavailable for AI execution"));
        requireContextMatchesSnapshot(context, snapshot);
        requireSubmittedBySysUser(snapshot);
        AppContext appContext = appContextResolver.requireAppContext(snapshot.sourceAppId());
        SecurityContext current = iamAuthenticationService.createSecurityContext(
                snapshot.requestedById(),
                snapshot.tenantId(),
                appContext
        );
        requireCurrentContextMatchesSnapshot(current, snapshot);
        return new SecurityContext(
                current.tenantContext(),
                current.appContext(),
                current.tenantIds(),
                current.actor(),
                current.roleCodes(),
                current.permissionCodes(),
                current.dataScopes(),
                current.primaryOrgId(),
                current.orgIds(),
                current.positionIds(),
                "file-parse-request:" + snapshot.requestId(),
                AuthenticationMethod.BEARER,
                null
        );
    }

    private static void requireContextMatchesSnapshot(
            FileParseProcessorContext context,
            FileParseRequestSnapshot snapshot
    ) {
        if (!context.tenantId().equals(snapshot.tenantId())
                || !context.sourceAppId().equals(snapshot.sourceAppId())
                || !context.requestId().equals(snapshot.requestId())) {
            throw new IllegalStateException("file parse request context does not match persisted request");
        }
    }

    private static void requireSubmittedBySysUser(FileParseRequestSnapshot snapshot) {
        if (!PrincipalType.SYS_USER.name().equals(snapshot.requestedByType()) || snapshot.requestedById() == null) {
            throw new IllegalStateException("file parse AI execution requires SYS_USER requester");
        }
    }

    private static void requireCurrentContextMatchesSnapshot(
            SecurityContext current,
            FileParseRequestSnapshot snapshot
    ) {
        if (!snapshot.tenantId().equals(current.tenantId())
                || !snapshot.sourceAppId().equals(current.appId())
                || current.actor().actorType() != PrincipalType.SYS_USER
                || !snapshot.requestedById().equals(current.actor().actorId())) {
            throw new IllegalStateException("file parse requester security context no longer matches persisted request");
        }
    }
}
