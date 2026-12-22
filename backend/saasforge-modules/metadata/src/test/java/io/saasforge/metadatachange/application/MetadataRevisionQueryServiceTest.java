package io.saasforge.metadatachange.application;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshot;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataResourceAccessPolicy;
import io.saasforge.metadatachange.port.MetadataResourceSchema;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MetadataRevisionQueryServiceTest {
    private final MetadataIdentity app = new MetadataIdentity(MetadataScope.APP, 2L, "CONFIG", "one");
    private final MetadataRevisionRepository repository = mock(MetadataRevisionRepository.class);
    private MetadataRevisionQueryService reader() {
        MetadataResourceSchema schema = new MetadataResourceSchema() {
            public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() { return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.NON_EXECUTABLE,java.util.Set.of(io.saasforge.metadata.MetadataScope.APP,io.saasforge.metadata.MetadataScope.TENANT,io.saasforge.metadata.MetadataScope.GLOBAL),"TEST_HISTORY",false,false,"TEST_HISTORY_HAS_NO_RUNTIME",null); }

            public String resourceType() { return "CONFIG"; }
            public boolean canRestore(int version) { return version == 1; }
            public MetadataSnapshot encode(int version, String json) { return new MetadataSnapshotCodec().encode(version, json, Set.of("mode")); }
        };
        MetadataResourceAccessPolicy access = new MetadataResourceAccessPolicy() {
            public String resourceType() { return "CONFIG"; }
            public void requireRead(SecurityContext c, MetadataIdentity i) {
                if (!c.hasPermission("config:read") || i.scope() == MetadataScope.GLOBAL && !c.tenantContext().tenantType().equals("PLATFORM")) throw new SecurityException("Denied");
            }
            public void requireWrite(SecurityContext c, MetadataIdentity i) { throw new SecurityException("Denied"); }
        };
        return new MetadataRevisionQueryService(repository, new MetadataResourceRegistry(List.of(schema), List.of(access)), new MetadataSnapshotCodec(), List.of());
    }
    @Test void auditPermissionDoesNotGrantMetadataRead() {
        assertThatThrownBy(() -> reader().list(context(2L, "INTERNAL", Set.of("audit:operation-log:read")), app, 1, 20)).isInstanceOf(SecurityException.class);
    }
    @Test void targetScopeAndPlatformAuthorizationAreRechecked() {
        assertThatThrownBy(() -> reader().list(context(3L, "PLATFORM", Set.of("config:read")), app, 1, 20)).isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThatThrownBy(() -> reader().list(context(2L, "INTERNAL", Set.of("config:read")), new MetadataIdentity(MetadataScope.GLOBAL, null, "CONFIG", "one"), 1, 20)).isInstanceOf(SecurityException.class);
    }
    @Test void revisionFromOtherIdentityRejectedAndPaginationBounded() {
        when(repository.findApp(2L, "CONFIG", "one", 99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> reader().get(context(2L, "PLATFORM", Set.of("config:read")), app, 99L)).isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThatThrownBy(() -> reader().list(context(2L, "PLATFORM", Set.of("config:read")), app, Integer.MAX_VALUE, 200)).isInstanceOf(IllegalArgumentException.class);
    }
    private SecurityContext context(Long appId, String tenantType, Set<String> permissions) {
        return new SecurityContext(new TenantContext(9L, "t", tenantType, "Tenant", 1), new AppContext(appId, "app", "App", 1), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "INTERNAL"), Set.of(), permissions, List.of(), "test");
    }
}
