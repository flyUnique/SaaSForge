package io.saasforge.app.auth.adapter;
import io.saasforge.app.auth.dingtalk.DingtalkSsoPolicy;
import io.saasforge.app.auth.dingtalk.DingtalkSsoPolicyRegistry;
import io.saasforge.app.auth.external.ExternalLoginPolicyResolver;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.iam.core.directory.ConfiguredDirectorySourceRegistry;
import io.saasforge.iam.core.directory.DirectorySourceDefinition;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.core.directory.DirectoryUserSnapshot;
import io.saasforge.iam.core.directory.IamExternalIdentity;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.directory.ExternalIdentityRepository;
import io.saasforge.iam.port.directory.UserDirectoryGateway;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.Test;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
class ExternalSessionAuthorityTest {
    @Test void rejectsExternalSessionAfterUnbindingAndPreservesNativeSession() {
        var now = Instant.parse("2026-10-14T00:00:00Z"); var actor = MetadataMaintenanceActor.system("test:directory-authority");
        var key = new DirectorySourceKey("employees", "company-a");
        var identity = IamExternalIdentity.observed(31L, 1L, key, new DirectoryUserSnapshot("-101", "ding-a", null, "Employee", null, null, null, false),
                null, null, actor, now).bind(21L, actor, now);
        var current = new AtomicReference<>(identity);
        var identities = mock(ExternalIdentityRepository.class); var users = mock(IamUserRepository.class);
        when(identities.findByIdForUpdate(1L, 31L)).thenAnswer(call -> Optional.of(current.get()));
        when(users.findById(21L)).thenReturn(Optional.of(new IamUser(21L, IamUserType.INTERNAL, "native-account", null, null, "native-hash", "Local user",
                IamUserStatus.ACTIVE, false, null, now, now, actor, actor, 0L)));
        var policy = new DingtalkSsoPolicy(1L, 1L, "tenant-a", "tenant-a-dingtalk", "platform-admin-web", key,
                URI.create("https://sso.example.test/login-ding.html#/login"), URI.create("https://api.example.test/"),
                URI.create("https://web.example.test/login/external/dingtalk/callback"), "saasforge", "synthetic-app");
        var sources = new ConfiguredDirectorySourceRegistry(List.of(new DirectorySourceDefinition(key, "员工", Set.of("platform"), 100)), Map.of(key, mock(UserDirectoryGateway.class)));
        var clients = mock(io.saasforge.iam.port.IamAppClientRepository.class);
        when(clients.findByClientCode("platform-admin-web")).thenReturn(Optional.of(new io.saasforge.iam.core.app.IamAppClient(11L, 1L, "platform", "Platform",
                "platform-admin-web", "Admin Web", io.saasforge.iam.core.app.IamAppClientType.ADMIN_WEB,
                io.saasforge.iam.core.app.IamAppClientStatus.ACTIVE, io.saasforge.iam.core.app.IamAppClientStatus.ACTIVE, Set.of(), "{}")));
        var authority = new IamExternalSessionAuthority(identities, users,
                new ExternalLoginPolicyResolver(List.of(new DingtalkSsoPolicyRegistry(List.of(policy)))), sources, clients);
        var app = new AppContext(1L, "platform", "Platform", 0L);
        var external = SessionAuthenticationOrigin.externalIdentity("employees", 31L, identity.authenticationVersion());
        assertThatCode(() -> authority.requireIdentityCurrent(external, 21L, app, "platform-admin-web", 1L)).doesNotThrowAnyException();
        current.set(identity.unbind(11L, actor, now));
        assertThatThrownBy(() -> authority.requireIdentityCurrent(external, 21L, app, "platform-admin-web", 1L)).isInstanceOf(RuntimeException.class);
        assertThatCode(() -> authority.requireIdentityCurrent(SessionAuthenticationOrigin.nativeAuthentication(), 21L, app, "platform-admin-web", 1L))
                .doesNotThrowAnyException();
        current.set(current.get().bind(21L, actor, now));
        assertThatThrownBy(() -> authority.requireIdentityCurrent(external, 21L, app, "platform-admin-web", 1L)).isInstanceOf(RuntimeException.class);
        current.set(identity.synchronize(new DirectoryUserSnapshot("-101", "ding-a", null, "Employee", null, null, null, true), null, actor, now)
                .synchronize(new DirectoryUserSnapshot("-101", "ding-a", null, "Employee", null, null, null, false), null, actor, now));
        assertThatThrownBy(() -> authority.requireIdentityCurrent(external, 21L, app, "platform-admin-web", 1L)).isInstanceOf(RuntimeException.class);
        var removed = new IamExternalSessionAuthority(identities, users,
                new ExternalLoginPolicyResolver(List.of(new DingtalkSsoPolicyRegistry(List.of()))), sources, clients);
        assertThatThrownBy(() -> removed.requireIdentityCurrent(external, 21L, app, "platform-admin-web", 1L)).isInstanceOf(RuntimeException.class);
    }
}
