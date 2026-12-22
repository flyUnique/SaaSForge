package io.saasforge.iam.application.directory;
import io.saasforge.iam.core.directory.DirectoryResultPage;
import io.saasforge.iam.core.directory.IamExternalIdentity;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.directory.ExternalIdentityRepository;
import io.saasforge.iam.port.directory.DirectoryUserCandidateRepository;
import io.saasforge.security.SecurityContext;
import java.util.Objects;
public final class DirectoryIdentityQueryService {
    private final DirectoryManagementAuthorization authorization;
    private final ExternalIdentityRepository identities;
    private final IamUserRepository users;
    private final DirectoryUserCandidateRepository candidates;
    public DirectoryIdentityQueryService(DirectoryManagementAuthorization authorization, ExternalIdentityRepository identities,
            IamUserRepository users, DirectoryUserCandidateRepository candidates) {
        this.authorization = Objects.requireNonNull(authorization); this.identities = Objects.requireNonNull(identities);
        this.users = Objects.requireNonNull(users); this.candidates = Objects.requireNonNull(candidates);
    }
    public DirectoryResultPage<IdentityView> identities(SecurityContext context, String code, String keyword, long offset, int limit) {
        var source = authorization.require(context, code, "read");
        var page = identities.pageBySource(context.tenantId(), source.key(), keyword, offset, limit);
        return new DirectoryResultPage<>(page.items().stream().map(this::view).toList(), page.total());
    }
    public DirectoryResultPage<UserCandidate> users(SecurityContext context, String keyword, long offset, int limit) {
        authorization.requireControlPlane(context, "read");
        var page = candidates.pageGlobalActiveInternal(keyword, offset, limit);
        return new DirectoryResultPage<>(page.items().stream().map(u -> new UserCandidate(u.userId(), u.username(), u.displayName())).toList(), page.total());
    }
    private IdentityView view(IamExternalIdentity identity) {
        var local = identity.userId() == null ? null : users.findById(identity.userId()).orElse(null);
        return new IdentityView(identity.identityId(), identity.sourceKey().sourceCode(), identity.externalUuid(), identity.dingUserId(),
                identity.status().name(), identity.userId() == null ? "UNBOUND" : "BOUND", identity.mode().name(), identity.userId(),
                local == null ? null : local.username(), local == null ? null : local.displayName());
    }
    public record IdentityView(Long identityId, String sourceCode, String externalUuid, String dingUserId, String status,
            String bindingStatus, String maintenanceMode, Long userId, String username, String displayName) { }
    public record UserCandidate(Long userId, String username, String displayName) { }
}
