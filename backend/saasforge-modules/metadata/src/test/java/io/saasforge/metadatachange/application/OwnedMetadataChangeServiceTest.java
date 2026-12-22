package io.saasforge.metadatachange.application;

import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatachange.core.MetadataChangeCommand;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshot;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataOwnedResourceAccessPolicy;
import io.saasforge.metadatachange.port.MetadataResourceAccessPolicy;
import io.saasforge.metadatachange.port.MetadataResourceSchema;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OwnedMetadataChangeServiceTest {
    private final MetadataRevisionRepository repository = mock(MetadataRevisionRepository.class);
    private final MetadataOwnerAuthorizationPort authority = mock(MetadataOwnerAuthorizationPort.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-10-05T00:00:00Z"), ZoneOffset.UTC);
    private final NativeMetadataOwner owner = new NativeMetadataOwner(MetadataScope.TENANT, 2L, 10L);
    private final MetadataIdentity identity = new MetadataIdentity(MetadataScope.TENANT, 2L, 10L, "RULE", "rule-a");
    private final SecurityContext original = new SecurityContext(new TenantContext(9L, "ENTRY", "ADMIN", "Entry", 1),
            new AppContext(2L, "app-a", "App", 1), new SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "ADMIN"),
            Set.of(), Set.of("rule:write", "rule:read"), List.of(), "owned-test");
    private final MetadataResourceSchema schema = new MetadataResourceSchema() {
            public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() { return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.NON_EXECUTABLE,java.util.Set.of(io.saasforge.metadata.MetadataScope.APP,io.saasforge.metadata.MetadataScope.TENANT,io.saasforge.metadata.MetadataScope.GLOBAL),"TEST_HISTORY",false,false,"TEST_HISTORY_HAS_NO_RUNTIME",null); }

        public String resourceType() { return "RULE"; }
        public boolean canRestore(int version) { return false; }
        public MetadataSnapshot encode(int version, String json) { return new MetadataSnapshotCodec().encode(version, json, Set.of("name")); }
    };
    private final MetadataOwnedResourceAccessPolicy policy = new MetadataOwnedResourceAccessPolicy() {
        public String resourceType() { return "RULE"; }
        public Set<MetadataScope> ownedScopes() { return Set.of(MetadataScope.APP, MetadataScope.TENANT); }
        public String ownedReadPermission() { return "rule:read"; }
        public String ownedWritePermission() { return "rule:write"; }
        public void requireRead(SecurityContext context, MetadataIdentity key) { throw new AssertionError("No context impersonation"); }
        public void requireWrite(SecurityContext context, MetadataIdentity key) { throw new AssertionError("No context impersonation"); }
    };

    @BeforeEach void transaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        when(repository.appendInCurrentTransaction(any(), eq(0L))).thenAnswer(call -> call.getArgument(0));
        when(authority.requireAllowed(original, owner, "rule:write"))
                .thenReturn(new MetadataOwnerAuthorizationPort.Authorization(owner, "TARGET", false));
        when(authority.requireAllowed(original, owner, "rule:read"))
                .thenReturn(new MetadataOwnerAuthorizationPort.Authorization(owner, "TARGET", false));
    }
    @AfterEach void cleanup() { TransactionSynchronizationManager.clear(); }

    @Test void foreignTenantAppendKeepsTheOriginalEntryAndRealActor() {
        var service = service(policy);
        var revision = service.append(original, owner, new MetadataChangeCommand(identity, 0, MetadataOperation.CREATE,
                schema.encode(1, "{\"name\":\"Full rule\"}"), null));
        assertThat(revision.identity()).isEqualTo(identity);
        assertThat(revision.entryTenantId()).isEqualTo(9L);
        assertThat(revision.entryAppId()).isEqualTo(2L);
        assertThat(revision.changedBy()).isEqualTo(42L);
        assertThat(revision.id()).isPositive();
        assertThat(revision.versionNo()).isEqualTo(1L);
        verify(authority).requireAllowed(original, owner, "rule:write");
    }

    @Test void everyReadRechecksFreshOwnerAuthorizationAndDoesNotUseTheEntryTenant() {
        service(policy).find(original, owner, identity, 101L);
        verify(repository).findTenant(2L, 10L, "RULE", "rule-a", 101L);
        doThrow(new IllegalStateException("OWNER_REVOKED")).when(authority).requireAllowed(original, owner, "rule:read");
        assertThatThrownBy(() -> service(policy).find(original, owner, identity, 101L)).hasMessage("OWNER_REVOKED");
    }
    @Test void sourceVersionLookupUsesTheExactOwnerAndCannotReadAfterAuthorizationRevocation() {
        service(policy).findVersion(original, owner, identity, 17);
        verify(repository).findTenantVersion(2L, 10L, "RULE", "rule-a", 17);
        doThrow(new IllegalStateException("OWNER_REVOKED")).when(authority).requireAllowed(original, owner, "rule:read");
        assertThatThrownBy(() -> service(policy).findVersion(original, owner, identity, 17)).hasMessage("OWNER_REVOKED");
        assertThatThrownBy(() -> service(policy).findVersion(original, owner, identity, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void ordinaryPoliciesCannotBeUsedAsAnOwnedAuthorizationFallback() {
        var ordinary = mock(MetadataResourceAccessPolicy.class);
        when(ordinary.resourceType()).thenReturn("RULE");
        assertThatThrownBy(() -> service(ordinary).append(original, owner, new MetadataChangeCommand(identity, 0,
                MetadataOperation.CREATE, schema.encode(1, "{\"name\":\"Rule\"}"), null)))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(repository, authority);
    }

    @Test void mismatchedOwnerAppOrScopeNeverReachesPersistence() {
        var wrongApp = new NativeMetadataOwner(MetadataScope.TENANT, 3L, 10L);
        assertThatThrownBy(() -> service(policy).find(original, wrongApp, identity, 101L))
                .isInstanceOf(IllegalArgumentException.class);
        var global = new NativeMetadataOwner(MetadataScope.GLOBAL, null, null);
        assertThatThrownBy(() -> service(policy).find(original, global,
                new MetadataIdentity(MetadataScope.GLOBAL, null, null, "RULE", "rule-a"), 101L))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(repository, authority);
    }

    private OwnedMetadataChangeService service(MetadataResourceAccessPolicy access) {
        return new OwnedMetadataChangeService(repository, new MetadataResourceRegistry(List.of(schema), List.of(access)), authority, clock);
    }
}
