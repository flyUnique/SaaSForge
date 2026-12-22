package io.saasforge.iam.application.directory;

import io.saasforge.iam.core.directory.ConfiguredDirectorySourceRegistry;
import io.saasforge.iam.core.directory.DirectorySourceDefinition;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.core.directory.DirectoryUserSnapshot;
import io.saasforge.iam.core.directory.IamExternalIdentity;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.directory.ExternalIdentityChangePublisher;
import io.saasforge.iam.port.directory.ExternalIdentityRepository;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DirectoryIdentityManagementServiceTest {
    private static final DirectorySourceKey KEY = new DirectorySourceKey("employees", "company-a");
    private static final Instant NOW = Instant.parse("2026-10-14T00:00:00Z");
    private final IamUserRepository users = mock(IamUserRepository.class);
    private final ExternalIdentityRepository identities = mock(ExternalIdentityRepository.class);
    private final ExternalIdentityChangePublisher events = mock(ExternalIdentityChangePublisher.class);
    private final DirectoryManagementAuthorization authorization = new DirectoryManagementAuthorization(
            new ConfiguredDirectorySourceRegistry(List.of(new DirectorySourceDefinition(KEY, "员工", Set.of("admin-a"), 100)),
                    Map.of(KEY, (source, page, size) -> { throw new AssertionError("Binding must not fetch directory"); })),
            (context, request) -> context.hasPermission(request.permissionCode())
                    ? PermissionDecision.allowed() : PermissionDecision.denied("FORBIDDEN", "Permission denied"));
    private final DirectoryIdentityManagementService service = new DirectoryIdentityManagementService(
            users, identities, events, authorization, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void bindsForAuthenticationOnlyAndPreservesUnbindingActorAndEvent() {
        var actor = MetadataMaintenanceActor.system("test:directory-observation");
        var snapshot = new DirectoryUserSnapshot("-101", "ding-a", "union-a", "Source name", null, null, null, false);
        var candidate = IamExternalIdentity.observed(31L, KEY, snapshot, null, null, actor, NOW);
        var current = new AtomicReference<>(candidate);
        when(identities.findGlobalByKey(KEY, "-101")).thenAnswer(invocation -> Optional.of(current.get()));
        when(identities.findGlobalById(31L)).thenAnswer(invocation -> Optional.of(current.get()));
        when(identities.update(any(), anyLong())).thenAnswer(invocation -> {
            current.set(invocation.getArgument(0)); return true;
        });
        var account = new IamUser(41L, IamUserType.INTERNAL, "existing", null, null, "native-hash", "Local name",
                IamUserStatus.ACTIVE, false, null, NOW, NOW, actor, actor, 0L);
        when(users.findById(41L)).thenReturn(Optional.of(account));
        var bound = service.bind(context("admin-a", "ADMIN", Set.of("iam:identity-sync:*")), KEY, "-101", 41L);
        assertThat(bound.mode()).isEqualTo(IamExternalIdentity.Mode.AUTHENTICATION_ONLY);
        assertThat(bound.boundBy().id()).isEqualTo(11L);
        verify(users, never()).update(any(), anyLong());
        verify(users, never()).insert(any());
        service.unbind(context("admin-a", "ADMIN", Set.of("iam:identity-sync:*")), 31L);
        assertThat(current.get().userId()).isNull();
        assertThat(current.get().unboundBy()).isEqualTo(11L);
        verify(events).publish(any(), org.mockito.ArgumentMatchers.argThat(context ->
                "SYS_USER".equals(context.values().get("actorType")) && "11".equals(context.values().get("actorId"))
                        && "2".equals(context.values().get("sourceAppId"))));
    }

    @Test
    void rejectsOtherAppAndOrdinaryTenantBeforeAccountLookup() {
        for (var context : List.of(context("admin-b", "ADMIN", Set.of("iam:identity-sync:*")),
                context("admin-a", "ORG", Set.of("iam:identity-sync:*")), context("admin-a", "ADMIN", Set.of()))) {
            assertThatThrownBy(() -> service.bind(context, KEY, "-101", 41L)).isInstanceOf(RuntimeException.class);
        }
        verifyNoInteractions(identities, users, events);
    }

    @Test
    void authorizesUnbindBeforeLookingUpGlobalIdentity() {
        assertThatThrownBy(() -> service.unbind(context("admin-a", "ORG", Set.of()), 31L))
                .isInstanceOf(RuntimeException.class);
        verifyNoInteractions(identities);
    }

    private static SecurityContext context(String app, String tenantType, Set<String> permissions) {
        return new SecurityContext(new TenantContext(1L, "admin", tenantType, "Admin", 0L),
                new AppContext(2L, app, app, 0L), new SecurityActor(PrincipalType.SYS_USER, 11L, "Operator", "INTERNAL"),
                Set.of(), permissions, List.of(), "test-binding").withSessionId(21L);
    }
}
